package com.moguru.game.gui

import java.awt.image.BufferedImage
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

    @Test
    fun `eat sound asks the app bundle even when the working directory has a same-named file`() =
        withPlantedFile("planted.wav", { Files.write(it, ByteArray(0)) }) { relativePath ->
            // Decided by what the loader asks for, so the result does not depend on a sound device.
            val asked = mutableListOf<String>()
            val bundle = object : ClassLoader(null) {
                override fun getResourceAsStream(name: String): InputStream? = null.also { asked += name }
            }

            assertNull(JavaxShortAudioClipLoader(bundle).load(relativePath))
            assertEquals(listOf(relativePath), asked)
        }

    private fun withPlantedFile(name: String, write: (Path) -> Unit, check: (relativePath: String) -> Unit) {
        val folder = Files.createTempDirectory(Path.of("build"), "planted")
        val planted = folder.resolve(name)
        try {
            write(planted)
            check(planted.toString().replace('\\', '/'))
        } finally {
            Files.deleteIfExists(planted)
            Files.deleteIfExists(folder)
        }
    }
}
