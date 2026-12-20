package com.tubelite.player.ota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeOtaUpdateManagerTest {

    @Test
    fun parsesGitHubAndLanReleaseForTubeLite() {
        val ghJson = """
            {
              "tag_name": "v1.3.0",
              "body": "Improved speed",
              "assets": [
                { "name": "AdShield-v2.2.0.apk", "browser_download_url": "https://example.com/AdShield.apk" },
                { "name": "TubeLite-v1.3.0.apk", "browser_download_url": "https://example.com/TubeLite.apk" }
              ]
            }
        """.trimIndent()

        val rel = OtaUpdateManager.parseReleaseJson(ghJson, "com.tubelite.player", "TubeLite")
        assertNotNull(rel)
        assertEquals("1.3.0", rel!!.versionName)
        assertEquals("https://example.com/TubeLite.apk", rel.apkUrl)
        assertTrue(OtaUpdateManager.isNewerRelease(5, "1.2.0", 0, rel.versionName))
    }
}
