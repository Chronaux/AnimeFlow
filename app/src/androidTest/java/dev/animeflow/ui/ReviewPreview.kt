package dev.animeflow.ui

import android.graphics.Bitmap
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry

/** Small previews of synthetic Compose test scenes on the CI emulator for inline PR review. */
internal fun reviewPreview(name: String, bitmap: Bitmap) {
    if (android.os.Build.HARDWARE !in listOf("ranchu", "goldfish") && !android.os.Build.MODEL.contains("sdk", true)) return
    if (name !in setOf("app-library", "app-search", "player-portrait", "catalog-feed", "quick-controls", "player-loading")) return
    val scaled = Bitmap.createScaledBitmap(bitmap, 300, 300 * bitmap.height / bitmap.width, true)
    val data = java.io.ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 77, data)
    if (scaled !== bitmap) scaled.recycle()
    val jpeg = android.util.Base64.encodeToString(data.toByteArray(), android.util.Base64.NO_WRAP)
    val info = Bundle()
    jpeg.chunked(3500).forEachIndexed { index, part -> info.putString("preview.$name.$index", part) }
    InstrumentationRegistry.getInstrumentation().sendStatus(2, info)
}
