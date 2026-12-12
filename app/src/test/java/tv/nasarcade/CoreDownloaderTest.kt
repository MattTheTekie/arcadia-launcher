package tv.nasarcade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreDownloaderTest {
    @Test fun selectsArm64AbiFor64BitArmDevice() {
        assertEquals("arm64-v8a", CoreDownloader.selectAbi(
            listOf("arm64-v8a", "armeabi-v7a"), true
        ))
    }

    @Test fun selects32BitArmAbiFor32BitProcess() {
        assertEquals("armeabi-v7a", CoreDownloader.selectAbi(
            listOf("arm64-v8a", "armeabi-v7a"), false
        ))
    }

    @Test fun selectsX8664AndRejectsUnsupportedAbis() {
        assertEquals("x86_64", CoreDownloader.selectAbi(listOf("x86_64"), true))
        assertEquals("x86", CoreDownloader.selectAbi(listOf("x86", "armeabi"), false))
        assertNull(CoreDownloader.selectAbi(listOf("armeabi"), false))
    }
}
