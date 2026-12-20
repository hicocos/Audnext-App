package com.audnext.reader.domain

import kotlinx.serialization.Serializable

@Serializable
data class ListeningEvent(
    val eventId: String,
    val sessionId: String,
    val deviceId: String,
    val intervalStart: Position,
    val position: Position,
    val listenedMs: Long,
    val clientAt: String? = null,
    val committedAt: String,
) {
    val occurred: String
        get() = clientAt ?: committedAt

    val observedAt: Long? by lazy { runCatching { occurred.epochMillis() }.getOrNull() }
}

data class ListeningPeriod(
    val latest: ListeningEvent,
    val start: Position,
    val heardMs: Long,
    val intervals: List<ListeningEvent>,
)

/**
 * Server events are short checkpoints, not separate listening sessions. Preserve jumps, device changes, media revisions
 * and long breaks as explicit boundaries.
 */
fun List<ListeningEvent>.listeningPeriods(): List<ListeningPeriod> {
    if (isEmpty()) return emptyList()
    val periods = mutableListOf<ListeningPeriod>()
    val segment = mutableListOf<ListeningEvent>()
    var heard = 0L
    fun emit() {
        periods.add(ListeningPeriod(segment.first(), segment.last().intervalStart, heard, segment.toList()))
        segment.clear()
        heard = 0L
    }
    // Events in a single committed batch can have an arbitrary UUID order. Keep the server
    // order between batches and restore the actual timeline within the same commit.
    val ordered = distinctBy {
        it.eventId
    }
        .groupBy { it.committedAt }
        .values
        .flatMap { batch ->
            if (batch.size == 1) batch
            else
                batch.sortedWith(
                    compareByDescending<ListeningEvent> { it.observedAt }.thenByDescending { it.position.bookMs }
                )
        }
    for (event in ordered) {
        val previous = segment.lastOrNull()
        if (previous != null) {
            val before = previous.observedAt
            val at = event.observedAt
            val distance = if (before == null || at == null) -1L else before - at
            if (
                event.sessionId != previous.sessionId ||
                    event.deviceId != previous.deviceId ||
                    event.position.mediaVersionId != previous.intervalStart.mediaVersionId ||
                    event.position.bookMs != previous.intervalStart.bookMs ||
                    distance !in 0..(previous.listenedMs + 90_000L)
            )
                emit()
        }
        heard += event.listenedMs
        segment += event
    }
    emit()
    return periods
}
