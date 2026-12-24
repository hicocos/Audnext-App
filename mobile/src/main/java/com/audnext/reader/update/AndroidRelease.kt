package com.audnext.reader.update

import com.audnext.reader.core.json
import kotlinx.serialization.Serializable

internal const val REPOSITORY = "hicocos/Audnext-App"
internal const val PROJECT = "https://github.com/$REPOSITORY"
internal const val CHECK_INTERVAL = 6L * 60 * 60 * 1000
internal const val REMINDER_INTERVAL = 24L * 60 * 60 * 1000
internal const val MAX_APK_BYTES = 180L * 1024 * 1024
internal val SHA256 = Regex("[0-9a-f]{64}")
private val versionPattern =
    Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")

internal data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version): Int =
        compareValuesBy(this, other, Version::major, Version::minor, Version::patch)

    companion object {
        fun parse(value: String): Version? {
            val (major, minor, patch) =
                versionPattern.matchEntire(value)?.destructured ?: return null
            return Version(major.toInt(), minor.toInt(), patch.toInt())
        }
    }
}

@Serializable
internal data class AndroidRelease(
    val version: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val date: String,
) {
    val filename
        get() = "Audnext-$version.apk"

    val page
        get() = "$PROJECT/releases/tag/$version"

    val download
        get() = "$PROJECT/releases/download/$version/$filename"

    fun valid() =
        Version.parse(version) != null && size in 1..MAX_APK_BYTES && SHA256.matches(sha256)

    fun newerThan(installed: String): Boolean {
        val current = Version.parse(installed.substringBefore('-')) ?: return false
        val candidate = Version.parse(version) ?: return false
        return candidate > current
    }
}

@Serializable
private data class ReleaseRow(
    val tagName: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    val publishedAt: String? = null,
    val assets: List<Asset> = emptyList(),
)

@Serializable
private data class Asset(
    val name: String,
    val browserDownloadUrl: String,
    val size: Long,
    val digest: String? = null,
    val state: String = "uploaded",
)

internal class UpdateError(val reason: String) : Exception(reason)

internal data class ReleasePage(val count: Int, val versions: List<AndroidRelease>)

// Accept only stable Android releases with the expected package and GitHub digest.
internal fun androidReleases(body: String): ReleasePage {
    val rows = json.decodeFromString<List<ReleaseRow>>(body)
    val releases =
        rows
            .mapNotNull { row ->
                if (row.draft || row.prerelease) return@mapNotNull null
                val version = row.tagName
                if (Version.parse(version) == null) return@mapNotNull null
                val asset =
                    row.assets.singleOrNull {
                        it.name == "Audnext-$version.apk" && it.state == "uploaded"
                    } ?: throw UpdateError("安装包暂不可用")
                val digest =
                    asset.digest?.takeIf { it.startsWith("sha256:") }?.substringAfter(':').orEmpty()
                val summary =
                    releaseChanges(row.body.orEmpty()).take(14).joinToString("\n").take(1200)
                val item =
                    AndroidRelease(
                        version,
                        asset.size,
                        digest,
                        summary,
                        row.publishedAt.orEmpty().take(10),
                    )
                if (!item.valid() || item.download != asset.browserDownloadUrl)
                    throw UpdateError("更新信息异常")
                item
            }
            .distinctBy { it.version }
            .sortedByDescending { Version.parse(it.version) }
    return ReleasePage(rows.size, releases)
}

@Serializable
internal data class UpdateRecord(
    val checkedAt: Long,
    val releases: List<AndroidRelease>,
    val etag: String? = null,
) {
    fun fresh(now: Long) = checkedAt > 0 && now - checkedAt in 0 until CHECK_INTERVAL

    fun current() = releases.firstOrNull()?.takeIf { it.valid() }

    // Only revalidate when the next automatic check is due. Manual checks bypass the catalog.
    fun validator(now: Long) = etag?.takeIf {
        checkedAt in 1..now &&
            current() != null &&
            it.length in 1..256 &&
            it.all { c -> c in ' '..'~' }
    }
}

@Serializable
internal data class UpdateSchedule(
    val attemptedAt: Long = 0,
    val snoozed: Map<String, Long> = emptyMap(),
) {
    // A failed request still counts. A successful manual check also refreshes the catalog.
    fun due(record: UpdateRecord?, now: Long) =
        record?.fresh(now) != true &&
            !(attemptedAt > 0 && now - attemptedAt in 0 until CHECK_INTERVAL)

    fun canRemind(version: String, now: Long) =
        snoozed[version]?.let { now - it !in 0 until REMINDER_INTERVAL } ?: true

    fun snooze(version: String, now: Long) =
        copy(
            snoozed =
                snoozed.filterValues { now - it in 0 until REMINDER_INTERVAL } + (version to now)
        )
}
