package com.moguru.game.gui

import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BundledAssetTest {
    @Test
    fun `assets come from the app bundle, not from a same-named file in the working directory`() {
        // A relative asset path resolves against the working directory, where anyone may have left files.
        val folder = Files.createTempDirectory(Path.of("build"), "planted")
        val planted = folder.resolve("planted.png")
        ImageIO.write(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), "png", planted.toFile())
        try {
            val relativePath = planted.toString().replace('\\', '/')

            assertNull(GuiAssets().load(relativePath))
            assertNull(openBundledAsset(relativePath))
            assertNotNull(GuiAssets().load("assets/images/tiles/tile_straight.png"))
            // Background music and the eat sound open their files through the same function.
            openBundledAsset(EAT_RECOVERY_SOUND_PATH).use { assertNotNull(it) }
        } finally {
            Files.deleteIfExists(planted)
            Files.deleteIfExists(folder)
        }
    }
}
