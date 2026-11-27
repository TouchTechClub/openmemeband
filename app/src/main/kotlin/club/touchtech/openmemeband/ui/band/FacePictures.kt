package club.touchtech.openmemeband.ui.band

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decoded pictures, so scrolling back up doesn't decode them again. */
private object PictureCache {
    private val cache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun key(p: Picture) = p.file.path + "@" + p.version
    fun get(p: Picture): ImageBitmap? = cache.get(key(p))

    fun load(p: Picture): ImageBitmap? = get(p) ?: runCatching { BitmapFactory.decodeFile(p.file.path)?.asImageBitmap() }.getOrNull()
        ?.also { cache.put(key(p), it) }
}

/** [picture] decoded off the main thread; null until it's ready or when it can't be read. */
@Composable
private fun rememberPicture(picture: Picture?): ImageBitmap? {
    val ready by produceState(picture?.let(PictureCache::get), picture) {
        value = picture?.let { PictureCache.get(it) ?: withContext(Dispatchers.IO) { PictureCache.load(it) } }
    }
    return ready
}

/** The band's screen is 212 × 520; thumbnails keep that shape. */
private const val BAND_ASPECT = 212f / 520f

/**
 * A face as a little band: its preview on the band's black glass inside a bezel, or, with no
 * preview, a tile in [swatch] with the face's initial. The current face gets a primary bezel.
 */
@Composable
internal fun FaceThumb(
    name: String,
    picture: Picture?,
    current: Boolean,
    swatch: Color,
    onSwatch: Color,
    modifier: Modifier = Modifier,
    screenWidth: Dp = 30.dp,
    contentDescription: String? = null,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = Omb.colors
    val image = rememberPicture(picture)
    val bezel = if (current) 3.dp else 2.dp
    val outer = RoundedCornerShape(screenWidth * 0.45f)
    val inner = RoundedCornerShape(screenWidth * 0.45f - bezel)
    Box(
        modifier
            .size(screenWidth + bezel * 2, screenWidth / BAND_ASPECT + bezel * 2)
            .clip(outer)
            .background(if (image != null) Color.Black else swatch)
            .border(bezel, if (current) c.primary else c.text, outer)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else Modifier)
            .padding(bezel),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                image,
                contentDescription,
                Modifier.fillMaxSize().clip(inner),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
            )
        } else {
            val initial = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
            if (initial != null) {
                Text(initial.toString(), style = Omb.text.cardTitle.copy(fontSize = (screenWidth.value * 0.6f).sp), color = onSwatch)
            } else {
                Icon(painterResource(R.drawable.ic_watch), null, Modifier.size(screenWidth * 0.6f), tint = onSwatch)
            }
        }
    }
}

/** A band app's own icon (round on the band), or [fallback] when we have none. */
@Composable
internal fun AppIcon(picture: Picture?, size: Dp = 40.dp, fallback: @Composable () -> Unit) {
    val image = rememberPicture(picture)
    if (image == null) {
        fallback()
    } else {
        Image(image, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
    }
}
