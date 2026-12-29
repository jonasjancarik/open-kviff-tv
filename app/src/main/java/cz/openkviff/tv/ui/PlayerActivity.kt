package cz.openkviff.tv.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.ApiException
import cz.openkviff.tv.api.Http
import cz.openkviff.tv.api.Source
import cz.openkviff.tv.api.TAG
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import cz.openkviff.tv.api.formatClock
import cz.openkviff.tv.api.formatRentals
import kotlinx.coroutines.launch

@UnstableApi
class PlayerActivity : ComponentActivity() {
    private val app get() = application as App
    private lateinit var tile: Tile
    private lateinit var playerView: PlayerView
    private lateinit var loading: ProgressBar
    private lateinit var seekInfo: TextView
    private var player: ExoPlayer? = null
    private var source: Source? = null
    private var startPosition = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }

    private val saveTicker = object : Runnable {
        override fun run() {
            saveProgress(periodic = true)
            handler.postDelayed(this, 15_000)
        }
    }
    private val hideSeekInfo = Runnable { seekInfo.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        tile = Tile.from(intent)
        playerView = findViewById(R.id.player)
        loading = findViewById(R.id.loading)
        seekInfo = findViewById(R.id.seekInfo)
        playerView.setControllerShowTimeoutMs(3500)
        // The progress bar's own left/right step is a twentieth of the film (about five minutes);
        // 10 s matches the arrows outside the controls.
        playerView.findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
            ?.setKeyTimeIncrement(10_000)
        playerView.subtitleView?.apply {
            setStyle(CaptionStyleCompat(Color.WHITE, 0x99000000.toInt(), Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null))
            // Some films' subtitle tracks carry their own font size, which comes out a few pixels tall.
            setApplyEmbeddedFontSizes(false)
            setFractionalTextSize(0.058f)
        }
        startPosition = if (intent.getBooleanExtra("resume", true))
            (app.watch.position(tile.id) - 5_000).coerceAtLeast(0) else 0
        savedInstanceState?.getLong("pos", -1)?.takeIf { it >= 0 }?.let { startPosition = it }
        fetchSource()
    }

    private fun fetchSource() {
        loading.visibility = View.VISIBLE
        findViewById<View>(R.id.errorBox).visibility = View.GONE
        lifecycleScope.launch {
            try {
                val token = app.auth.playbackToken()
                source = Tivio.source(tile.id, app.auth.deviceId, token)
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) startPlayer()
            } catch (e: ApiException) {
                showSourceError(e)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (source != null && player == null) startPlayer()
    }

    // Saved on pause too: the screen behind the player becomes visible, and reads the lists,
    // before this activity stops.
    override fun onPause() {
        super.onPause()
        saveProgress()
    }

    override fun onStop() {
        super.onStop()
        releasePlayer()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong("pos", it.currentPosition) }
    }

    private fun startPlayer() {
        val src = source ?: return
        val dataSource = OkHttpDataSource.Factory(Http.client).setUserAgent(Http.USER_AGENT)
        val drmProvider = DefaultDrmSessionManagerProvider().apply { setDrmHttpDataSourceFactory(dataSource) }
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSource).setDrmSessionManagerProvider(drmProvider)

        val dm = resources.displayMetrics
        val selector = DefaultTrackSelector(this)
        val subs = prefs.getString("subs", "cs")
        selector.setParameters(selector.buildUponParameters().apply {
            setMaxVideoSize(maxOf(dm.widthPixels, 1920), maxOf(dm.heightPixels, 1080))
            setExceedRendererCapabilitiesIfNecessary(false)
            if (subs == "off") {
                setPreferredTextLanguage(null)
                setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
            } else {
                setPreferredTextLanguage(subs)
            }
        })

        // A modest buffer: enough to ride out Wi-Fi hiccups, small enough not to push
        // the TV's 1.8 GB of RAM into swapping.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 45_000, 1_500, 3_000)
            .setTargetBufferBytes(40 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setTrackSelector(selector)
            .setLoadControl(loadControl)
            .setBandwidthMeter(DefaultBandwidthMeter.Builder(this).setInitialBitrateEstimate(6_000_000).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player = p
        playerView.player = p

        val item = MediaItem.Builder().setUri(src.url).apply {
            if (src.url.contains(".mpd")) setMimeType(MimeTypes.APPLICATION_MPD)
            else if (src.url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
            if (src.licenseUrl != null) {
                val scheme = when (src.drmScheme?.lowercase()) {
                    "playready" -> C.PLAYREADY_UUID
                    else -> C.WIDEVINE_UUID
                }
                setDrmConfiguration(MediaItem.DrmConfiguration.Builder(scheme)
                    .setLicenseUri(src.licenseUrl)
                    .setLicenseRequestHeaders(src.licenseHeaders)
                    .build())
            }
        }.build()

        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading.visibility = if (state == Player.STATE_BUFFERING && !p.playWhenReady) View.VISIBLE else View.GONE
                if (state == Player.STATE_READY) loading.visibility = View.GONE
                if (state == Player.STATE_ENDED) {
                    Log.i(TAG, "Playback ended")
                    saveProgress()
                    // The detail then puts focus on its tabs, with similar films one step away.
                    setResult(RESULT_OK, Intent().putExtra("ended", true))
                    finish()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Playback error ${error.errorCodeName}", error)
                val drm = error.errorCode in 6000..6999
                showError(
                    if (drm) "Toto video je chráněné (DRM) a televize ho nedokázala odemknout.\n(${error.errorCodeName})"
                    else "Video se nepodařilo přehrát.\n(${error.errorCodeName})",
                    "Zkusit znovu",
                ) { retry() }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val v = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                Log.i(TAG, "Tracks: video groups=${tracks.groups.count { it.type == C.TRACK_TYPE_VIDEO }}, " +
                    "text=${tracks.groups.count { it.type == C.TRACK_TYPE_TEXT }}, selectedVideo=${v?.mediaTrackGroup?.length}")
            }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                Log.i(TAG, "Video ${format.width}x${format.height} @ ${format.bitrate / 1000} kb/s ${format.codecs}")
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                Log.i(TAG, "Dropped $droppedFrames video frames in $elapsedMs ms")
            }

            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                Log.i(TAG, "Video decoder $decoderName (init $initializationDurationMs ms)")
            }
        })
        logWidevineLevel()
        p.setMediaItem(item, startPosition)
        p.prepare()
        p.playWhenReady = true
        playerView.hideController()
        playerView.requestFocus()
        handler.postDelayed(saveTicker, 15_000)
    }

    private fun logWidevineLevel() {
        runCatching {
            val drm = android.media.MediaDrm(C.WIDEVINE_UUID)
            Log.i(TAG, "Widevine security level: ${drm.getPropertyString("securityLevel")}")
            if (android.os.Build.VERSION.SDK_INT >= 28) drm.close() else @Suppress("DEPRECATION") drm.release()
        }.onFailure { Log.w(TAG, "Widevine unavailable: $it") }
    }

    private fun releasePlayer() {
        handler.removeCallbacks(saveTicker)
        val p = player ?: return
        saveProgress()
        rememberSubtitleChoice(p)
        startPosition = p.currentPosition
        p.release()
        player = null
        playerView.player = null
    }

    private fun rememberSubtitleChoice(p: ExoPlayer) {
        val text = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        val hasText = p.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
        if (!hasText) return
        val lang = text?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language } }
        prefs.edit().putString("subs", if (text == null) "off" else (lang ?: "cs")).apply()
    }

    private var accountSavedAt = android.os.SystemClock.elapsedRealtime()
    private var accountSavedPos = -1L

    private fun saveProgress(periodic: Boolean = false) {
        val p = player ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: tile.durationMs
        if (dur <= 0) return
        app.watch.update(tile.copy(durationMs = dur), p.currentPosition, dur)
        // The account gets the position every two minutes and when playback stops, not on
        // every local save: each call costs the slow TV a request.
        val now = android.os.SystemClock.elapsedRealtime()
        val pos = p.currentPosition
        if ((!periodic || now - accountSavedAt >= 120_000) && kotlin.math.abs(pos - accountSavedPos) > 2_000) {
            accountSavedAt = now
            accountSavedPos = pos
            app.accountLists.savePosition(tile, pos, dur)
        }
    }

    private fun retry() {
        releasePlayer()
        source = null
        fetchSource()
    }

    private fun showSourceError(e: ApiException) {
        // "User has not purchased given monetized document": the film needs a subscription or a
        // rental this account doesn't have. Signed out, playback runs through an anonymous
        // account, so the service answers this way instead of with UNAUTHENTICATED.
        val notPaid = e.status == "PERMISSION_DENIED" && e.message.orEmpty().contains("purchase", ignoreCase = true)
        if (notPaid) {
            loading.visibility = View.VISIBLE
            lifecycleScope.launch {
                val access = runCatching { Tivio.access(tile.id) }.getOrNull()
                showNotPaid(access)
            }
            return
        }
        val needsSignIn = e.status == "UNAUTHENTICATED" ||
            (e.status == "PERMISSION_DENIED" && !app.auth.signedIn)
        when {
            needsSignIn -> showSignIn("Tento film je jen pro předplatitele.\nPřihlaste se svým účtem KVIFF.TV.")
            e.status in setOf("PERMISSION_DENIED", "FAILED_PRECONDITION", "NOT_FOUND") -> showError(
                "Tento titul teď nemůžete přehrát. Možná není součástí vašeho předplatného nebo už není v nabídce.\n(${e.message})",
                null, null,
            )
            else -> showError(e.message ?: "Video se nepodařilo načíst.", "Zkusit znovu") { retry() }
        }
    }

    private fun showNotPaid(access: Tivio.Access?) {
        val signedIn = app.auth.signedIn
        val prices = access?.rentals?.takeIf { it.isNotEmpty() }?.let(::formatRentals)
        when {
            access?.rentalOnly == true && signedIn -> showError(
                "${tile.title} není v předplatném KVIFF.TV, půjčuje se zvlášť: $prices.\n" +
                    "Půjčit si ho můžete na kviff.tv pod svým účtem, potom ho tady přehrajete.",
                "Zkusit znovu",
            ) { retry() }
            access?.rentalOnly == true -> showSignIn(
                "${tile.title} není v předplatném KVIFF.TV, půjčuje se zvlášť: $prices.\n" +
                    "Půjčit si ho můžete na kviff.tv, potom se tady přihlaste stejným účtem.",
            )
            !signedIn -> showSignIn("Tento film je jen pro předplatitele.\nPřihlaste se svým účtem KVIFF.TV.")
            else -> showError(
                "Tento film je v předplatném KVIFF.TV, které váš účet teď nemá." +
                    (prices?.let { "\nPůjčit si ho můžete i zvlášť na kviff.tv: $it." } ?: ""),
                "Zkusit znovu",
            ) { retry() }
        }
    }

    private fun showSignIn(message: String) = showError(message, "Přihlásit se") {
        startActivity(Intent(this, AccountActivity::class.java)); finish()
    }

    private fun showError(message: String, action: String?, onAction: (() -> Unit)?) {
        loading.visibility = View.GONE
        playerView.hideController()
        findViewById<View>(R.id.errorBox).visibility = View.VISIBLE
        findViewById<TextView>(R.id.errorText).text = message
        val btn = findViewById<Button>(R.id.errorAction)
        if (action != null && onAction != null) {
            btn.text = action
            btn.visibility = View.VISIBLE
            btn.setOnClickListener { onAction() }
            btn.requestFocus()
        } else {
            btn.visibility = View.GONE
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val p = player
        if (p == null || findViewById<View>(R.id.errorBox).visibility == View.VISIBLE) return super.dispatchKeyEvent(event)
        val controllerShown = playerView.isControllerFullyVisible
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePlay(p); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { p.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { p.pause(); playerView.showController(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(p, event, 1); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(p, event, -1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!controllerShown) { seekBy(p, event, 1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!controllerShown) { seekBy(p, event, -1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    if (!controllerShown) { togglePlay(p); return true }
            }
        } else if (event.action == KeyEvent.ACTION_UP && !controllerShown) {
            // Swallow the matching key-up so PlayerView doesn't pop the controller over the seek label.
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun togglePlay(p: ExoPlayer) {
        if (p.isPlaying) { p.pause(); playerView.showController() } else { p.play(); playerView.hideController() }
    }

    private fun seekBy(p: ExoPlayer, event: KeyEvent, direction: Int) {
        // Holding the button accelerates, but only after a while: 10 s steps for about the
        // first two seconds, then 30 s, and 60 s after about five seconds.
        val step = when {
            event.repeatCount > 60 -> 60_000L
            event.repeatCount > 25 -> 30_000L
            else -> 10_000L
        }
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (p.currentPosition + direction * step).coerceIn(0, dur)
        p.seekTo(target)
        seekInfo.text = (if (direction > 0) "⏩ " else "⏪ ") + formatClock(target) +
            (if (dur != Long.MAX_VALUE) " / ${formatClock(dur)}" else "")
        seekInfo.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeekInfo)
        handler.postDelayed(hideSeekInfo, 1500)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
