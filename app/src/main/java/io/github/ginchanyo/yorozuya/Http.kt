package io.github.ginchanyo.yorozuya

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

// Shared networking for LRCLIB and MusicBrainz. Top-level declarations without "private" are visible
// in the whole module (private at top level = this file only).

// LRCLIB and MusicBrainz ask clients to identify themselves: app name, version and a contact (the repo)
val USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"

// Created once on first access; OkHttpClient holds a connection pool, so one instance is shared app-wide.
val httpClient by lazy { OkHttpClient() }

// Every outgoing request carries the app's User-Agent
fun appRequest(url: HttpUrl): Request {
    return Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .build()
}
