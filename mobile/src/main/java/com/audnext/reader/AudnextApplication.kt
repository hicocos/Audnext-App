package com.audnext.reader

import android.app.Application
import com.audnext.reader.data.Accounts
import com.audnext.reader.data.DevicePresence
import com.audnext.reader.data.ReaderDao
import com.audnext.reader.data.attempt
import com.audnext.reader.download.Downloads
import com.audnext.reader.playback.SessionApi
import com.audnext.reader.sync.SyncEngine
import com.audnext.reader.widget.WidgetController
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

@HiltAndroidApp
class AudnextApplication : Application() {
    @Inject lateinit var accounts: Accounts
    @Inject lateinit var presence: DevicePresence
    @Inject lateinit var sync: SyncEngine
    @Inject lateinit var downloads: Downloads
    @Inject lateinit var dao: ReaderDao
    @Inject lateinit var sessions: SessionApi
    @Inject lateinit var widget: WidgetController

    override fun onCreate() {
        super.onCreate()
        widget.observe()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            // Keep the long-lived observer inside collectLatest so account
            // changes cancel both the timer and any in-flight PUT.
            accounts.current.collectLatest { connection -> connection?.let { presence.observe(it) } }
        }
        scope.launch {
            accounts.current.collectLatest { connection ->
                if (connection != null) {
                    try {
                        if (connection.localHttp == null) downloads.resumeWaiting(connection)
                        connection.network.collectLatest { network ->
                            if (connection.localHttp != null) {
                                if (network == null) {
                                    connection.downloadAccess.clear()
                                    downloads.suspendAccount(connection.id)
                                } else {
                                    launch { attempt { connection.refreshAccount() } }
                                    launch { attempt { connection.refreshSite() } }
                                    downloads.resumeWaiting(connection)
                                }
                            }
                            if (network != null) {
                                launch { attempt { sessions.recover(connection) } }
                                if (sync.hasWork(connection.id)) sync.sendSoon(connection)
                            }
                        }
                    } finally {
                        downloads.suspendAccount(connection.id)
                    }
                }
            }
        }
    }
}
