package dev.skyfall.portal.voice

internal fun isWakePhrase(raw: String): Boolean =
    normalize(raw).matches(Regex("sky ?fall,? +(?:wake up|resume)"))

/** Local commands only. Never deserialize these from a provider response. */
internal object SpokenCommands {
    private val units = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(" ")
    private val letters = Regex("[\\p{L} .’'-]{1,64}")
    private val phone = Regex("\\+?[0-9]{3,15}")

    fun index(text: String): Int? {
        val words = normalize(text).removePrefix("number ").replace('-', ' ')
        if (words.matches(Regex("[0-9]{1,4}"))) return words.toInt()
        units.indexOf(words).takeIf { it >= 0 }?.let { return it }
        val parts = words.split(' ')
        val ten = tens.indexOf(parts.first())
        if (ten < 0 || parts.size > 2) return null
        val unit = if (parts.size == 1) 0 else units.indexOf(parts.last()).takeIf { it in 1..9 } ?: return null
        return (ten + 2) * 10 + unit
    }

    fun number(raw: String): String? {
        val compact = normalize(raw).replace(Regex("[() .-]"), "")
        if (phone.matches(compact)) return compact
        val words = normalize(raw).split(Regex("\\s+"))
        val digits = StringBuilder()
        for ((i, word) in words.withIndex()) {
            when {
                i == 0 && word == "plus" -> digits.append('+')
                word == "oh" -> digits.append('0')
                word.matches(Regex("[0-9]+")) -> digits.append(word)
                else -> digits.append(units.indexOf(word).takeIf { it in 0..9 } ?: return null)
            }
        }
        return digits.toString().takeIf(phone::matches)
    }

    private fun recipient(text: String): String? = number(text) ?: normalize(text).takeIf {
        letters.matches(it) && it.any(Char::isLetter) && it.split(" ").none { word -> word in units }
    }

    fun communication(raw: String): Step? {
        val call = Regex("(?i)(call|dial) +(.+)").matchEntire(raw)
        if (call != null) {
            val who = recipient(call.groupValues[2]) ?: return null
            return Step(if (normalize(call.groupValues[1]) == "call") Op.DIAL else Op.DIAL_ONLY, who)
        }
        val message = Regex("(?i)(?:send (?:a )?)?(?:message|text|sms)(?: to)? +(.+?) +saying +(.+)")
            .matchEntire(raw) ?: return null
        val who = recipient(message.groupValues[1]) ?: return null
        val body = message.groupValues[2].trim()
        if (body.length !in 1..450) return null
        return Step(Op.MESSAGE, "$who\n$body")
    }

    fun gesture(text: String): Step? {
        val match = Regex("(hold|long press|double tap|pinch in|pinch out)(?: cell)? (.+)").matchEntire(text)
        if (match != null) {
            val cell = index(match.groupValues[2])?.takeIf { it in 1..9 } ?: return null
            val op = when (match.groupValues[1]) {
                "double tap" -> Op.DOUBLE
                "pinch in" -> Op.PINCH_IN
                "pinch out" -> Op.PINCH_OUT
                else -> Op.HOLD
            }
            return Step(op, target = cell)
        }
        val drag = Regex("drag (?:from )?(?:cell )?(.+?) to (?:cell )?(.+)").matchEntire(text) ?: return null
        val from = index(drag.groupValues[1])?.takeIf { it in 1..9 } ?: return null
        val to = index(drag.groupValues[2])?.takeIf { it in 1..9 && it != from } ?: return null
        return Step(Op.DRAG, to.toString(), from)
    }
}

internal val gridActions = setOf(Op.TOUCH, Op.DOUBLE, Op.HOLD, Op.DRAG, Op.PINCH_IN, Op.PINCH_OUT)
internal val communicationActions = setOf(Op.MESSAGE, Op.DIAL, Op.DIAL_ONLY)

/** Draft text remains in memory until applied to a focused field or discarded. */
internal class Dictation {
    private val versions = ArrayDeque<String>()
    var text = ""
        private set

    fun edit(phrase: String): String {
        val cmd = normalize(phrase)
        if (cmd == "undo" || cmd == "undo that") {
            text = versions.removeLastOrNull() ?: return "Nothing to undo."
            return "Undone."
        }
        if (cmd == "read draft") return text.ifBlank { "The draft is empty." }
        val replace = Regex("(?i)replace (.+?) with (.+)").matchEntire(phrase)
        val next = when {
            cmd == "clear draft" -> ""
            cmd == "delete last word" -> text.trimEnd().dropLastWhile { !it.isWhitespace() }.trimEnd()
            cmd == "new line" -> text.trimEnd() + "\n"
            cmd == "comma" -> text.trimEnd() + ","
            cmd == "period" || cmd == "full stop" -> text.trimEnd() + "."
            cmd == "question mark" -> text.trimEnd() + "?"
            replace != null -> {
                val old = replace.groupValues[1]
                if (!text.contains(old, true)) return "Those words are not in the draft."
                text.replaceFirst(old, replace.groupValues[2], ignoreCase = true)
            }
            else -> text + (if (text.isEmpty() || text.endsWith('\n')) "" else " ") +
                phrase.replaceFirst(Regex("(?i)^literal +"), "")
        }
        if (next.length > 600) return "Draft full. Say finish dictation or cancel."
        if (versions.size == 20) versions.removeFirst()
        versions.addLast(text)
        text = next
        return "Ready."
    }
}
