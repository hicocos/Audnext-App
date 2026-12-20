package com.audnext.reader.feature

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.Listening
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Reread the signed-in account's report after a receipt or a foreground transition. While the
 * page stays open, also pick up playback from other devices without polling in the background. */
@Composable
internal fun <T> listeningReport(
    day: LocalDate,
    days: Int,
    transform: (Listening, String) -> T,
): Load<T> {
    val r = reader
    val zone = TimeZone.getDefault().id
    val sync by r.vm.sync.status.collectAsStateWithLifecycle()
    val receipt = sync.lastSuccess?.takeIf { sync.owner == r.id }
    val data =
        fetch(
            r.connection, day, zone, days,
            refresh = listOf(r.listeningSignal, receipt, r.online),
            slot = "listening-report",
        ) {
            transform(r.api.listening(days, zone), zone)
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(data, lifecycle, r.online) {
        if (!r.online) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                delay(60_000)
                if (!data.busy && (data.failure == null || data.failure?.transportUnavailable() == true)) data.reload()
            }
        }
    }
    return data
}

@Composable
internal fun footprint(day: LocalDate): Load<ListeningWindow>? {
    if (!reader.online) return null
    return listeningReport(day, 30) { report, zone -> report.dailyWindow(day, zone) }
}

internal val Load<ListeningWindow>?.useLocalDays: Boolean
    get() = this == null || (value == null && failure?.transportUnavailable() == true)
