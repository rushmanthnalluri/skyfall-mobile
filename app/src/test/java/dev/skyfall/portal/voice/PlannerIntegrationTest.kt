package dev.skyfall.portal.voice

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlannerIntegrationTest {
    @Test fun twoTurnsSendFreshScreenAndNoPreviousTypedText() {
        val server = MockWebServer()
        for (command in listOf("""{"action":"type","target":0,"value":"private draft"}""",
            """{"action":"done","value":"Ready"}""")) {
            val choice = JSONObject().put("message",JSONObject().put("content",command))
            val data = JSONObject().put("choices",JSONArray().put(choice))
            server.enqueue(MockResponse().setBody(data.toString()))
        }
        server.start()
        try {
            val planner = Planner(Profile(3,"local",server.url("/v1/chat/completions").toString(),"",5,false))
            val task = Task("Write a draft",5)
            val step = planner.next(task,JSONObject().put("screen","first"),null)
            assertTrue(step.review(true,"Compose"))
            task.performed.add(step)
            assertEquals(Op.DONE,planner.next(task,JSONObject().put("screen","second"),null).op)
            assertTrue(server.takeRequest().body.readUtf8().contains("first"))
            val second = server.takeRequest().body.readUtf8()
            assertTrue(second.contains("second"))
            assertFalse(second.contains("private draft"))
            planner.cancel()
            assertTrue(runCatching { planner.next(task,JSONObject(),null) }.isFailure)
            assertEquals(2,server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
