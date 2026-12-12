package dev.animeflow.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubtitleStyleTest {
    @Test fun textIsWhiteOutlinedAndEmbeddedBackgroundIsRemoved() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = SubtitleView(instrumentation.targetContext)
            view.applyAnimeSubtitleStyle()
            view.setFractionalTextSize(.12f)
            val text = SpannableString("AnimeFlow")
            text.setSpan(BackgroundColorSpan(Color.RED), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(Color.BLUE), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            view.setCues(listOf(Cue.Builder().setText(text).setWindowColor(Color.GREEN).build()))
            val width = 640
            val height = 360
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                assertTrue("White subtitle glyphs", pixels.any { it == Color.WHITE })
                assertTrue("Black outline", pixels.any { it == Color.BLACK })
                assertFalse("Embedded text background", pixels.any { it == Color.RED })
                assertFalse("Embedded window background", pixels.any { it == Color.GREEN })
                assertFalse("Embedded foreground", pixels.any { it == Color.BLUE })
                assertTrue("Transparent video area", pixels.count { Color.alpha(it) == 0 } > pixels.size * .9)
            } finally {
                bitmap.recycle()
            }
        }
    }
}
