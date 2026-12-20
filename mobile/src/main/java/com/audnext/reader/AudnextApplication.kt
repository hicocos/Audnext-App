package com.audnext.reader

import android.app.Application
import com.audnext.reader.data.Accounts
import com.audnext.reader.data.Connectivity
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
    @Inject lateinit var connectivity: Connectivity
    @Inject lateinit var sync: SyncEngine
    @Inject lateinit var downloads: Downloads
    @Inject lateinit var dao: ReaderDao
    @Inject lateinit var sessions: SessionApi
    @Inject lateinit var widget: WidgetController

    override fun onCreate() {
        super.onCreate()
        widget.observe()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            accounts.current.collectLatest { connection ->
                if (connection != null) {
                    try {
                        downloads.resumeWaiting(connection)
                        connectivity.network.collectLatest { network ->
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
