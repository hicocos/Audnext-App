package com.audnext.reader.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.audnext.reader.AudnextApplication
import com.audnext.reader.MainActivity
import com.audnext.reader.R
import com.audnext.reader.artwork.MediaCover
import com.audnext.reader.data.*
import com.audnext.reader.domain.clock
import com.audnext.reader.playback.*
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.guava.await

class ReaderWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as AudnextApplication
        app.widget.observe()
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) {
        (context.applicationContext as AudnextApplication).widget.observe()
    }

    override fun onDisabled(context: Context) {
        (context.applicationContext as AudnextApplication).widget.stop()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == null || action !in setOf(TOGGLE, BACK, FORWARD, MARK)) {
            super.onReceive(context, intent)
            return
        }
        val app = context.applicationContext as AudnextApplication
        val token = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeoutOrNull(8500) { attempt { app.widget.action(action, intent.getStringExtra("owner")) } }
            } finally {
                token.finish()
            }
        }
    }

    companion object {
        const val MARK = "com.audnext.reader.widget.MARK"
        const val TOGGLE = "com.audnext.reader.widget.TOGGLE"
        const val BACK = "com.audnext.reader.widget.BACK"
        const val FORWARD = "com.audnext.reader.widget.FORWARD"
    }
}

private data class Display(
    val title: String = "Audnext",
    val subtitle: String = "连接 Audnext 站点后收听",
    val active: Boolean = false,
    val requested: Boolean = false,
    val canResume: Boolean = false,
    val progress: Int = 0,
    val showMark: Boolean = false,
    val bytes: ByteArray? = null,
)

