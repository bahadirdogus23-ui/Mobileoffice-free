package org.mobileofficefree.app

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCoreTest {
    // SHA-256 of the three bytes "abc".
    private val abcSha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private val manifest = """
        {
          "schema": 1,
          "versionCode": 245,
          "versionName": "0.1.0-dev.245",
          "builtAt": "2026-12-02T09:15:00Z",
          "commit": "abc1234",
          "notes": {"tr": "• Güncelleme denetimi\n• İ/ı düzeltmeleri", "en": "• Update check"},
          "apks": [
            {"file": "MobileOffice-Free.apk", "buildType": "debug", "abi": "arm64-v8a", "size": 41000000, "sha256": "${"a".repeat(64)}"},
            {"file": "MobileOffice-Free-eski-32bit.apk", "buildType": "debug", "abi": "armeabi-v7a", "size": 39000000, "sha256": "${"b".repeat(64)}"},
            {"file": "MobileOffice-Free-hepsi-bir-arada.apk", "buildType": "debug", "abi": "universal", "size": 99000000, "sha256": "${"c".repeat(64)}"},
            {"file": "MobileOffice-Free-yayin-denemesi.apk", "buildType": "release", "abi": "arm64-v8a", "size": 30000000, "sha256": "${"D".repeat(64)}"}
          ]
        }
    """.trimIndent()

    @Test
    fun readsTheManifest() {
        val m = UpdateCore.parse(manifest)
        assertEquals(245, m.versionCode)
        assertEquals("0.1.0-dev.245", m.versionName)
        assertEquals("2026-12-02T09:15:00Z", m.builtAt)
        assertEquals(4, m.apks.size)
        assertEquals("• Güncelleme denetimi\n• İ/ı düzeltmeleri", UpdateCore.notes(m, "tr"))
        assertEquals("• Update check", UpdateCore.notes(m, "en"))
        assertEquals("• Update check", UpdateCore.notes(m, "de"))
        // Hashes are kept in lower case.
        assertEquals("d".repeat(64), m.apks.last().sha256)
    }

    @Test
    fun badEntriesAreLeftOutAndBadManifestsRefused() {
        val m = UpdateCore.parse(
            """{"versionCode": 3, "versionName": "x", "apks": [
                {"file": "../evil.apk", "buildType": "debug", "abi": "arm64-v8a", "size": 1, "sha256": "${"a".repeat(64)}"},
                {"file": "ok.apk", "buildType": "debug", "abi": "arm64-v8a", "size": 1, "sha256": "short"},
                {"file": "ok.apk", "buildType": "beta", "abi": "arm64-v8a", "size": 1, "sha256": "${"a".repeat(64)}"},
                {"file": "ok.apk", "buildType": "debug", "abi": "arm64-v8a", "size": 0, "sha256": "${"a".repeat(64)}"},
                {"file": "ok.apk", "buildType": "debug", "abi": "arm64-v8a", "size": 10, "sha256": "${"a".repeat(64)}"}
            ]}""",
        )
        assertEquals(listOf("ok.apk"), m.apks.map { it.file })
        assertEquals(10L, m.apks.single().size)
        for (bad in listOf("", "[]", "{}", """{"versionCode": 0, "versionName": "x"}""", """{"versionCode": 2}""", """{"versionCode": 2, "versionName": "x"} trailing""", "{\"versionCode\": 2,")) {
            assertTrue(bad, runCatching { UpdateCore.parse(bad) }.isFailure)
        }
    }

    @Test
    fun jsonEscapesAndNumbers() {
        val v = MiniJson.parse("""{"a": "İstanbul \"x\"\n", "b": [1, -2.5, true, null], "c": {}}""") as Map<*, *>
        assertEquals("İstanbul \"x\"\n", v["a"])
        assertEquals(listOf(1L, -2.5, true, null), v["b"])
        assertEquals(emptyMap<String, Any>(), v["c"])
        // Too deep is refused instead of overflowing the stack.
        assertTrue(runCatching { MiniJson.parse("[".repeat(100) + "]".repeat(100)) }.isFailure)
    }

    @Test
    fun comparesVersionCodes() {
        val m = UpdateCore.parse(manifest)
        assertTrue(UpdateCore.isNewer(m, 244))
        assertFalse(UpdateCore.isNewer(m, 245))
        assertFalse(UpdateCore.isNewer(m, 300))
        assertEquals("dev.245", UpdateCore.shortName(m.versionName))
        assertEquals("1.0.0", UpdateCore.shortName("1.0.0"))
    }

    @Test
    fun choosesTheApkOfTheRunningBuild() {
        val m = UpdateCore.parse(manifest)
        assertEquals("MobileOffice-Free.apk", UpdateCore.select(m, "debug", "arm64-v8a")?.file)
        assertEquals("MobileOffice-Free-eski-32bit.apk", UpdateCore.select(m, "debug", "armeabi-v7a")?.file)
        // No x86_64 debug APK in this manifest: the universal one.
        assertEquals("MobileOffice-Free-hepsi-bir-arada.apk", UpdateCore.select(m, "debug", "x86_64")?.file)
        assertEquals("MobileOffice-Free-yayin-denemesi.apk", UpdateCore.select(m, "release", "arm64-v8a")?.file)
        assertEquals("MobileOffice-Free-yayin-denemesi.apk", UpdateCore.select(m, "RELEASE", "arm64-v8a")?.file)
        // A release build is never offered a debug APK.
        assertNull(UpdateCore.select(m, "release", "armeabi-v7a"))
    }

    @Test
    fun verifiesSizeAndHash() {
        assertEquals(abcSha, UpdateCore.sha256(ByteArrayInputStream("abc".toByteArray())))
        val file = File.createTempFile("update", ".apk")
        try {
            file.writeText("abc")
            assertTrue(UpdateCore.verify(file, UpdateApk("a.apk", "debug", "arm64-v8a", 3, abcSha)))
            assertTrue(UpdateCore.verify(file, UpdateApk("a.apk", "debug", "arm64-v8a", 3, abcSha.uppercase())))
            assertFalse(UpdateCore.verify(file, UpdateApk("a.apk", "debug", "arm64-v8a", 4, abcSha)))
            assertFalse(UpdateCore.verify(file, UpdateApk("a.apk", "debug", "arm64-v8a", 3, "0".repeat(64))))
            file.writeText("abd")
            assertFalse(UpdateCore.verify(file, UpdateApk("a.apk", "debug", "arm64-v8a", 3, abcSha)))
        } finally {
            file.delete()
        }
        assertFalse(UpdateCore.verify(File("does-not-exist.apk"), UpdateApk("a.apk", "debug", "arm64-v8a", 3, abcSha)))
    }

    @Test
    fun automaticCheckAtMostDailyAndNotRightAfterInstall() {
        val hour = 60L * 60 * 1000
        val start = 1_000_000_000_000L
        assertFalse(UpdateCore.autoCheckDue(start, 0, 0))
        assertFalse(UpdateCore.autoCheckDue(start + 10 * 60 * 1000, 0, start))
        assertTrue(UpdateCore.autoCheckDue(start + hour, 0, start))
        assertFalse(UpdateCore.autoCheckDue(start + 5 * hour, start + 2 * hour, start))
        assertTrue(UpdateCore.autoCheckDue(start + 26 * hour, start + 2 * hour, start))
        // The clock was set back: a last check "in the future" does not block checks for good.
        assertTrue(UpdateCore.autoCheckDue(start + 3 * hour, start + 100 * hour, start))
    }

    @Test
    fun onlyGithubHosts() {
        assertTrue(UpdateCore.isAllowedHost("github.com"))
        assertTrue(UpdateCore.isAllowedHost("GitHub.com."))
        assertTrue(UpdateCore.isAllowedHost("objects.githubusercontent.com"))
        assertTrue(UpdateCore.isAllowedHost("release-assets.githubusercontent.com"))
        assertFalse(UpdateCore.isAllowedHost("evilgithub.com"))
        assertFalse(UpdateCore.isAllowedHost("github.com.evil.net"))
        assertFalse(UpdateCore.isAllowedHost("githubusercontent.com.evil.net"))
        assertFalse(UpdateCore.isAllowedHost(null))
    }

    @Test
    fun recognisesSignatureMismatch() {
        assertTrue(UpdateCore.isSignatureMismatch(true, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package org.x signatures do not match"))
        assertTrue(UpdateCore.isSignatureMismatch(false, "Existing package signatures do not match newer version"))
        assertTrue(UpdateCore.isSignatureMismatch(true, null))
        assertFalse(UpdateCore.isSignatureMismatch(false, "INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        assertFalse(UpdateCore.isSignatureMismatch(true, "INSTALL_FAILED_VERSION_DOWNGRADE"))
    }

    @Test
    fun downloadNames() {
        val apk = UpdateApk("a.apk", "debug", "arm64-v8a", 3, abcSha)
        val name = UpdateCore.downloadName(245, apk)
        assertEquals("update-245-ba7816bf8f01.apk", name)
        assertEquals(245, UpdateCore.downloadCode(name))
        assertEquals(245, UpdateCore.downloadCode("$name.part"))
        assertNull(UpdateCore.downloadCode("notes.txt"))
    }
}
