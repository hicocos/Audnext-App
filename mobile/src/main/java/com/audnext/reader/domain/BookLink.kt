package com.audnext.reader.domain

import java.util.UUID
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Same fragment format as the web reader. No authorization material or playback URL is shared. */
data class BookLink(val origin: String, val item: String, val atMs: Long? = null, val version: String? = null) {
    fun address(): String {
        val path = "$origin/app/#/reader/book/${UUID.fromString(item)}"
        return if (atMs != null && version != null) "$path?at_ms=$atMs&version=${UUID.fromString(version)}" else path
    }

    fun position(layout: Timeline?): Long? = atMs?.takeIf {
        layout != null && layout.mediaVersionId == version && it in 0..layout.durationMs
    }

    companion object {
        private const val ID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
        private val path = Regex("/reader/book/($ID)(?:\\?at_ms=([0-9]{1,16})&version=($ID))?")

        fun parse(input: String): BookLink? {
            if (input.length > 3000) return null
            val raw = input.trim().lines().map { it.trim() }.singleOrNull { it.startsWith("https://") } ?: return null
            val url = raw.toHttpUrlOrNull() ?: return null
            if (
                url.username.isNotEmpty() ||
                    url.password.isNotEmpty() ||
                    url.query != null ||
                    url.encodedPath !in listOf("/", "/app/", "/app") ||
                    '\\' in raw
            )
                return null
            val match = path.matchEntire(url.encodedFragment ?: return null) ?: return null
            val origin = url.newBuilder().fragment(null).encodedPath("/").build().toString().removeSuffix("/")
            return BookLink(
                origin,
                match.groupValues[1].lowercase(),
                match.groupValues[2].toLongOrNull(),
                match.groupValues[3].takeIf(String::isNotEmpty)?.lowercase(),
            )
        }
    }
}
