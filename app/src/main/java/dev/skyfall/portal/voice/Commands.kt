package dev.skyfall.portal.voice

import org.json.JSONObject
import java.util.Locale

/** Only these six actions can reach the device from the planner. */
enum class Op { TAP, TYPE, APP, SWIPE, BACK, HOME, DONE, ASK, DIAL, MESSAGE, READ, NUMBERS, HIDE, RECENTS, TASK, GRID, TOUCH, ZOOM, DISMISS,
    DIAL_ONLY, HOLD, DOUBLE, DRAG, PINCH_IN, PINCH_OUT, READ_MORE, READ_TEXT, DICTATE, APPEND, CLEAR,
    NOTIFICATIONS, QUICK_SETTINGS, VOLUME_UP, VOLUME_DOWN }

data class Step(val op: Op, val value: String = "", val target: Int? = null) {
    fun isTransaction(label: String): Boolean = op == Op.TAP && transaction.containsMatchIn(label)

    fun review(planned: Boolean, label: String): Boolean =
        op in setOf(Op.TAP, Op.TYPE) && (planned || label.isBlank() || isTransaction(label) || consequential.containsMatchIn(label))

    companion object {
        private val transaction = Regex(
            "buy|sell|trade|transfer|pay|checkout|purchase|place[ _-]?order|submit[ _-]?order|confirm|invest|withdraw",
            RegexOption.IGNORE_CASE,
        )
        private val consequential = Regex(
            "send|pay|submit|buy|order|checkout|confirm|purchase|place|delete|transfer|sell|trade|call|post|publish|subscribe|allow|install|continue|accept|agree|sign|remove|share|dial|book|save|\\bok\\b",
            RegexOption.IGNORE_CASE,
        )
        private val directions = mapOf("up" to "down", "down" to "up", "left" to "right", "right" to "left")

        fun local(raw: String): Step? {
            val original = raw.trim()
            val input = normalize(original)
            when (input) {
                "dictate", "start dictation" -> return Step(Op.DICTATE)
                "clear field", "clear text" -> return Step(Op.CLEAR)
                "read more", "next controls" -> return Step(Op.READ_MORE)
                "read text", "read page" -> return Step(Op.READ_TEXT)
                "notifications", "show notifications" -> return Step(Op.NOTIFICATIONS)
                "quick settings", "show quick settings" -> return Step(Op.QUICK_SETTINGS)
                "volume up", "louder" -> return Step(Op.VOLUME_UP)
                "volume down", "quieter" -> return Step(Op.VOLUME_DOWN)
                "home", "go home" -> return Step(Op.HOME)
                "back", "go back" -> return Step(Op.BACK)
                "recent apps", "recents" -> return Step(Op.RECENTS)
                "show numbers", "numbers" -> return Step(Op.NUMBERS)
                "show grid", "grid" -> return Step(Op.GRID)
                "hide grid" -> return Step(Op.DISMISS)
                "hide numbers" -> return Step(Op.HIDE)
                "read screen", "read the screen", "what's on screen" -> return Step(Op.READ)
            }
            SpokenCommands.communication(original)?.let { return it }
            SpokenCommands.gesture(input)?.let { return it }
            val arg = input.substringAfter(' ', "").trim()
            if (arg.isEmpty()) return null
            val literal = original.substringAfter(' ').trim()
            return when (input.substringBefore(' ')) {
                "task" -> Step(Op.TASK, literal)
                "open", "launch" -> Step(Op.APP, arg)
                "append" -> Step(Op.APPEND, literal)
                "type", "write" -> Step(Op.TYPE, literal)
                "tap", "press", "click", "touch", "zoom" -> {
                    val part = arg.removePrefix("number ")
                    val id = SpokenCommands.index(part)
                    when (input.substringBefore(' ')) {
                        "zoom" -> id?.let { Step(Op.ZOOM,target=it) }
                        "touch" -> id?.let { Step(Op.TOUCH,target=it) }
                        else -> if (id == null) Step(Op.TAP, arg) else Step(Op.TAP, target = id)
                    }
                }
                "swipe" -> if (arg in directions) Step(Op.SWIPE, arg) else null
                "scroll" -> directions[arg]?.let { Step(Op.SWIPE, it) }
                else -> null
            }
        }

        fun parse(json: String): Step {
            val obj = JSONObject(json)
            val op = Op.valueOf(obj.getString("action").uppercase(Locale.ROOT))
            val value = (obj.opt("value") as? String).orEmpty()
            require(value.length <= 800)
            return when (op) {
                Op.TAP, Op.TYPE -> {
                    val id = obj.get("target")
                    require(id is Int && id in 0..10000)
                    if (op == Op.TYPE) require(value.isNotBlank())
                    Step(op, if (op == Op.TYPE) value else "", id)
                }
                Op.SWIPE -> Step(op, value.also { require(it in directions) })
                Op.APP, Op.DONE, Op.ASK -> Step(op, value.also { require(it.isNotBlank()) })
                Op.BACK, Op.HOME -> Step(op)
                else -> error("Unsupported planner action")
            }
        }
    }
}

fun normalize(text: String) = text.lowercase(Locale.ROOT).trim().trimEnd('.', '?', '!')

/** Confirmation is one use, tied to the exact screen and expires even if speech stalls. */
class Approval(private val now: () -> Long) {
    private var pending: Pair<Step, String>? = null
    private var deadline = 0L
    val waiting get() = pending != null
    fun offer(step: Step, screen: String) {
        pending = step to screen
        deadline = now() + if (step.op == Op.TYPE && step.value.length > 250) 90_000 else 45_000
    }
    fun take(screen: String): Step? {
        val item = pending
        clear()
        return item?.takeIf { it.second == screen && now() < deadline }?.first
    }
    fun clear() { pending = null }
}

class Task(val goal: String, val limit: Int) {
    val performed = mutableListOf<Step>()
    var clarification = ""
        private set
    fun clarify(answer: String) {
        clarification = (clarification + "\n" + answer.take(500)).trim().takeLast(2500)
    }
    fun checkNext(step: Step) {
        require(performed.size < limit)
        require(performed.takeLast(2) != listOf(step, step))
    }
}
