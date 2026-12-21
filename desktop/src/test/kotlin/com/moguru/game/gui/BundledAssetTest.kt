package com.moguru.game.gui

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BundledAssetTest {
    @Test
    fun `assets come from the app bundle, not from a same-named file in the working directory`() =
        // A relative asset path resolves against the working directory, where anyone may have left files.
        withPlantedFile("planted.png", { ImageIO.write(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), "png", it.toFile()) }) {
            assertNull(GuiAssets().load(it))
            assertNull(openBundledAsset(it))
            assertNotNull(GuiAssets().load("assets/images/tiles/tile_straight.png"))
            openBundledAsset(EAT_RECOVERY_SOUND_PATH).use { stream -> assertNotNull(stream) }
        }

    // The audio tests decide by what the loader asks the bundle for, so they do not need a sound device.
    @Test
    fun `eat sound asks the app bundle even when the working directory has a same-named file`() =
        withPlantedFile("planted.wav", { Files.write(it, ByteArray(0)) }) { relativePath ->
            val bundle = RecordingBundle()
            val errors = ByteArrayOutputStream()
            val standardError = System.err
            System.setErr(PrintStream(errors, true))
            try {
                assertNull(JavaxShortAudioClipLoader(bundle).load(relativePath))
            } finally {
                System.setErr(standardError)
            }

            assertEquals(listOf(relativePath), bundle.asked)
            // Reading the empty planted file as a fallback would fail and report it here.
            assertEquals("", errors.toString())
        }

    @Test
    fun `background music asks the app bundle even when the working directory has a same-named file`() =
        withPlantedFile("planted.mp3", { Files.write(it, ByteArray(0)) }) { relativePath ->
            val bundle = RecordingBundle()
            JLayerBackgroundMusicPlayer(relativePath, bundle).use { player ->
                player.playLooping()
                assertTrue(bundle.firstAsk.await(5, TimeUnit.SECONDS), "the bundle was never asked")
                // Playing the planted file instead would loop and ask again.
                Thread.sleep(200)
            }
            assertEquals(listOf(relativePath), bundle.asked)
        }

    private class RecordingBundle : ClassLoader(null) {
        val asked = CopyOnWriteArrayList<String>()
        val firstAsk = CountDownLatch(1)

        override fun getResourceAsStream(name: String): InputStream? {
            asked += name
            firstAsk.countDown()
            return null
        }
    }

    private fun withPlantedFile(name: String, write: (Path) -> Unit, check: (relativePath: String) -> Unit) {
        val folder = Files.createTempDirectory(Files.createDirectories(Path.of("build")), "planted")
        val planted = folder.resolve(name)
        try {
            write(planted)
            check(planted.toString().replace('\\', '/'))
        } finally {
            // A loader that wrongly kept the planted file open must not hide the failed check above.
            runCatching { Files.deleteIfExists(planted); Files.deleteIfExists(folder) }
        }
    }
}
