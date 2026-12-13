package io.github.ginchanyo.yorozuya

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.FetchResult
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Request data for a track's cover. Own type instead of a bare Uri, so only our fetcher handles it
// and Coil's built-in ones keep handling ordinary image uris. cover.jpg comes for free (MediaProvider falls back
// to it inside loadThumbnail); user-picked / downloaded covers are Files, chosen in Track.artworkModel()
data class TrackArtwork(val uri: Uri)

// Loads the picture embedded in an audio file. Coil runs fetch() on a background thread itself,
// so no withContext(Dispatchers.IO). No cover -> loadThumbnail throws IOException, Coil turns it into an error result
class TrackArtworkFetcher(
    private val data: TrackArtwork,
    private val options: Options,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        // Requested size comes from the layout; Undefined when Coil doesn't know it -> 512px fallback
        val w = options.size.width.pxOrElse { 512 }
        val h = options.size.height.pxOrElse { 512 }
        // android.util.Size written in full: Coil has its own coil3.size.Size
        val bitmap = options.context.contentResolver.loadThumbnail(
            data.uri,
            android.util.Size(w, h),
            null,
        )
        return ImageFetchResult(
            image = bitmap.asImage(),
            // Decoded downscaled: Coil won't serve a small cached copy where a bigger one is requested
            isSampled = true,
            dataSource = DataSource.DISK,
        )
    }

    // Coil picks a factory by the type of the request data: TrackArtwork -> this fetcher
    class Factory : Fetcher.Factory<TrackArtwork> {
        override fun create(
            data: TrackArtwork,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = TrackArtworkFetcher(data, options)
    }
}

// Memory cache key for TrackArtwork; without a keyer Coil doesn't cache our type in memory at all
class TrackArtworkKeyer : Keyer<TrackArtwork> {
    override fun key(data: TrackArtwork, options: Options): String = data.uri.toString()
}

// Does the audio file have a cover of its own (embedded or cover.jpg)? Fetch all looks online only when not.
// runCatching - try/catch folded into a Result value; only success matters, not the picture.
// 64px: the smallest useful decode, the bitmap is thrown away
suspend fun hasFileArtwork(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.loadThumbnail(uri, android.util.Size(64, 64), null)
    }.isSuccess
}
