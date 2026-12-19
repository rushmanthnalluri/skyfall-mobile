package dev.skyfall.portal.voice

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.media.AudioManager
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.AccessibilityNodeAdapter
import dev.skyfall.portal.core.NodeTreeExtractor
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.model.UiNodeElement
import dev.skyfall.portal.service.GestureController
import dev.skyfall.portal.service.SkyfallAccessibilityService
import org.json.JSONArray
import org.json.JSONObject

internal fun UiNodeElement.label(): String {
    if (password) return ""
    val name = contentDescription.ifBlank { if (editable) hintText else text }
    return name.ifBlank {
        children.asSequence().filter { !it.password && !it.editable && it.visibleToUser }
            .map { it.contentDescription.ifBlank { it.text } }.firstOrNull { it.isNotBlank() }.orEmpty()
    }.trim().take(100)
}

internal data class Screen(
    val pkg: String, val window: Int, val controls: List<UiNodeElement>, val lines: List<String>,
) {
    fun forModel(): JSONObject = JSONObject().put("package", pkg).put("visibleText", JSONArray(lines))
        .put("controls", JSONArray(controls.take(100).map {
            JSONObject().put("id", it.index).put("label", it.label()).put("bounds", it.bounds.toJsonArray())
                .put("kind", it.category.name).put("focused", it.focused).put("checked", it.checked)
        }))

    fun reading(text: Boolean): List<String> {
        val items = if (text) lines else controls.map {
            val state = if (it.selected) ", selected" else if (it.checkable) (if (it.checked) ", checked" else ", unchecked") else ""
            "${it.index}, ${it.label().ifBlank { it.category.name.lowercase() }}$state"
        }.ifEmpty { lines }
        return items.chunked(6).map { it.joinToString(". ") }
    }

    fun stamp() = "$window/${forModel()}/" + controls.joinToString { "${it.index}:${it.resourceId}:${it.bounds}:${it.label()}:${if (it.editable) it.text else ""}" }
    fun resolve(step: Step): UiNodeElement {
        val candidates = when {
            step.target != null -> controls.filter { it.index == step.target }
            step.op == Op.TYPE -> controls.filter { it.editable && it.focused }
            else -> controls.filter { normalize(it.label()) == normalize(step.value) }
        }
        if (candidates.size > 1) throw VoiceProblem("Several matches. Say tap and one of these numbers: " +
            candidates.take(6).joinToString { it.index.toString() })
        val target = candidates.singleOrNull() ?: throw VoiceProblem("No matching control. Say read screen.")
        if (step.op == Op.TYPE && (!target.editable || !target.focused)) {
            throw VoiceProblem("Tap the text field first.")
        }
        return target
    }
}

