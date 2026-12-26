package io.github.ginchanyo.yorozuya

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

// Artwork for the notification / lock screen. Not Coil: the service can start without the Activity,
// where the Coil singleton is registered.
// "by default" - interface delegation: every BitmapLoader method we don't override goes to DataSourceBitmapLoader
// (decodeBitmap for embedded bytes, supportsMimeType). Keeping it in a field lets us delegate file:// URIs to it.
// Priority in loadBitmapFromMetadata: 1) custom cover (file:// artworkUri), 2) embedded bytes (artworkData),
// 3) audio file / folder cover via loadThumbnail (other artworkUri), or null if none exist.
@OptIn(UnstableApi::class)
class TrackBitmapLoader(
    private val context: Context,
    // Builder instead of the deprecated DataSourceBitmapLoader(context) constructor; with no setters
    // called it builds the same loader the constructor did
    private val default: BitmapLoader = DataSourceBitmapLoader.Builder(context).build(),
) : BitmapLoader by default {

    // One background thread. listeningDecorator makes submit() return a ListenableFuture (Guava's Task),
    // the type Media3 subscribes to. Shut down in release()
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    // No cover -> loadThumbnail throws IOException -> failed future -> Media3 shows no picture
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme == "file") {
            return default.loadBitmap(uri)
        }
        return executor.submit<Bitmap> {
            context.contentResolver.loadThumbnail(
                uri,
                android.util.Size(512, 512),
                null,
            )
        }
    }

    // Overridden for the order: Media3's default tries artworkData (embedded) before artworkUri,
    // so a custom cover would lose to embedded art. Steps 2-3 repeat the default, step 1 is ours
    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val uri = metadata.artworkUri
        // A hidden cover (Track.toMediaItem): no picture at all. null tells Media3 there is nothing to load
        if (uri == Uri.EMPTY) return null
        if (uri?.scheme == "file") {
            return loadBitmap(uri)
        }
        // return inside let leaves the whole function (let is inline), not just the lambda
        metadata.artworkData?.let { return decodeBitmap(it) }
        return uri?.let { loadBitmap(it) }
    }

    // The thread doesn't stop by itself; called from the service's onDestroy
    fun release() {
        executor.shutdown()
    }
}
