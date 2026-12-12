package dev.animeflow.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.compose.ui.graphics.luminance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VisualIdentityTest {
    @Test fun smallTextHasSufficientContrast() {
        for (background in listOf(PageBg, SurfaceOne, SurfaceTwo, Selection)) {
            for (foreground in listOf(Ink, Muted, Accent, Iris, Rating, Warning)) {
                val contrast = (foreground.luminance() + .05f) / (background.luminance() + .05f)
                assertTrue("$foreground on $background = $contrast", contrast >= 4.5f)
            }
        }
    }

    @Test fun launcherIconRendersWithAllBrandColoursAndThemedLayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val bitmap = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888)
        try {
            icon.setBounds(0, 0, bitmap.width, bitmap.height)
            icon.draw(Canvas(bitmap))
            val dir = File(context.getExternalFilesDir(null), "player-ui").apply { mkdirs() }
            File(dir, "launcher.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for (id in listOf(R.color.af_mint, R.color.af_aqua, R.color.af_indigo, R.color.launcher_bg)) {
                val color = context.getColor(id)
                assertTrue("Missing launcher colour $id", pixels.count { it == color } > 100)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                val layer = requireNotNull(icon.monochrome)
                val mask = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
                try {
                    layer.setBounds(0, 0, mask.width, mask.height)
                    layer.draw(Canvas(mask))
                    // The play triangle is cut through the opaque ribbon.
                    assertEquals(0, mask.getPixel(248, 208) ushr 24)
                    assertEquals(255, mask.getPixel(216, 224) ushr 24)
                    File(dir, "launcher-monochrome.png").outputStream().use {
                        mask.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    mask.recycle()
                }
            }
        } finally {
            bitmap.recycle()
        }
    }
}
