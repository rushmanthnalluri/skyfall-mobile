package dev.skyfall.portal.installer

import org.junit.Assert.*
import org.junit.Test

class ApkInstallManagerTest {
    @Test fun acceptsOneOrMultipleApksInOrder() {
        val urls = listOf("https://example.test/base.apk", "https://example.test/config.en.apk")
        assertEquals(urls, ApkInstallManager.validateDownloads(urls).map { it.toString() })
        assertEquals(1, ApkInstallManager.validateDownloads(urls.take(1)).size)
    }

    @Test fun autoAcceptRequiresOptInAndHttpsForEverySplit() {
        val urls = listOf("https://example.test/base.apk", "https://example.test/config.en.apk")
        val secure = ApkInstallManager.validateDownloads(urls)
        val mixed = ApkInstallManager.validateDownloads(urls + "http://example.test/split.apk")
        assertFalse(ApkInstallManager.mayRequestAutoAccept(secure, false))
        assertTrue(ApkInstallManager.mayRequestAutoAccept(secure, true))
        assertFalse(ApkInstallManager.mayRequestAutoAccept(mixed, true))
    }

    @Test fun validatesEntireSetBeforeCreatingInstallerSession() {
        assertTrue(runCatching { ApkInstallManager.validateDownloads(emptyList()) }.isFailure)
        for (bad in listOf("file:///base.apk", "https://user@example.test/base.apk", "")) {
            assertTrue(runCatching {
                ApkInstallManager.validateDownloads(listOf("https://example.test/base.apk", bad))
            }.isFailure)
        }
    }
}
