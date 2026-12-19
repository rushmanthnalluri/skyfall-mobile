package dev.skyfall.portal.voice

import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.model.UiBounds
import dev.skyfall.portal.model.UiNodeElement
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceTest {
    @Test fun handsFreeVocabularyPreservesDictationAndZeroBasedBadges() {
        assertEquals(Step(Op.TYPE, "Hi Sam!"),Step.local("Type Hi Sam!"))
        assertEquals(Step(Op.TAP,target=0),Step.local("tap zero"))
        assertEquals(Step(Op.TAP,target=5),Step.local("Tap number five."))
        assertEquals(Step(Op.TAP,"send"),Step.local("tap Send"))
        assertEquals(Step(Op.SWIPE,"up"),Step.local("Scroll down"))
        assertEquals(Step(Op.APP,"alight motion"),Step.local("Open Alight Motion"))
        assertEquals(Step(Op.DIAL,"+1234567"),Step.local("call +1 234 567"))
        assertNull(Step.local("call *123#"))
        assertEquals(Step(Op.MESSAGE,"5551212\nSee you soon!"),
            Step.local("Message 555 1212 saying See you soon!"))
        assertNull(Step.local("Message 5551212"))
        assertTrue(runCatching { Step.parse("""{"action":"message","value":"123"}""") }.isFailure)
        assertNull(Step.local("confirm"))
        assertNull(Step.local("something unrelated"))
    }

    @Test fun voiceGridSubdividesTheSelectedRegion() {
        val screen = UiBounds(0,0,900,1800)
        assertEquals(UiBounds(300,600,600,1200),screen.cell(5))
        assertEquals(UiBounds(500,1000,600,1200),screen.cell(5).cell(9))
        assertEquals(Step(Op.ZOOM,target=5),Step.local("zoom five"))
        assertEquals(Step(Op.TOUCH,target=2),Step.local("touch 2"))
        assertTrue(runCatching { Step.parse("""{"action":"touch","target":2}""") }.isFailure)
    }

    @Test fun plannerHasNoAccessToLocalOnlyOperations() {
        for (bad in listOf("""{"action":"confirm"}""", """{"action":"dial","value":"123"}""",
            """{"action":"tap","target":-1}""","""{"action":"tap","target":"5"}""",
            """{"action":"tap","target":1.5}""","""{"action":"swipe","value":"delete"}""",
            """{"action":"type","value":"oops"}""","""{"action":"task"}""")) {
            assertTrue(bad, runCatching { Step.parse(bad) }.isFailure)
        }
    }

    @Test fun approvalIsBoundToScreenSingleUseAndTime() {
        var clock = 0L
        val gate = Approval { clock }
        val tap = Step(Op.TAP,target=1)
        gate.offer(tap,"A")
        assertNull(gate.take("B"))
        assertNull(gate.take("A"))
        gate.offer(tap,"A")
        clock = 45_001
        assertNull(gate.take("A"))
        gate.offer(tap,"A")
        assertEquals(tap, gate.take("A"))
        assertNull(gate.take("A"))
        assertTrue(tap.review(true,"unrelated"))
        assertTrue(tap.review(false,"Send message"))
        assertFalse(tap.review(false,"Search"))
    }

    @Test fun boundedTaskStopsOnLoopsAndBudget() {
        val run = Task("find music",3)
        val back = Step(Op.BACK)
        run.performed.addAll(listOf(back,back))
        assertTrue(runCatching { run.checkNext(back) }.isFailure)
        run.performed.add(Step(Op.HOME))
        assertTrue(runCatching { run.checkNext(Step(Op.APP,"Clock")) }.isFailure)
    }

    @Test fun endpointsAreBoundToProviderAndImagesAreOptIn() {
        val local = Profile(3,"local","http://127.0.0.1:8899/v1/chat/completions","secret",5,false)
        val req = Planner.request(local,JSONObject(),null)
        assertEquals(local.endpoint(),req.url.toString())
        assertEquals("Bearer secret",req.header("Authorization"))
        assertTrue(runCatching { Planner.request(local,JSONObject(),"png") }.isFailure)
        for (url in listOf("http://remote.test","https://key@remote.test","file:///x","https://h/?key=x")) {
            assertTrue(runCatching { Profile.requireEndpoint(url) }.isFailure)
        }
        val gemini = Planner.request(Profile(2,"test","","secret",4,true),JSONObject(),"pixels")
        assertEquals("generativelanguage.googleapis.com",gemini.url.host)
        assertEquals("secret",gemini.header("x-goog-api-key"))
        assertFalse(gemini.url.toString().contains("secret"))
        val open = Planner.request(Profile(1,"model","","secret",4,true),JSONObject(),"pixels")
        assertEquals("api.openai.com",open.url.host)
        for (request in listOf(gemini,open)) {
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val body = buffer.readUtf8()
            assertTrue(body.contains("pixels"))
            assertFalse(body.contains("secret"))
        }
    }

    @Test fun bothProtocolsResolveAnIndexedAction() {
        val command = """{"action":"tap","target":0}"""
        val content = JSONObject().put("parts",JSONArray().put(JSONObject().put("text",command)))
        val gemini = JSONObject().put("candidates",JSONArray().put(JSONObject().put("content",content)))
        val choice = JSONObject().put("message",JSONObject().put("content",command))
        val open = JSONObject().put("choices",JSONArray().put(choice))
        assertEquals(Step(Op.TAP,target=0),Planner.decode(2,gemini))
        assertEquals(Planner.decode(1,open), Planner.decode(2,gemini))
    }

    @Test fun clockLessonRequiresTheSpokenTabToBecomeSelected() {
        val tutorial = FirstSession(false)
        assertTrue(tutorial.welcome().contains("Clock"))
        tutorial.opened("clock")
        val node = UiNodeElement(4,"Button","clock","tab","Timer","","",UiBounds(0,0,40,40),
            true,false,false,false,false,false,true,false,false,true,true,NodeCategory.CLICKABLE)
        val screen = Screen("clock", 1, listOf(node), emptyList())
        val tap = Step(Op.TAP, target = 4)
        assertEquals("", tutorial.afterReading(screen.copy(pkg = "other"), 0))
        assertNull(tutorial.target(tap, screen))
        assertTrue(tutorial.afterReading(screen, 0).contains("tap 4"))
        assertNull(tutorial.target(tap, screen.copy(window = 2)))
        assertNull(tutorial.target(tap, screen.copy(controls = listOf(node.copy(text = "Alarm")))))
        val selected = node.copy(selected = true)
        assertNull(tutorial.target(tap, screen.copy(controls = listOf(selected))))
        val tab = tutorial.target(tap, screen)!!
        assertFalse(tab.matches(screen))
        val after = screen.copy(controls = listOf(selected.copy(index = 8)))
        assertTrue(tab.matches(after))
        assertFalse(tab.matches(after.copy(window = 2)))
        assertFalse(tab.matches(after.copy(pkg = "other")))
        assertFalse(tab.matches(after.copy(controls = listOf(selected.copy(text = "Alarm")))))
        assertFalse(tab.matches(after.copy(controls = listOf(selected.copy(resourceId = "other")))))
        assertFalse(tab.matches(after.copy(controls = listOf(selected, selected))))
        assertTrue(tutorial.welcome().contains("Clock"))
        tutorial.verified()
        assertFalse(tutorial.welcome().contains("Clock"))
    }

    @Test fun numberedVoiceTapRequiresAnUnchangedAnnouncedTarget() {
        val n = UiNodeElement(1,"Button","app","timer","Timer","","",UiBounds(10,10,90,90),
            true,false,false,false,false,false,true,false,false,true,true,NodeCategory.CLICKABLE)
        val controls = listOf(n) + (2..7).map { n.copy(index = it) }
        val screen = Screen("app",1,controls,listOf("12:01"))
        val heard = SpokenTargets()
        assertFalse(heard.matches(screen, 1))
        heard.announce(screen, 0)
        assertTrue(heard.matches(screen.copy(lines = listOf("12:02")), 1))
        assertFalse(heard.matches(screen, 7))
        assertFalse(heard.matches(screen.copy(window = 2), 1))
        assertFalse(heard.matches(screen.copy(controls = listOf(n.copy(text = "Other"))), 1))
        assertFalse(heard.matches(screen.copy(controls = listOf(n.copy(enabled = false))), 1))
        heard.announce(screen, 1)
        assertTrue(heard.matches(screen, 7))
        assertFalse(heard.matches(screen, 1))
        heard.clear()
        assertFalse(heard.matches(screen, 7))
    }

    @Test fun labelsMustResolveUniquelyAndEditsRequireFocus() {
        val node = UiNodeElement(1,"Button","app","id","Send","","",UiBounds(10,10,90,90),
            true,false,false,false,false,false,true,false,false,true,true,NodeCategory.CLICKABLE)
        val screen = Screen("app",1,listOf(node,node.copy(index=2)),emptyList())
        assertTrue(runCatching { screen.resolve(Step(Op.TAP,"send")) }.isFailure)
        assertEquals(node,screen.resolve(Step(Op.TAP,target=1)))
        assertTrue(runCatching { screen.resolve(Step(Op.TYPE,"Hello",1)) }.isFailure)
        assertEquals("",node.copy(password=true).label())
        assertEquals("",node.copy(editable=true).label())
    }
}
