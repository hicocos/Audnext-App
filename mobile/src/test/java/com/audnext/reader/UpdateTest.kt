package com.audnext.reader

import com.audnext.reader.core.hex
import com.audnext.reader.core.json
import com.audnext.reader.update.*
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
    private val payload = "Android test package".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(payload).hex()

    private fun entry(version: String, prerelease: Boolean = false, draft: Boolean = false) =
        """{"tag_name":"$version","prerelease":$prerelease,"draft":$draft,"body":"- 改进播放","published_at":"2026-12-20T00:00:00Z",
        "assets":[{"name":"Audnext-$version.apk","state":"uploaded","size":${payload.size},"digest":"sha256:$hash",
        "browser_download_url":"$PROJECT/releases/download/$version/Audnext-$version.apk"}]}"""

    @Test
    fun numericTagsOnlyAndNewestFirst() {
        val data =
            listOf(
                entry("0.0.2"),
                entry("0.0.10"),
                entry("0.1.0", true),
                entry("1.0.0", draft = true),
                entry("v2.0.0"),
                entry("0.2.1-pre"),
            )
        val result = androidReleases(data.joinToString(",", "[", "]"))
        assertEquals(6, result.count)
        assertEquals(listOf("0.0.10", "0.0.2"), result.versions.map { it.version })
        assertTrue(result.versions.first().newerThan("0.0.9"))
        assertFalse(result.versions.first().newerThan("0.0.10"))
        assertFalse(result.versions.first().newerThan("0.1.0"))
        assertEquals("改进播放", result.versions.first().notes)
    }

    @Test
    fun rejectsIncompleteOrUnexpectedAsset() {
        val valid = entry("0.0.1")
        for (invalid in
            listOf(
                valid.replace(hash, "bad"),
                valid.replace("sha256:", ""),
                valid.replace("uploaded", "new"),
                valid.replace(PROJECT, "https://example.net"),
            )) {
            assertThrows(UpdateError::class.java) { androidReleases("[$invalid]") }
        }
    }

    @Test
    fun installedBuildCannotPromptAgain() {
        val release = androidReleases("[${entry("0.0.1")}]").versions.single()
        assertEquals(
            "https://github.com/hicocos/Audnext-App/releases/download/0.0.1/Audnext-0.0.1.apk",
            release.download,
        )
        assertTrue(release.newerThan("0.0.0"))
        assertFalse(release.newerThan("0.0.1"))
        assertFalse(release.newerThan("0.0.1-preview"))
    }

    @Test
    fun storedResultExpiresAndClockRollbackIsStale() {
        val record = UpdateRecord(100, androidReleases("[${entry("0.0.1")}]").versions)
        assertEquals(record, json.decodeFromString<UpdateRecord>(json.encodeToString(record)))
        assertTrue(record.fresh(110))
        assertFalse(record.fresh(100 + CHECK_INTERVAL))
        assertFalse(record.fresh(80))
        assertFalse(record.copy(checkedAt = 0).fresh(100))
    }

    @Test
    fun startupRevalidatesFreshReleasesAndForcesAFullCheckForOldOrMissingValidators() {
        val versions = androidReleases("[${entry("0.0.2")}]").versions
        val record = UpdateRecord(100, versions, "W/\"release-list\"")
        assertEquals(record.etag, record.validator(101))
        assertEquals(record, json.decodeFromString<UpdateRecord>(json.encodeToString(record)))
        assertNull(record.validator(100 + CHECK_INTERVAL))
        assertNull(record.validator(99))
        assertNull(record.copy(releases = emptyList()).validator(110))
        assertNull(record.copy(etag = "\n").validator(110))
        val legacy =
            json.decodeFromString<UpdateRecord>(
                """{"checked_at":100,"releases":${json.encodeToString(versions)}}"""
            )
        assertEquals(versions, legacy.releases)
        assertNull(legacy.validator(101))
    }

    @Test
    fun updateClientIsRestrictedToHttpsReleaseHosts() {
        assertTrue(
            acceptsUpdateUrl("https://release-assets.githubusercontent.com/download".toHttpUrl())
        )
        assertTrue(
            acceptsUpdateUrl(
                "https://api.github.com/repos/hicocos/Audnext-App/releases".toHttpUrl()
            )
        )
        for (url in
            listOf(
                "https://github.com.example.org/test",
                "http://github.com",
                "https://example.com",
                "https://github.com:8888",
                "https://name@github.com",
            )) {
            assertFalse(acceptsUpdateUrl(url.toHttpUrl()))
        }
    }

    @Test
    fun acceptsOnlyThePublishedFileSizeAndDigest() {
        val release = androidReleases("[${entry("0.0.1")}]").versions.single()
        val target = File.createTempFile("audnext-update-", ".part")
        try {
            val progress = mutableListOf<Long>()
            savePackage(payload.inputStream(), target, release) { progress.add(it) }
            assertArrayEquals(payload, target.readBytes())
            assertEquals(payload.size.toLong(), progress.last())
            for (bad in
                listOf(payload.copyOf(2), payload + byteArrayOf(1), ByteArray(payload.size))) {
                assertThrows(UpdateError::class.java) {
                    savePackage(bad.inputStream(), target, release) {}
                }
            }
        } finally {
            target.delete()
        }
    }
}
