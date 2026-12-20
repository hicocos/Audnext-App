package com.audnext.reader

import com.audnext.reader.domain.CaptionParser
import com.audnext.reader.domain.Cue
import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class TimedTextTest {
    @Test
    fun srtIsPlainTextAndClippedToTheSelectedTrack() {
        val file =
            """
            1
            00:00:01,300 --> 00:00:02,800
            <i>远山</i>
            近水

            2
            00:00:02,300 --> 00:00:04,200
            天色渐明
            """
                .trimIndent()
        val result = CaptionParser.parse(file.toByteArray(), "a.srt", 4000L, 60000L)
        assertEquals(listOf(Cue(61300L, 62300L, "远山\n近水"), Cue(62300L, 64000L, "天色渐明")), result.cues)
        assertEquals(-1, result.lineAt(61299L))
        assertEquals(0, result.lineAt(61300L))
        assertEquals(1, result.lineAt(62300L))
    }

    @Test
    fun vttAcceptsSettingsAndIgnoresComments() {
        val file =
            "WEBVTT\n\nNOTE no display\n00:00.000 --> 00:02.000\nsecret\n\n00:10.125 --> 00:14.000 align:start\n<v Voice>晨 &amp; 暮</v>"
        val parsed = CaptionParser.parse(file.toByteArray(Charsets.UTF_16), "a.vtt", 20000)
        assertEquals(listOf(Cue(10125, 14000, "晨 & 暮")), parsed.cues)
    }

    @Test
    fun lrcSupportsLegacyChineseEncodingRepeatedTimeTagsAndOffset() {
        val file = "[offset:100]\n[00:01.20][01:02.1]河流\n[00:01.200]the river"
        val parsed = CaptionParser.parse(file.toByteArray(Charset.forName("GB18030")), "a.lrc", 90000L)
        assertEquals(listOf(Cue(1100L, 62000L, "河流\nthe river"), Cue(62000L, 90000L, "河流")), parsed.cues)
        val shifted = parsed.copy(shift = 600)
        assertEquals(0, shifted.lineAt(62599L))
        assertEquals(1, shifted.lineAt(62600L))
        assertEquals(90000L, shifted.stopAt(1, 90000L))
    }

    @Test
    fun unrecognizedTextAndOutOfRangeCuesDoNotReplaceSubtitles() {
        assertThrows(IllegalArgumentException::class.java) { CaptionParser.parse("a".toByteArray(), "x", 12000) }
        assertThrows(IllegalArgumentException::class.java) {
            CaptionParser.parse("[01:00.00]晚了".toByteArray(), "x", 12000)
        }
    }

    @Test
    fun alignmentCannotMoveThePlayheadOutsideTheSelectedTrack() {
        val lines = "[00:00.00]开头\n[00:02.500]中间\n[00:04.60]结尾"
        val file = CaptionParser.parse(lines.toByteArray(), "track.lrc", 5000L, 10000L)
        assertEquals(10000L, file.copy(shift = -3000).startAt(0, 20000L))
        assertEquals(15000L, file.copy(shift = 900).stopAt(2, 20000L))
        assertTrue(file.allowsShift(-4999))
        assertFalse(file.allowsShift(-5000))
        assertFalse(file.allowsShift(5000))
    }
}
