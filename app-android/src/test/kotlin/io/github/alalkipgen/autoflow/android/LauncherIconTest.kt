package io.github.alalkipgen.autoflow.android

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The adaptive launcher icon made from the owner's logo (docs/brand/): three PNG layers at every density. */
class LauncherIconTest {
    private val res = File("src/main/res")
    private val densities = mapOf("mdpi" to 108, "hdpi" to 162, "xhdpi" to 216, "xxhdpi" to 324, "xxxhdpi" to 432)
    private val layers = listOf("ic_launcher_background", "ic_launcher_foreground", "ic_launcher_monochrome")

    private fun layer(density: String, name: String): BufferedImage = ImageIO.read(File(res, "mipmap-$density/$name.png"))
    private fun alpha(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y) ushr 24

    @Test fun theIconUsesTheThreeLayersAndEachIs108dpAtEveryDensity() {
        val xml = File(res, "mipmap-anydpi/ic_launcher.xml").readText()
        layers.forEach { assertTrue("@mipmap/$it" in xml, it) }
        for ((density, px) in densities) for (name in layers) {
            val img = layer(density, name)
            assertEquals(px to px, img.width to img.height, "$density/$name")
        }
    }

    /** No launcher mask (circle, squircle, rounded square) may cut the mark: all of it stays in the 66 dp circle. */
    @Test fun theMarkAndTheOneColourMarkStayInsideTheSafeCircle() {
        for ((density, px) in densities) for (name in listOf("ic_launcher_foreground", "ic_launcher_monochrome")) {
            val img = layer(density, name)
            var farthest = 0.0
            for (y in 0 until px) for (x in 0 until px) {
                if (alpha(img, x, y) > 0) farthest = maxOf(farthest, hypot(x + 0.5 - px / 2.0, y + 0.5 - px / 2.0))
            }
            val dp = farthest / px * 108
            assertTrue(dp <= 33.0, "$density/$name reaches $dp dp from the centre")
            assertTrue(dp > 20.0, "$density/$name is drawn ($dp dp)")
        }
    }

    @Test fun theBackgroundIsOpaqueAndTheThemedIconIsOneColourWithThePlayCutOut() {
        for ((density, px) in densities) {
            val bg = layer(density, "ic_launcher_background")
            for (y in 0 until px) for (x in 0 until px) assertEquals(255, alpha(bg, x, y), "$density background at $x,$y")
            val mono = layer(density, "ic_launcher_monochrome")
            val colours = buildSet { for (y in 0 until px) for (x in 0 until px) if (alpha(mono, x, y) > 0) add(mono.getRGB(x, y) and 0xFFFFFF) }
            assertEquals(setOf(0xFFFFFF), colours, "$density monochrome")
            // In the logo's 1024 grid (the layer shows it from -256 to 1280): the play's middle is cut out, the
            // violet shape above it is solid.
            fun at(gx: Int, gy: Int) = alpha(mono, ((gx + 256) * px) / 1536, ((gy + 256) * px) / 1536)
            assertEquals(0, at(530, 510), "$density play cut out")
            assertEquals(255, at(400, 300), "$density violet shape")
        }
    }
}
