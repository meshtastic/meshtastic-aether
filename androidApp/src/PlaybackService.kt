package org.meshtastic.aether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.meshtastic.aether.log.Log

/** The process's session host: the session outlives the activity, which shows it while it is open. */
internal object Playback {
    val sessions = SessionHost(CoroutineScope(SupervisorJob() + Dispatchers.Main))

    private var kiosk = false

    /**
     * Whether the window is a kiosk: once a launch asks for it, it holds for the life of the process, so a window
     * recreated after a configuration change, or reopened from the launcher over the running session, stays locked.
     */
    fun kiosk(asked: Boolean): Boolean {
        if (asked) kiosk = true
        return kiosk
    }
}

/**
 * Keeps the process in the foreground while a session runs, so the link and the audio carry on behind another app,
 * with the screen off and after the activity is gone, and offers the session to the system media controls. It starts
 * when a session starts and stops when the session ends.
 */
class PlaybackService : Service() {
    private val sessions get() = Playback.sessions
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var focus: AudioFocusRequest
    private var resumeOnGain = false
    private val artwork by lazy(::markArtwork)
    private val notifications by lazy { PlaybackNotifications(this, sessions) }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause(resume = false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener(::onFocusChange)
            .build()
        session = MediaSession(this, "Aether").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = play()
                    override fun onPause() = pause(resume = false)
                    override fun onStop() = sessions.stop()
                    override fun onSkipToNext() = sessions.nextGenre()
                    override fun onCustomAction(action: String, extras: Bundle?) {
                        when (action) {
                            ACTION_STOP -> sessions.stop()
                            ACTION_NEXT_VISUAL -> sessions.nextVisual()
                        }
                    }
                },
            )
            setSessionActivity(notifications.openApp())
            isActive = true
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW),
        )
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        scope.launch {
            snapshotFlow { sessions.isRunning to sessions.paused }.collect { (running, paused) ->
                when {
                    !running -> stopSelf()

                    // Every unpause, the first play included, needs focus: refused during a call, the session stays
                    // silent until the person plays it again.
                    !paused && audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED ->
                        pause(resume = false)

                    else -> publish(paused)
                }
            }
        }
        scope.launch {
            // The node count climbs quickly at the start of a session: at most one update every few seconds, the
            // latest one.
            snapshotFlow { sessions.nowPlaying }.filterNotNull().distinctUntilChanged().conflate().collect {
                describe(it)
                delay(METADATA_INTERVAL_MS)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> play()
            ACTION_PAUSE -> pause(resume = false)
            ACTION_STOP -> sessions.stop()
            ACTION_NEXT_GENRE -> sessions.nextGenre()
        }
        val notification = notifications.build(sessions.paused, session.sessionToken)
        // The system may refuse the foreground state (a start it no longer allows from the background, or a stale
        // notification action after the session ended): stop instead of crashing the process.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "foreground refused", e)
            stopSelf()
        } catch (e: SecurityException) {
            Log.w(TAG, "foreground refused", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(noisy)
        audio.abandonAudioFocusRequest(focus)
        session.isActive = false
        session.release()
        Log.i(TAG, "stopped")
        super.onDestroy()
    }

    private fun play() {
        resumeOnGain = false
        if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) sessions.pause(false)
    }

    private fun pause(resume: Boolean) {
        resumeOnGain = resume
        sessions.pause(true)
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause(resume = false)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (!sessions.paused) pause(resume = true)
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnGain) play()
        }
    }

    private fun publish(paused: Boolean) {
        // No seek, rewind or fast-forward, and no duration in the metadata: the piece is endless, so the controls show
        // it as live, with no scrubber. Skip to next moves to the next genre.
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT
        val visual = PlaybackState.CustomAction.Builder(
            ACTION_NEXT_VISUAL,
            getString(R.string.playback_next_visual),
            R.drawable.ic_visual,
        ).build()
        // Android 13 and later draw the controls from this state and offer no stop of their own, so stop is a
        // custom action.
        val stop = PlaybackState.CustomAction.Builder(ACTION_STOP, getString(R.string.playback_stop), STOP_ICON).build()
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .addCustomAction(visual)
                .addCustomAction(stop)
                .setState(
                    if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1f,
                )
                .build(),
        )
        val shown = notifications.build(paused, session.sessionToken)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, shown)
    }

    /**
     * Gives the system media controls the genre as the title, the visual, source and nodes heard as the subtitle and
     * the æther mark as the artwork: a TV's Now Playing card, the phone remote's and the notification all read it.
     */
    private fun describe(playing: NowPlaying) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, playing.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, playing.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, playing.subtitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, playing.subtitle)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, artwork)
                .build(),
        )
        val shown = notifications.build(sessions.paused, session.sessionToken)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, shown)
    }

    /** The æther mark, the launcher icon's layers drawn full bleed, square, for the artwork. */
    private fun markArtwork(): Bitmap {
        val bitmap = Bitmap.createBitmap(ARTWORK_PX, ARTWORK_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (layer in intArrayOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
            getDrawable(layer)?.run {
                setBounds(0, 0, ARTWORK_PX, ARTWORK_PX)
                draw(canvas)
            }
        }
        return bitmap
    }

    private companion object {
        const val TAG = "playback"
        const val NOTIFICATION_ID = 1
        const val METADATA_INTERVAL_MS = 3_000L
        const val ARTWORK_PX = 320
    }
}

private const val CHANNEL = "playback"
private const val ACTION_PLAY = "org.meshtastic.aether.PLAY"
private const val ACTION_PAUSE = "org.meshtastic.aether.PAUSE"
private const val ACTION_STOP = "org.meshtastic.aether.STOP"
private const val ACTION_NEXT_GENRE = "org.meshtastic.aether.NEXT_GENRE"
private const val ACTION_NEXT_VISUAL = "org.meshtastic.aether.NEXT_VISUAL"
private val STOP_ICON = android.R.drawable.ic_menu_close_clear_cancel

/** Builds the playback notification and the intents that open the app or send a transport action to the service. */
private class PlaybackNotifications(private val context: Context, private val sessions: SessionHost) {
    fun build(paused: Boolean, token: MediaSession.Token): Notification {
        val toggle = if (paused) {
            action(android.R.drawable.ic_media_play, R.string.playback_play, ACTION_PLAY)
        } else {
            action(android.R.drawable.ic_media_pause, R.string.playback_pause, ACTION_PAUSE)
        }
        val playing = sessions.nowPlaying
        val text = if (paused) context.getString(R.string.playback_paused) else playing?.subtitle
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(playing?.title ?: context.getString(R.string.app_name))
            .setContentText(text ?: context.getString(R.string.playback_playing))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(toggle)
            .addAction(action(android.R.drawable.ic_media_next, R.string.playback_next_genre, ACTION_NEXT_GENRE))
            .addAction(action(STOP_ICON, R.string.playback_stop, ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun action(icon: Int, label: Int, action: String): Notification.Action {
        val intent = Intent(context, PlaybackService::class.java).setAction(action)
        val pending = PendingIntent.getService(context, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(context, icon), context.getString(label), pending)
            .build()
    }

    /** The launcher intent, so a tap brings back the running activity instead of starting a second session. */
    fun openApp(): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }
}
