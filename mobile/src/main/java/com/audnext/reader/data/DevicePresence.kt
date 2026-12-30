package com.audnext.reader.data

import com.audnext.reader.playback.PlayState
import com.audnext.reader.playback.PlaybackHub
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PresenceState(val wire: String, val interval: Long?) {
    Foreground("foreground", 60_000L),
    Playing("playing", 30_000L),
    BackgroundPlaying("background_playing", 30_000L),
    Idle("idle", null),
}

internal fun presenceState(owner: String, visible: Boolean, player: PlayState): PresenceState {
    val listening = player.owner == owner && player.playing
    return when {
        listening && visible -> PresenceState.Playing
        listening -> PresenceState.BackgroundPlaying
        visible -> PresenceState.Foreground
        else -> PresenceState.Idle
    }
}

// Activity visibility and Media3 output have different lifetimes. Observe both
// in the application process, never schedule a worker to replay stale signals.
@Singleton
class DevicePresence @Inject constructor(private val hub: PlaybackHub) {
    val visible = MutableStateFlow(false)

    internal suspend fun observe(connection: Connection) {
        val states = combine(visible, hub.state, connection.network, connection.rules) {
            shown, player, network, rules ->
            if (network == null || !rules.presenceState) null
            else presenceState(connection.id, shown, player)
        }
        publishPresence(states) { state -> connection.reader.presence(state.wire) }
    }
}

internal suspend fun publishPresence(
    states: Flow<PresenceState?>,
    send: suspend (PresenceState) -> Unit,
) {
    var started = false
    states.distinctUntilChanged().collectLatest { state ->
        if (state == null || (!started && state == PresenceState.Idle)) return@collectLatest
        started = true
        while (true) {
            withTimeoutOrNull(6_000L) { attempt { send(state) } }
            delay(state.interval ?: break)
        }
    }
}
