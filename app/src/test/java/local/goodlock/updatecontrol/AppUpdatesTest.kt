package local.goodlock.updatecontrol

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdatesTest {
    private val apk = AppUpdateAsset(
        "GalaxySettingsHelper-1.10.apk", 3, "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    )

    @Test
    fun newerVersionCarriesTheReleaseNotesAndMatchingApk() {
        val notes = "변경 이력\n• 앱 업데이트 확인 추가"
        assertEquals(
            AppUpdateRelease("1.10", notes, apk),
            AppUpdates.selectRelease("1.9", "v1.10", notes, listOf(apk.copy(name = "source.zip"), apk))
        )
    }

    @Test
    fun sameAndOlderVersionsAreNotOffered() {
        assertNull(AppUpdates.selectRelease("1.10.0", "v1.10", "", emptyList()))
        assertNull(AppUpdates.selectRelease("1.10", "v1.9.9", "", emptyList()))
    }

    @Test
    fun newerReleaseMustHaveTheNamedApkAndItsDigest() {
        assertThrows(IOException::class.java) {
            AppUpdates.selectRelease("1.9", "v1.10", "", listOf(apk.copy(name = "different.apk")))
        }
        assertThrows(IOException::class.java) {
            AppUpdates.selectRelease("1.9", "v1.10", "", listOf(apk.copy(digest = "")))
        }
    }

    @Test
    fun downloadAcceptsExactContentsAndRejectsAlteredOrIncompleteBytes() {
        val original = "abc".toByteArray()
        val output = ByteArrayOutputStream()
        AppUpdates.copyVerified(original.inputStream(), output, apk)
        assertArrayEquals(original, output.toByteArray())
        for (bad in listOf("abd", "ab", "abcd")) {
            assertThrows(IOException::class.java) {
                AppUpdates.copyVerified(bad.byteInputStream(), ByteArrayOutputStream(), apk)
            }
        }
    }
}
