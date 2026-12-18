package dev.skyfall.portal.voice

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.model.UiNodeElement
import dev.skyfall.portal.model.UiBounds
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

    fun stamp() = "$window/${forModel()}/" + controls.joinToString { "${it.index}:${it.resourceId}:${it.bounds}:${it.label()}" }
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
        val tree = StateHub.extractTree(service) ?: throw VoiceProblem("Accessibility disconnected.")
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
        if (root.windowId != service.rootInActiveWindow?.windowId) throw VoiceProblem("The screen changed.")
        return Screen(pkg, root.windowId, tree.interactiveElements.filter { it.packageName == pkg }, lines.toList())
    }

    fun execute(step: Step, screen: Screen?, pill: Rect, cell: UiBounds?): Boolean {
        if (!ready()) return false
        if (screen != null && service.rootInActiveWindow?.windowId != screen.window) return false
        return when (step.op) {
            Op.HOME -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            Op.BACK -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Op.RECENTS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            Op.APP -> launch(step.value)
            Op.MESSAGE -> {
                val number = step.value.substringBefore('\n')
                val compose = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto",number,null))
                    .putExtra("sms_body",step.value.substringAfter('\n'))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                service.startActivity(compose)
                true
            }
            Op.DIAL -> {
                service.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", step.value, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }
            Op.NUMBERS, Op.HIDE -> {
                ConfigStore.overlayEnabled = step.op == Op.NUMBERS
                if (ConfigStore.overlayEnabled) ConfigStore.overlayShowBadges = true
                StateHub.refreshOverlay(service)
                true
            }
            Op.TAP, Op.TOUCH -> {
                val b = cell ?: checkNotNull(screen).resolve(step).bounds
                if (pill.contains(b.centerX,b.centerY)) throw VoiceProblem("Say move to shift the voice panel, then retry.")
                GestureController.tap(service,b.centerX.toFloat(),b.centerY.toFloat())
            }
            Op.TYPE -> {
                val target = checkNotNull(screen).resolve(step)
                val field = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
                val rect = Rect().also { field.getBoundsInScreen(it) }
                if (field.isPassword || !field.isEditable || field.packageName?.toString() != screen.pkg ||
                    !rect.contains(target.bounds.centerX,target.bounds.centerY)) return false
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
                GestureController.swipe(service,x,y,width*(.5f+dx),height*(.5f+dy))
            }
            else -> false
        }
    }

    @Suppress("DEPRECATION")
    private fun launch(name: String): Boolean {
        val pm = service.packageManager
        val matches = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
            .filter { it.activityInfo.packageName == name || normalize(it.loadLabel(pm).toString()) == normalize(name) }
            .map { it.activityInfo.packageName }.distinct()
        val pkg = matches.singleOrNull() ?: throw VoiceProblem("Say open and the exact app name.")
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return false
        if (!ready()) return false
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
