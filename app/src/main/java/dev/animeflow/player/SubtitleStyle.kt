package dev.animeflow.player

import android.graphics.Color
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/** Consistent, readable soft subtitles on both light and dark video. */
internal fun SubtitleView.applyAnimeSubtitleStyle() {
    // Embedded colors and backgrounds would otherwise override our caption style.
    setApplyEmbeddedStyles(false)
    setStyle(
        CaptionStyleCompat(
            Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            Color.BLACK,
            null
        )
    )
}
