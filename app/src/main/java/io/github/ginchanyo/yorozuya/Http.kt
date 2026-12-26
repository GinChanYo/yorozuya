package io.github.ginchanyo.yorozuya

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

// Shared networking for LRCLIB and MusicBrainz. Top-level declarations without "private" are visible
// in the whole module (private at top level = this file only).

// LRCLIB and MusicBrainz ask clients to identify themselves: app name, version and a contact (the repo)
private val USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"

// Created once on first access; OkHttpClient holds a connection pool, so one instance is shared app-wide.
// Cover Art Archive serves one thumbnail over three hosts (coverartarchive.org redirects to archive.org,
// which redirects to a file node) and takes 5-10 s to answer, so a grid of covers waits on latency, not on
// bandwidth. OkHttp allows only 5 concurrent requests per host by default and every first hop goes to the
// same host, so merely 5 covers were ever in flight: 15 fills a screen in one wave. The larger idle pool
// keeps the TLS connections to those hosts reusable instead of evicting them after 5.
// MusicBrainz is unaffected - its 1 req/s rule is enforced by the mutex in MusicBrainz.kt
val httpClient by lazy {
    OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 15 })
        .connectionPool(ConnectionPool(maxIdleConnections = 16, keepAliveDuration = 5, TimeUnit.MINUTES))
        .build()
}

// Every outgoing request carries the app's User-Agent
fun appRequest(url: HttpUrl): Request {
    return Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .build()
}
