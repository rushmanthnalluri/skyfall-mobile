package dev.skyfall.portal.voice

/** Gather the request locally. An explicit start is required before invoking the planner. */
internal enum class Guide(val questions: List<String>, val instruction: String) {
    FOOD(
        listOf(
            "Which food app should I open?",
            "What food, quantities and preferences should I look for?",
            "What is your budget, including fees?",
            "Pickup or delivery? Include any instructions, without your address.",
        ),
        "Prepare a cart for review. Check quantities, substitutions, special instructions and the full total. " +
            "Ask if uncertain. Stop before checkout. Never submit or pay.",
    ),
    QUOTE(
        listOf(
            "Which market app should I open?",
            "Which company or symbol and exchange should I find?",
        ),
        "Read the displayed quote, currency and timestamp if visible. Say what is missing. " +
            "Only look up public information. Never recommend a trade or open an order ticket.",
    );

    companion object {
        fun forCommand(command: String) = when (command) {
            "order food", "plan a food order", "food order" -> FOOD
            "look up a stock", "stock quote", "market lookup" -> QUOTE
            else -> null
        }
    }
}

internal class GuidedTask(private val guide: Guide) {
    private val answers = mutableListOf<String>()
    private val ready get() = answers.size == guide.questions.size
    val prompt: String get() = if (!ready) guide.questions[answers.size] + " Say go back to correct an answer."
        else "Review. " + answers.joinToString(". ") + ". " + when (guide) {
            Guide.FOOD -> "I will stop before checkout."
            Guide.QUOTE -> "Quote lookup only."
        } + " Say start task to share this with your provider, go back, or cancel."

    fun answer(phrase: String): String? {
        when (normalize(phrase)) {
            "back", "go back", "undo" -> if (answers.isNotEmpty()) answers.removeAt(answers.lastIndex)
            "start over" -> answers.clear()
            "start task" -> if (ready) {
                val details = guide.questions.zip(answers).joinToString("\n") { (q, a) -> "$q $a" }
                return guide.instruction + "\n" + details
            }
            else -> if (!ready && phrase.isNotBlank() && phrase.length <= 200) answers.add(phrase)
        }
        return null
    }
}