@Singleton
class WidgetController
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: Accounts,
    private val dao: ReaderDao,
    private val hub: PlaybackHub,
    private val settings: Settings,
) {
    private val manager = AppWidgetManager.getInstance(context)
    private val name = ComponentName(context, ReaderWidget::class.java)
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun stop() {
        job?.cancel()
    }

    fun observe() {
        stop()
        if (manager.getAppWidgetIds(name).isEmpty()) return
        job = scope.launch {
            accounts.current.collectLatest { c ->
                if (c == null) {
                    render(Display())
                    return@collectLatest
                }
                val recent =
                    dao.recent(c.id).map { rows ->
                        rows.firstOrNull()?.let { row ->
                            val book = row.book()
                            val ms = row.position().bookMs
                            Display(
                                book.title,
                                "继续收听  ·  ${clock(ms)}",
                                canResume = true,
                                progress = (com.audnext.reader.domain.fraction(ms, book.durationMs) * 100).toInt(),
                            )
                        } ?: Display(subtitle = "打开书库，选择一本书")
                    }
                var prior: Display? = null
                var cover: android.graphics.Bitmap? = null
                val privacy = settings.forUser(c.id).map { it.privateWidget }.distinctUntilChanged()
                combine(hub.state, recent, privacy) { state, saved, hidden ->
                        val book = state.book
                        val display =
                            if (book != null && state.owner == c.id) {
                                Display(
                                    book.title,
                                    state.error
                                        ?: state.preparing
                                        ?: state.chapterTitle.takeUnless { it == book.title || it.isBlank() }
                                        ?: book.authorLine.ifBlank { if (state.playRequested) "正在收听" else "继续收听" },
                                    true,
                                    state.playRequested,
                                    true,
                                    (com.audnext.reader.domain.fraction(state.positionMs, state.timeline?.durationMs) *
                                            100)
                                        .toInt(),
                                    showMark = !state.finished && state.error == null && state.preparing == null,
                                    bytes = state.coverBytes,
                                )
                            } else saved
                        if (hidden)
                            display.copy(
                                title = "Audnext",
                                subtitle = if (display.requested) "正在收听" else "打开播放器",
                                bytes = null,
                                progress = 0,
                            ) to true
                        else display to false
                    }
                    .distinctUntilChanged()
                    .collectLatest { (display, hidden) ->
                        if (hidden || !display.canResume) cover = null
                        else if (cover == null || prior?.title != display.title || prior?.bytes !== display.bytes) {
                            cover =
                                attempt {
                                    withContext(Dispatchers.Default) {
                                        MediaCover.widget(display.title, display.bytes)
                                    }
                                }
                                    .getOrNull()
                        }
                        prior = display
                        if (accounts.current.value === c) render(display, c.id, cover)
                    }
            }
        }
    }

    private fun render(display: Display, owner: String? = null, cover: android.graphics.Bitmap? = null) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open =
            PendingIntent.getActivity(
                context,
                37,
                Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_PLAYER),
                flags,
            )
        fun click(action: String) =
            PendingIntent.getBroadcast(
                context,
                37,
                Intent(context, ReaderWidget::class.java)
                    .setAction(action)
                    .setData("audnext-widget://controls/${owner.orEmpty()}".toUri())
                    .putExtra("owner", owner),
                flags,
            )
        val views =
            RemoteViews(context.packageName, R.layout.reader_widget).apply {
                if (cover == null) setImageViewResource(R.id.widget_logo, R.drawable.brand)
                else setImageViewBitmap(R.id.widget_logo, cover)
                setTextViewText(R.id.widget_title, display.title)
                setTextViewText(R.id.widget_subtitle, display.subtitle)
                setImageViewResource(
                    R.id.widget_toggle,
                    if (display.requested) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled,
                )
                setContentDescription(
                    R.id.widget_toggle,
                    context.getString(if (display.requested) R.string.widget_pause else R.string.widget_play),
                )
                setOnClickPendingIntent(R.id.widget, open)
                setOnClickPendingIntent(R.id.widget_toggle, if (display.canResume) click(ReaderWidget.TOGGLE) else open)
                setOnClickPendingIntent(R.id.widget_forward, click(ReaderWidget.FORWARD))
                setOnClickPendingIntent(R.id.widget_mark, click(ReaderWidget.MARK))
                setOnClickPendingIntent(R.id.widget_back, click(ReaderWidget.BACK))
                setProgressBar(R.id.widget_progress, 100, display.progress, false)
                setViewVisibility(R.id.widget_progress, if (display.progress > 0) View.VISIBLE else View.GONE)
            }
        for (id in manager.getAppWidgetIds(name)) {
            val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val showJump = display.active && width >= 305
            views.setViewVisibility(R.id.widget_mark, if (display.showMark && width >= 366) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_back, if (showJump) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_forward, if (showJump) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_logo, if (width in 1..204) View.GONE else View.VISIBLE)
            manager.updateAppWidget(id, views)
        }
    }

    suspend fun action(action: String, owner: String?) {
        accounts.ready.first { it }
        val c = accounts.current.value ?: return
        if (owner != c.id) return
        val state = hub.state.value
        val args =
            if (action == ReaderWidget.MARK) {
                if (state.owner != c.id || state.book == null || state.finished) return
                Bundle()
            } else if (action != ReaderWidget.TOGGLE) {
                if (state.owner != c.id || state.book == null) return
                val delta = settings.forUser(c.id).first().jumpSeconds * if (action == ReaderWidget.BACK) -1 else 1
                bundleOf("action" to "jump", "seconds" to delta)
            } else if (state.owner == c.id && state.book != null) {
                bundleOf("action" to "toggle")
            } else {
                val last = dao.recent(c.id).first().firstOrNull() ?: return
                bundleOf("action" to "open", "item" to last.bookId)
            }
        val controller =
            MediaController.Builder(
                    context,
                    SessionToken(context, ComponentName(context, ListeningService::class.java)),
                )
                .buildAsync()
                .await()
        try {
            if (c !== accounts.current.value) return
            args.putString("owner", c.id)
            val key = if (action == ReaderWidget.MARK) ACTION_BOOKMARK else ACTION_COMMAND
            val outcome = controller.sendCustomCommand(SessionCommand(key, Bundle.EMPTY), args).await()
            if (
                outcome.resultCode != androidx.media3.session.SessionResult.RESULT_SUCCESS ||
                    accounts.current.value !== c
            )
                return
            if (action == ReaderWidget.MARK) {
                android.widget.Toast.makeText(
                        context,
                        "已在 ${clock(state.positionMs)} 加书签",
                        android.widget.Toast.LENGTH_SHORT,
                    )
                    .show()
            } else if (action == ReaderWidget.TOGGLE && !state.playRequested) {
                hub.state.first { it.playing || it.error != null }
            }
        } finally {
            controller.release()
        }
    }
}