internal class Phone(val service: SkyfallAccessibilityService) {
    private val extractor = NodeTreeExtractor()
    fun ready() = StateHub.accessibilityService === service &&
        !service.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun screen(): Screen {
        if (!ready()) throw VoiceProblem("Unlock the device and connect Accessibility.")
        val root = service.rootInActiveWindow ?: throw VoiceProblem("No active screen.")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == service.packageName || pkg.endsWith("permissioncontroller") ||
            pkg.endsWith("packageinstaller") || pkg == "com.android.systemui") {
            throw VoiceProblem("This screen is protected. Say home or open another app.")
        }
        val (width, height) = StateHub.readDisplayMetrics(service)
        val tree = extractor.extract(listOf(AccessibilityNodeAdapter(root)), width, height, filterSmall = false)
        if (tree.truncated) throw VoiceProblem("Screen is too complex to inspect safely.")
        val lines = linkedSetOf<String>()
        fun inspect(node: UiNodeElement) {
            if (node.password) throw VoiceProblem("Password screen. Task stopped.")
            if (node.visibleToUser && node.packageName == pkg && !node.editable && lines.size < 30) {
                node.text.trim().take(120).takeIf { it.isNotEmpty() }?.let { lines.add(it) }
            }
            node.children.forEach(::inspect)
        }
        tree.roots.forEach(::inspect)
        val active = service.rootInActiveWindow
        if (active == null || active.windowId != root.windowId || active.packageName?.toString() != pkg) {
            throw VoiceProblem("The screen changed.")
        }
        return Screen(pkg, root.windowId, tree.interactiveElements.filter { it.packageName == pkg }, lines.toList())
    }

    fun execute(step: Step, screen: Screen?, pill: Rect, gesture: GridGesture?, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent() || !ready()) return false
        if (screen != null && service.rootInActiveWindow?.windowId != screen.window) return false
        return when (step.op) {
            Op.HOME -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            Op.BACK -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Op.RECENTS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            Op.APP -> launch(step.value)
            Op.NOTIFICATIONS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            Op.QUICK_SETTINGS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            Op.VOLUME_UP, Op.VOLUME_DOWN -> {
                service.getSystemService(AudioManager::class.java).adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (step.op == Op.VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI,
                )
                true
            }
            Op.NUMBERS, Op.HIDE -> {
                ConfigStore.overlayEnabled = step.op == Op.NUMBERS
                if (ConfigStore.overlayEnabled) ConfigStore.overlayShowBadges = true
                StateHub.refreshOverlay(service)
                true
            }
            Op.TAP, in gridActions -> {
                val b = gesture?.from ?: run {
                    val before = checkNotNull(screen)
                    val target = before.resolve(step)
                    val current = this.screen()
                    if (before.window != current.window || before.pkg != current.pkg ||
                        (step.target == null && current.resolve(step).index != target.index) ||
                        current.controls.singleOrNull { it.index == target.index }?.let(target::sameTapTarget) != true) {
                        throw VoiceProblem("The control changed. Say read screen and try again.")
                    }
                    target.bounds
                }
                if (!stillCurrent() || !ready() || (screen != null &&
                    service.rootInActiveWindow?.windowId != screen.window)) return false
                val x = b.centerX.toFloat()
                val y = b.centerY.toFloat()
                if (pill.contains(b.centerX, b.centerY)) throw VoiceProblem("Say move to shift the panel, then retry.")
                when (step.op) {
                    Op.HOLD -> GestureController.tap(service, x, y, 850)
                    Op.DOUBLE -> GestureController.doubleTap(service, x, y)
                    Op.PINCH_IN, Op.PINCH_OUT -> GestureController.pinch(
                        service, x, y, b.width * .44f, step.op == Op.PINCH_OUT)
                    Op.DRAG -> {
                        val to = checkNotNull(gesture?.to)
                        if (pill.contains(to.centerX, to.centerY)) throw VoiceProblem("Say move, then retry.")
                        GestureController.swipe(service, x, y, to.centerX.toFloat(), to.centerY.toFloat(), 950)
                    }
                    else -> GestureController.tap(service, x, y)
                }
            }
            Op.TYPE -> {
                val target = checkNotNull(screen).resolve(step)
                val field = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
                val rect = Rect().also { field.getBoundsInScreen(it) }
                if (field.isPassword || !field.isEditable || field.packageName?.toString() != screen.pkg ||
                    !rect.contains(target.bounds.centerX,target.bounds.centerY) ||
                    field.text?.toString().orEmpty() != target.text) return false
                if (!stillCurrent() || !ready()) return false
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,step.value)
                })
            }
            Op.SWIPE -> {
                val (width,height) = StateHub.readDisplayMetrics(service)
                val dx = when (step.value) { "left" -> -0.27f; "right" -> 0.27f; else -> 0f }
                val dy = when (step.value) { "up" -> -0.22f; "down" -> 0.22f; else -> 0f }
                val x = width*(.5f-dx)
                val y = height*(.5f-dy)
                if (pill.contains(x.toInt(),y.toInt())) throw VoiceProblem("Say move, then retry.")
                if (!stillCurrent() || !ready()) return false
                GestureController.swipe(service,x,y,width*(.5f+dx),height*(.5f+dy))
            }
            else -> false
        }
    }

    @Volatile var previousPackage: String? = null
        private set
    @Volatile var launchedPackage: String? = null
        private set

    @Suppress("DEPRECATION")
    private fun launch(name: String): Boolean {
        previousPackage = service.rootInActiveWindow?.packageName?.toString()
        launchedPackage = null
        val pm = service.packageManager
        fun appLabel(text: String) = normalize(text).filterNot(Char::isWhitespace)
        val wanted = appLabel(name)
        val matches = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter { it.activityInfo.packageName == name || appLabel(it.loadLabel(pm).toString()) == wanted }
            .map { it.activityInfo.packageName }.distinct()
        if (matches.isEmpty() && wanted == "clock") {
            return runCatching {
                val alarms = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val resolved = alarms.resolveActivity(pm)?.packageName
                service.startActivity(alarms)
                launchedPackage = resolved?.takeUnless { it == "android" }
                true
            }.getOrDefault(false)
        }
        val pkg = matches.singleOrNull() ?: throw VoiceProblem("Say open and the exact app name.")
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return false
        if (!ready()) return false
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        launchedPackage = pkg
        return true
    }
}
