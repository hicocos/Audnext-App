package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.ExportStatus
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class PreviewRulesTest {
    @Test
    fun onlyReadyAndUnexpiredAccountExportsCanBeSaved() {
        val deadline = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli()
        val status =
            json.decodeFromString<ExportStatus>(
                """{"state":"ready","export_id":"volume-1","expires_at":"2026-12-20T01:00:00Z","page_number":1,"has_more":true,"error":null}"""
            )
        assertTrue(status.hasMore)
        assertEquals("volume-1", status.requireReady(deadline - 1))
        assertThrows(IllegalStateException::class.java) { status.requireReady(deadline) }
        assertThrows(IllegalStateException::class.java) { status.copy(state = "queued").requireReady(deadline - 1) }
        assertThrows(IllegalStateException::class.java) { status.copy(pageNumber = null).requireReady(deadline - 1) }
        assertThrows(IllegalStateException::class.java) { ExportStatus("none").requireReady(0) }
    }
}
