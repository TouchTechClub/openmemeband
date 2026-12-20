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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.ScreenShape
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
internal fun rememberPicture(picture: Picture?): ImageBitmap? {
    val ready by produceState(picture?.let(PictureCache::get), picture) {
        value = picture?.let { PictureCache.get(it) ?: withContext(Dispatchers.IO) { PictureCache.load(it) } }
    }
    return ready
}

/**
 * How a face preview is framed: the band's screen width over height ([aspect]), and its corners as
 * a percentage of the width ([cornerPercent]). Face previews are masked to the screen, so a frame
 * with tighter corners shows their transparent corners as dark slivers, and one with rounder corners
 * cuts into them.
 */
@Immutable
internal data class FaceFrame(val aspect: Float, val cornerPercent: Int) {
    val shape: Shape get() = RoundedCornerShape(percent = cornerPercent)
}

/**
 * The frame for the band's screen, found by its model code [model] or else its Bluetooth [name];
 * the Band 10's when not known.
 */
internal fun faceFrame(model: String?, name: String?): FaceFrame {
    val profile = DeviceRegistry.identify(model, name)
    val aspect = profile?.screenAspect ?: return DEFAULT_FRAME
    return FaceFrame(aspect, if (profile.screenShape == ScreenShape.RECTANGLE) RECTANGLE_CORNER_PERCENT else 50)
}

/**
 * Rectangular screens have rounded corners of about a seventh to a quarter of their width; one
 * value in between suits all of them.
 */
private const val RECTANGLE_CORNER_PERCENT = 20

/** The tested band's screen (212 × 520, a full pill), for bands whose screen isn't known yet. */
private val DEFAULT_FRAME = FaceFrame(checkNotNull(DeviceRegistry.SMART_BAND_10.screen).aspect, 50)

/**
 * A face as a little band: its preview on the band's black glass inside a bezel, or, with no
 * preview, a tile in [swatch] with a watch mark. The current face gets a primary bezel.
 */
@Composable
internal fun FaceThumb(
    picture: Picture?,
    current: Boolean,
    swatch: Color,
    modifier: Modifier = Modifier,
    screenWidth: Dp = 30.dp,
    contentDescription: String? = null,
    /** The band's screen; thumbnails keep its shape. */
    frame: FaceFrame = DEFAULT_FRAME,
) {
    val c = Omb.colors
    val image = rememberPicture(picture)
    val bezel = if (current) 3.dp else 2.dp
    val outer = frame.shape
    val inner = frame.shape
    Box(
        modifier
            .size(screenWidth + bezel * 2, screenWidth / frame.aspect + bezel * 2)
            .clip(outer)
            .background(if (image != null) Color.Black else swatch)
            .border(bezel, if (current) c.primary else c.text, outer)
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
            NoPreviewMark(current, screenWidth * 0.44f)
        }
    }
}

/** The watch mark on a face tile that has no preview, in the tile's on-colour. */
@Composable
internal fun NoPreviewMark(current: Boolean, size: Dp) {
    val c = Omb.colors
    Icon(painterResource(R.drawable.ic_watch), null, Modifier.size(size), tint = (if (current) c.onPrimary else c.text).copy(alpha = 0.45f))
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
