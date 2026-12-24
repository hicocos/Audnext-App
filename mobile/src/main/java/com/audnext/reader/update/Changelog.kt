package com.audnext.reader.update

internal data class ChangelogEntry(val version: String, val date: String, val changes: List<String>)

// Release pages also include installation instructions, build numbers and checksums.
internal fun releaseChanges(notes: String): List<String> {
    val lines = notes.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    val bullets = lines.filter { it.startsWith("- ") || it.startsWith("* ") }
    return bullets
        .ifEmpty { lines }
        .filterNot {
            it.startsWith("#") ||
                it.startsWith("SHA-256") ||
                it.startsWith("APK SHA-256") ||
                it.startsWith("Full Changelog") ||
                (it.contains("Audnext-") && it.contains(".apk"))
        }
        .map { it.removePrefix("- ").removePrefix("* ").replace("**", "").replace("`", "").trim() }
        .filter(String::isNotEmpty)
}

// Prefer the bundled text for published versions. Keep future releases from the update feed.
internal fun changelog(markdown: String, catalog: List<AndroidRelease>): List<ChangelogEntry> {
    val bundled =
        markdown.split("\n## ").drop(1).mapNotNull { section ->
            val heading = section.substringBefore('\n')
            val version = heading.substringBefore('·').trim()
            if (Version.parse(version) == null) return@mapNotNull null
            val date = heading.substringAfter('·', "").trim()
            val changes = releaseChanges(section.substringAfter('\n', ""))
            if (changes.isEmpty()) null else ChangelogEntry(version, date, changes)
        }
    val online = catalog.map { ChangelogEntry(it.version, it.date, releaseChanges(it.notes)) }
    return (bundled + online)
        .distinctBy { it.version }
        .sortedByDescending { Version.parse(it.version) }
}
