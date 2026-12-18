package dev.skyfall.portal.triggers

import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TriggerEngineTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun `validator rejects invalid rules and accepts valid weekly and battery rules`() {
        val bad = TriggerRule(
            name = "",
            source = TriggerSource.BATTERY_LEVEL_CHANGED,
            promptTemplate = "",
            thresholdValue = 150,
        )
        val errors = TriggerValidator.validate(bad)
        assertTrue(errors.any { it.contains("name") })
        assertTrue(errors.any { it.contains("promptTemplate") })
        assertTrue(errors.any { it.contains("0..100") })

        val goodWeekly = TriggerRule(
            name = "Morning Digest",
            source = TriggerSource.TIME_WEEKLY,
            promptTemplate = "Summarize inbox",
            dailyHour = 9,
            dailyMinute = 30,
            weekdays = listOf(1, 3, 5),
        )
        assertTrue(TriggerValidator.validate(goodWeekly).isEmpty())
    }

    @Test
    fun `matcher and template renderer process notification and battery events`() {
        val rule = TriggerRule(
            name = "Bank OTP",
            source = TriggerSource.NOTIFICATION_POSTED,
            promptTemplate = "Code from {{package}}: {{title}} -> {{text}}",
            packageFilter = "com.bank",
            packageMatchMode = StringMatchMode.CONTAINS,
            textFilter = "OTP\\s+\\d{4}",
            textMatchMode = StringMatchMode.REGEX,
        )
        val event = DeviceEvent(
            type = DeviceEventType.NOTIFICATION_POSTED,
            timestamp = 1700000000000L,
            payload = JSONObject()
                .put("package", "com.bank.mobile")
                .put("title", "Security")
                .put("text", "Your OTP 4829 expires soon"),
        )
        assertTrue(TriggerMatcher.matches(rule, event))
        val rendered = TriggerTemplateRenderer.render(rule.promptTemplate, rule, event)
        assertEquals("Code from com.bank.mobile: Security -> Your OTP 4829 expires soon", rendered)

        val wrongPkg = DeviceEvent(
            type = DeviceEventType.NOTIFICATION_POSTED,
            payload = JSONObject().put("package", "com.other").put("text", "Your OTP 4829"),
        )
        assertFalse(TriggerMatcher.matches(rule, wrongPkg))
    }

    @Test
    fun `engine persists rules and enforces cooldown and maxLaunchCount`() {
        TriggerEngine.initForTesting(tempDir.root)
        val rule = TriggerEngine.saveRule(
            TriggerRule(
                id = "rule-cooldown",
                name = "Low Battery",
                source = TriggerSource.BATTERY_LEVEL_CHANGED,
                promptTemplate = "Battery at {{battery_level}}%",
                thresholdComparison = ThresholdComparison.BELOW_OR_EQUAL,
                thresholdValue = 20,
                cooldownSeconds = 60,
                maxLaunchCount = 2,
            ),
        )

        val event = DeviceEvent(
            type = DeviceEventType.BATTERY_LEVEL_CHANGED,
            payload = JSONObject().put("battery_level", 15),
        )

        val first = TriggerEngine.executeRule(rule, event, isTest = false)
        assertEquals("Battery at 15%", first.renderedPrompt)

        val secondCooldown = TriggerEngine.executeRule(rule, event, isTest = false)
        assertEquals(TriggerDisposition.SKIPPED_COOLDOWN, secondCooldown.disposition)

        val testBypass = TriggerEngine.testRule(rule.id)
        assertTrue(testBypass.isTest)
        assertEquals(1, TriggerEngine.getRule(rule.id)?.launchCount)
        assertEquals(3, TriggerEngine.listRuns(10).size)
    }
}
