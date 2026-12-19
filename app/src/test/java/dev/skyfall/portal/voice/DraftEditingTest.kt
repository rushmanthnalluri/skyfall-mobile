package dev.skyfall.portal.voice

import org.junit.Assert.*
import org.junit.Test

class DraftEditingTest {
    @Test fun changesLowercaseSecondSentenceWithoutChangingFirstOrThird() {
        val draft = Dictation("one. two? three.")
        assertEquals("Ready.", draft.edit("change the second sentence to Meet at 3.15"))
        assertEquals("one. Meet at 3.15? three.", draft.text)
        assertEquals("Undone.", draft.edit("undo"))
        assertEquals("one. two? three.", draft.text)
        assertEquals("That sentence is not in the draft.", draft.edit("replace sentence 9 with nothing"))
    }

    @Test fun explicitSpellingUsesExactNameAndLeavesNormalCommandsAlone() {
        assertEquals("alex o'neil", SpokenCommands.spelledName("alpha L echo X space O apostrophe N E I L"))
        assertNull(SpokenCommands.spelledName("unknown codeword"))
        assertEquals("A, N, N, hyphen, M, A, R, I, E", SpokenCommands.spellNameForReadback("Ann-Marie"))
        assertEquals(Step(Op.DIAL, "alex"), SpokenCommands.communication("call spelled A L E X"))
        assertEquals(Step(Op.DIAL, "alex smith"), SpokenCommands.communication("call Alex Smith"))
        assertEquals(Step(Op.MESSAGE, "alex\nSee you"), SpokenCommands.communication("text spelled alpha lima echo xray saying See you"))
        assertNull(SpokenCommands.communication("call spelled alphabet"))
    }

    @Test fun spellingDoesNotConsumeConfirmationOrExtendDeadline() {
        var now = 0L
        val review = RecipientReview { now }
        val call = Step(Op.DIAL_ONLY, "ann")
        val ann = Delivery(call, Recipient("Ann", "1234567890"), direct = false)
        val second = Delivery(call, Recipient("Ann Other", "9999999999"), direct = false)
        review.begin(listOf(ann, second))
        assertTrue(review.spellName().startsWith("Choose"))
        assertNull(review.answer("choose one"))
        assertTrue(review.spellName().contains("A, N, N"))
        assertEquals(ann, review.answer("confirm dialer"))
        review.begin(listOf(ann))
        now = 90_000
        assertThrows(VoiceProblem::class.java) { review.spellName() }
        assertFalse(review.waiting)
    }
}
