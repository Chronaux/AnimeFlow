package dev.animeflow.update

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UpdateManifestTest {
    private fun json(code: Int, name: String = "0.1.3", sha: String = "a".repeat(64)): String =
        """
        {
          "schema": 1,
          "packageName": "dev.animeflow",
          "versionCode": $code,
          "versionName": "$name",
          "apkUrl": "https://github.com/Chronaux/AnimeFlow-Updates/releases/download/v$name/AnimeFlow-$name.apk",
          "sha256": "$sha",
          "notes": "Player improvements"
        }
        """.trimIndent()

    @Test fun ignoresCurrentAndPreviousVersions() {
        assertNull(parseLatestRelease(json(4), 4))
        assertNull(parseLatestRelease(json(3), 4))
    }

    @Test fun parsesNewReleaseAndChecksum() {
        val result = parseLatestRelease(json(5), 4)!!
        assertEquals(5L, result.versionCode)
        assertEquals("0.1.3", result.versionName)
        assertEquals(64, result.sha256.length)
    }

    @Test fun bootstrapManifestDoesNotOfferAnInstall() {
        assertNull(parseLatestRelease(
            """{"schema":1,"packageName":"dev.animeflow","versionCode":0,"versionName":"0.0.0","apkUrl":"","sha256":""}""",
            4
        ))
    }

    @Test fun rejectsUntrustedDownloadHost() {
        try {
            parseLatestRelease(
                json(5).replace("https://github.com/", "https://evil.example/"), 4
            )
            fail("Should refuse unknown APK host")
        } catch (_: IOException) {
        }
    }

    @Test fun rejectsCorruptChecksum() {
        try {
            parseLatestRelease(json(5, sha = "invalid"), 4)
            fail("Should refuse invalid digest")
        } catch (_: IOException) {
        }
    }

    @Test fun rejectsUnexpectedPackageName() {
        try {
            parseLatestRelease(json(5).replace("dev.animeflow", "evil.app"), 4)
            fail("Should refuse wrong package")
        } catch (_: IOException) {
        }
    }
}
