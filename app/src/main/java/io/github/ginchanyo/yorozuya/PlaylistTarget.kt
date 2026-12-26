package io.github.ginchanyo.yorozuya

sealed interface PlaylistTarget {
    data object Favorites : PlaylistTarget
    data class Custom(val id: Long) : PlaylistTarget
}

// Header of an opened list. A playlist deleted in the meantime has no name left -> ""
fun PlaylistTarget.title(playlists: List<PlaylistEntity>): String = when (this) {
    PlaylistTarget.Favorites -> "Favorites"
    is PlaylistTarget.Custom -> playlists.firstOrNull { it.id == id }?.name ?: ""
}

// The queue source a list plays as. Extension property: read like a field (target.queueSource),
// computed by the getter on every read - nothing is stored
val PlaylistTarget.queueSource: QueueSource
    get() = when (this) {
        PlaylistTarget.Favorites -> QueueSource.Favorites
        is PlaylistTarget.Custom -> QueueSource.Playlist(id)
    }
