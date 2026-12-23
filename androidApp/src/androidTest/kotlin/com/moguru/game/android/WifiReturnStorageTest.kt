package com.moguru.game.android

import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import com.moguru.game.wifi.WifiReturnInfo
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class WifiReturnStorageTest {
    @Test
    fun whatADeviceReturnsWithSurvivesARestartAndAnInterruptedWrite() {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "wifi-return-test-" + UUID.randomUUID())
        try {
            // As in the app, the folder does not exist before the first save.
            val file = File(directory, "wifi/return.txt")
            val repository = AtomicWifiReturnRepository(file)
            assertNull(repository.load())
            val info = WifiReturnInfo("%032x".format(1), "%032x".format(2))
            repository.save(info)
            assertEquals(info, AtomicWifiReturnRepository(file).load())
            // Deliberately close without finishWrite, as the OS would after process death.
            AtomicFile(file).startWrite().use { it.write("1\n".toByteArray()) }
            assertEquals(info, AtomicWifiReturnRepository(file).load())
            val next = info.copy(secret = "%032x".format(3))
            repository.save(next)
            assertEquals(next, AtomicWifiReturnRepository(file).load())

            repository.save(null)
            assertFalse(file.exists())
            assertNull(AtomicWifiReturnRepository(file).load())
            // Removing what is not there is no failure.
            repository.save(null)
            // Anything else in the file is nothing to return with.
            file.writeText("1\nsomething else\n")
            assertNull(repository.load())
        } finally {
            directory.deleteRecursively()
        }
    }
}
