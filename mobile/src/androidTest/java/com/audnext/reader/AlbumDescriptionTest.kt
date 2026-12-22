package com.audnext.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.audnext.reader.feature.albumDescription
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlbumDescriptionTest {
    @Test
    fun paragraphBreaksSurviveHtmlConversion() {
        val source = "<p>春 &amp; 夏。`n`n<b>秋与冬。</b><br>尾声。</p>"
        assertEquals("春 & 夏。\n\n秋与冬。\n尾声。", albumDescription(source))
    }
}
