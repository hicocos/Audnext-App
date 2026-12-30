package com.audnext.reader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.edit
import com.audnext.reader.data.DevicePresence
import com.audnext.reader.feature.Audnext
import com.audnext.reader.feature.ReaderModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var presence: DevicePresence
    private val reader by viewModels<ReaderModel>()
    private val notifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) reader.intent(intent)
        setContent { Audnext(reader) }
        if (savedInstanceState == null) requestPlaybackNotifications()
    }

    override fun onStart() {
        super.onStart()
        presence.visible.value = true
        reader.appUpdates.onForeground()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            presence.visible.value = false
            reader.appUpdates.onBackground()
        }
        super.onStop()
    }

    private fun requestPlaybackNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return
        // Once per installation, including upgrades from versions that only asked on download.
        val preferences = getPreferences(MODE_PRIVATE)
        if (preferences.getBoolean("notifications_requested", false)) return
        preferences.edit { putBoolean("notifications_requested", true) }
        notifications.launch(permission)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reader.intent(intent)
    }
}
