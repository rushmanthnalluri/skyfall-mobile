package dev.skyfall.portal.voice

import org.junit.Assert.*
import org.junit.Test

class HandsFreeTest {
    @Test fun namedContactsNumbersAndMessageTextStaySeparate() {
        assertEquals(Step(Op.DIAL, "jo smith"), Step.local("Call Jo Smith."))
        assertEquals(Step(Op.DIAL_ONLY, "+12125550123"), Step.local("Dial plus one 212 555 0123"))
        assertEquals(Step(Op.DIAL, "2025550123"), Step.local("Call two oh two five five five zero one two three"))
        assertEquals(Step(Op.MESSAGE, "jo smith\nCome at 5!"), Step.local("Send a message to Jo Smith saying Come at 5!"))
        assertNull(Step.local("call 555;111"))
        assertNull(Step.local("call *123#"))
        assertNull(Step.local("call 12"))
        assertNull(Step.local("text Jo"))
    }

    @Test fun contactChoiceNeedsSecondExplicitConfirmation() {
        val review = RecipientReview { 100L }
        val sms = Step(Op.MESSAGE, "alex\nI will be late")
        val first = Delivery(sms, Recipient("Alex", "2025550100"), true)
        val second = first.copy(to = Recipient("Alex", "2025550101"))
        assertTrue(review.begin(listOf(first, second)).contains("Option 2"))
        assertNull(review.answer("confirm message"))
        assertNull(review.answer("choose nine"))
        assertNull(review.answer("choose two"))
        assertTrue(review.prompt().contains("I will be late"))
        assertNull(review.answer("confirm call"))
        assertNull(review.answer("confirm"))
        assertEquals(second, review.answer("confirm message"))
        assertFalse(review.waiting)
        assertTrue(runCatching { review.answer("confirm message") }.isFailure)
    }

    @Test fun phoneReviewExpiresAndNeverUpgradesDrafts() {
        var clock = 0L
        val review = RecipientReview { clock }
        val call = Delivery(Step(Op.DIAL, "alex"), Recipient("Alex", "2025550101"), true)
        assertTrue(review.begin(listOf(call)).contains("confirm call"))
        clock = 90_000
        assertTrue(runCatching { review.answer("confirm call") }.isFailure)
        assertFalse(review.waiting)
        review.begin(listOf(call.copy(direct = false)))
        assertNull(review.answer("confirm call"))
        assertFalse(review.answer("confirm dialer")!!.direct)
        review.begin(listOf(call))
        review.clear()
        assertTrue(runCatching { review.answer("confirm call") }.isFailure)
    }

    @Test fun editAnOrderNoteBeforeApplyingIt() {
        val buffer = Dictation()
        buffer.edit("Please leave it at the front desk")
        buffer.edit("period")
        buffer.edit("new line")
        buffer.edit("No onions")
        buffer.edit("replace onions with peanuts")
        assertEquals("Please leave it at the front desk.\nNo peanuts", buffer.edit("read draft"))
        buffer.edit("undo")
        buffer.edit("delete last word")
        buffer.edit("chilli")
        assertTrue(buffer.text.endsWith("No chilli"))
        buffer.edit("clear draft")
        buffer.edit("literal undo")
        assertEquals("undo", buffer.text)
        buffer.edit("a".repeat(650))
        assertEquals("undo", buffer.text)
    }

    @Test fun canvasCommandsUseBoundedCells() {
        assertEquals(Step(Op.TAP, target = 37), Step.local("tap number thirty-seven"))
        assertEquals(Step(Op.DRAG, "9", 7), Step.local("drag from seven to nine"))
        assertEquals(Op.HOLD, Step.local("long press cell five")!!.op)
        assertEquals(Op.DOUBLE, Step.local("double tap 3")!!.op)
        assertEquals(Op.PINCH_OUT, Step.local("pinch out five")!!.op)
        assertNull(Step.local("drag zero to three"))
        assertNull(Step.local("drag four to four"))
        assertNull(Step.local("hold twelve"))
    }

    @Test fun readingContinuesInBatchesAndDetectsNewContent() {
        val screen = Screen("test", 1, emptyList(), (1..14).map { "line-$it" })
        val pages = screen.reading(true)
        assertEquals(3, pages.size)
        assertEquals("line-13. line-14", pages.last())
        assertNotEquals(screen.stamp(), screen.copy(lines = listOf("replacement")).stamp())
    }

    @Test fun plannerCannotChooseLocalGesturesOrCommunications() {
        for (action in gridActions + communicationActions + setOf(Op.DICTATE, Op.APPEND, Op.CLEAR)) {
            assertTrue(runCatching { Step.parse("""{"action":"${action.name}","target":1,"value":"5551212"}""") }.isFailure)
        }
        val tap = Step(Op.TAP, target = 1)
        for (label in listOf("Place order", "confirm", "Buy", "sell", "Submit_order", "Transfer funds")) {
            assertTrue(tap.isTransaction(label))
        }
        assertFalse(tap.isTransaction("Search"))
        val task = Task("Prepare dinner order", 12)
        task.clarify("vegetarian")
        task.clarify("no peanuts")
        assertEquals("vegetarian\nno peanuts", task.clarification)
    }

    @Test fun standbyRequiresAnExplicitWakePhrase() {
        assertTrue(isWakePhrase("Skyfall, wake up."))
        assertTrue(isWakePhrase("Sky fall resume"))
        assertFalse(isWakePhrase("open Skyfall"))
        assertFalse(isWakePhrase("Skyfall wake up and call Alex"))
    }

    @Test fun guidedOrderCanBeCorrectedAndRequiresAnExplicitStart() {
        val flow = GuidedTask(Guide.FOOD)
        assertNull(flow.answer("start task"))
        assertNull(flow.answer("Example Delivery"))
        assertNull(flow.answer("two bean burritos without cheese"))
        assertNull(flow.answer("15 dollars"))
        assertNull(flow.answer("delivery to the lobby"))
        assertNull(flow.answer("go back"))
        assertNull(flow.answer("pickup"))
        assertNull(flow.answer("confirm"))
        val goal = flow.answer("start task")!!
        assertTrue(goal.contains("pickup"))
        assertTrue(goal.contains("without cheese"))
        assertFalse(goal.contains("delivery to the lobby"))
        assertTrue(goal.contains("Never submit or pay"))
    }

    @Test fun quoteLookupCanBeResetAndDoesNotRequestATrade() {
        val flow = GuidedTask(Guide.QUOTE)
        flow.answer("Discarded app")
        flow.answer("start over")
        flow.answer("Test market")
        flow.answer("Example on NASDAQ")
        val goal = flow.answer("start task")!!
        assertTrue(goal.contains("Never recommend a trade or open an order ticket"))
        assertFalse(goal.contains("Discarded app"))
    }
}
