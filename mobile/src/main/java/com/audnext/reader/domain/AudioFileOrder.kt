package com.audnext.reader.domain

import java.util.Locale

/** Sound files commonly use zero-padded numbers in different widths, e.g. 2.mp3 and 011.mp3. */
object AudioFileOrder : Comparator<String> {
    override fun compare(first: String, second: String): Int {
        val a = first.lowercase(Locale.ROOT)
        val b = second.lowercase(Locale.ROOT)
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                var ai = i
                var bj = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                while (ai < i && a[ai] == '0') ai++
                while (bj < j && b[bj] == '0') bj++
                val lengthComparison = (i - ai).compareTo(j - bj)
                if (lengthComparison != 0) return lengthComparison
                for (k in 0 until i - ai) if (a[ai + k] != b[bj + k]) return a[ai + k].compareTo(b[bj + k])
            } else {
                if (a[i] != b[j]) return a[i].compareTo(b[j])
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j).takeIf { it != 0 } ?: first.compareTo(second)
    }
}
