package io.github.ginchanyo.yorozuya

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

// Artwork for the notification / lock screen. Media3 shows embedded art by itself (artworkData from the tags);
// this loader adds the rest: artworkUri is the audio file, loadThumbnail gives embedded art or cover.jpg.
// Not Coil: the service can start without the Activity, where the Coil singleton is registered.
// "by DataSourceBitmapLoader" - interface delegation: every BitmapLoader method we don't override goes to the
// standard loader (decodeBitmap for embedded bytes, supportsMimeType). Built-in decorator, no hand-written wrappers.
// Known limit: every uri goes to loadThumbnail; http artwork (MusicBrainz) will need the default loader kept in a field
@OptIn(UnstableApi::class)
class TrackBitmapLoader(
    private val context: Context,
) : BitmapLoader by DataSourceBitmapLoader(context) {

    // One background thread. listeningDecorator makes submit() return a ListenableFuture (Guava's Task),
    // the type Media3 subscribes to. Shut down in release()
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    // No cover -> loadThumbnail throws IOException -> failed future -> Media3 shows no picture
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            context.contentResolver.loadThumbnail(
                uri,
                android.util.Size(512, 512),
                null,
            )
        }

    // The thread doesn't stop by itself; called from the service's onDestroy
    fun release() {
        executor.shutdown()
    }
}
