package io.github.ginchanyo.yorozuya

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

// Files of user-picked covers. object = singleton (C# static class).
// Lives in filesDir: private to the app, no permission needed, removed together with the app
object ArtworkStorage {

    fun dir(context: Context): File = File(context.filesDir, "artwork")

    // Copies the picked image into dir under a random name and returns the name (stored in custom_artwork).
    // New name per pick: album tracks can share one file, and Coil's cache never serves the previous image.
    // Bytes copied as they are: a PNG gets ".jpg" too, Coil looks at the content, not the extension.
    // Known limit: a huge camera photo is copied whole, not downscaled
    suspend fun save(context: Context, source: Uri): String = withContext(Dispatchers.IO) {
        dir(context).mkdirs()
        val fileName = "${UUID.randomUUID()}.jpg"
        val outFile = File(dir(context), fileName)
        try {
            // use - C# "using": the stream is closed even on an exception
            context.contentResolver.openInputStream(source)?.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: throw IOException("Cannot open input stream for uri: $source")
        } catch (e: IOException) {
            // Don't leave a half-written file behind that no row points to
            outFile.delete()
            throw e
        }
        fileName
    }

    // Call after a row was removed or replaced: deletes the file once no track uses it anymore
    suspend fun deleteIfUnused(context: Context, dao: CustomArtworkDao, fileName: String) {
        withContext(Dispatchers.IO) {
            if (dao.countByFile(fileName) == 0) {
                File(dir(context), fileName).delete()
            }
        }
    }
}
