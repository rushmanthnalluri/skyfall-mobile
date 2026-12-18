package dev.skyfall.portal.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointNormalizerTest {

    @Test
    fun `normalizes http schemes and expands deviceId`() {
        assertEquals(
            "wss://studio.example.com/ws/dev-123",
            EndpointNormalizer.expandDeviceTemplate("https://studio.example.com/ws/{deviceId}", "dev-123"),
        )
        assertEquals(
            "ws://10.0.2.2:8765/ws/dev-1",
            EndpointNormalizer.expandDeviceTemplate("http://10.0.2.2:8765/ws/{deviceId}", "dev-1"),
        )
        assertEquals(
            "wss://relay.skyfall.dev/join",
            EndpointNormalizer.normalizeWsUrl("relay.skyfall.dev/join"),
        )
    }

    @Test
    fun `validates websocket URLs and redacts secrets`() {
        assertTrue(EndpointNormalizer.isValidWsUrl("wss://example.com/ws"))
        assertTrue(EndpointNormalizer.isValidWsUrl("ws://127.0.0.1:8765"))
        assertFalse(EndpointNormalizer.isValidWsUrl("ftp://example.com"))
        assertFalse(EndpointNormalizer.isValidWsUrl(""))

        assertEquals("skf_abc", EndpointNormalizer.normalizeToken("Bearer skf_abc"))
        assertEquals(
            "wss://host/ws?token=***",
            EndpointNormalizer.redactSecrets("wss://host/ws?token=secret123"),
        )
        assertEquals(
            "Authorization: Bearer ***",
            EndpointNormalizer.redactSecrets("Authorization: Bearer skf_live_999"),
        )
    }
}
