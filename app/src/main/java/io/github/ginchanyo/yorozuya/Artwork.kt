package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Full cover for the Now screen as a plain bitmap: drawn twice (square + blurred background) and fed to Palette,
// so AsyncImage doesn't fit here. null while loading or when there is no cover
@Composable
fun rememberArtwork(track: Track, sizePx: Int = 512): ImageBitmap? {
    val context = LocalContext.current
    // Key is the model, not the whole track: a tag edit doesn't reload the cover, a new custom cover does
    val model = track.artworkModel()
    // produceState - bridge between async work and Compose. Coroutine launches inside and everything that is
    // assigned to value, becomes state that screen observes. null at first, then image. Key model like in
    // LaunchedEffect: track or its cover changed, loading restarted
    return produceState<ImageBitmap?>(initialValue = null, model) {
        // No model = the cover is hidden: nothing to load. Reset explicitly - on a key change the state
        // keeps the previous track's cover otherwise
        if (model == null) {
            value = null
            return@produceState
        }
        val request = ImageRequest.Builder(context)
            .data(model)
            // Explicit size: execute() runs outside layout, Coil has no constraints to take it from
            .size(sizePx)
            // Software bitmap: Palette reads pixels, a hardware bitmap (GPU memory) can't be read
            .allowHardware(false)
            .build()
        // Same app-wide loader as AsyncImage (shared cache); runs in the background itself, no withContext
        val result = context.imageLoader.execute(request)
        // ErrorResult (no cover) -> null
        value = (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
    }.value
}

// Small rounded cover used in list rows, the mini player, and dialogs; "♪" while loading, when unavailable,
// or when model is null (hidden cover). size - how big it is on screen (dp). Decoded size isn't passed:
// Coil takes it from the layout constraints
@Composable
fun ArtworkThumb(
    model: Any?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        // clip before background - otherwise the background would be drawn with square corners
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        // Box children are drawn in order, like layers: "♪" below, the cover on top. AsyncImage draws nothing
        // while loading or on error (no cover), so "♪" shows through; a loaded opaque cover hides it
        Text("♪")
        // model - accepts File, Uri, TrackArtwork, etc., and Coil resolves the matching Fetcher by type.
        // contentDescription = null - decorative image, screen readers skip it (title is read instead).
        // ContentScale.Crop - fill the box, trim what doesn't fit, keep proportions
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

// Overload by Track (picked by argument type, as in C#): list rows and the mini player call this one.
// The dialog calls the model version to preview a picked, not yet saved image
@Composable
fun ArtworkThumb(
    track: Track,
    size: Dp,
    modifier: Modifier = Modifier,
) = ArtworkThumb(track.artworkModel(), size, modifier)

// Background color picked from the artwork: vibrant swatch if the image has one, dominant otherwise.
// null while computing or when there is no artwork. Key artwork - new cover, new color
@Composable
fun rememberArtworkColor(artwork: ImageBitmap?): Color? {
    return produceState<Color?>(initialValue = null, artwork) {
        if (artwork == null) {
            // The state keeps the previous track's color on key change - reset it explicitly
            value = null
            return@produceState
        }
        // Palette walks the pixels - CPU work, so Default (thread pool sized by cores), not IO
        value = withContext(Dispatchers.Default) {
            val palette = Palette.from(artwork.asAndroidBitmap()).generate()
            val swatch = palette.vibrantSwatch ?: palette.dominantSwatch
            swatch?.let { Color(it.rgb) }
        }
    }.value
}
