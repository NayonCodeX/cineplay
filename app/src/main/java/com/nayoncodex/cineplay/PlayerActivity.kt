package com.nayoncodex.cineplay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs

@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {

    private lateinit var prefs: Prefs
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var controls: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var timeText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playBtn: ImageButton
    private lateinit var centerInfo: TextView
    private lateinit var lockBtn: ImageButton
    private lateinit var volumeBtn: Button

    private var uris: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var index = 0
    private var locked = false
    private var controlsVisible = true
    private var externalSubUri: Uri? = null
    private var externalSubMime: String = MimeTypes.APPLICATION_SUBRIP
    private var resizeModeIdx = 0
    private val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    )
    private val resizeNames = arrayOf("Fit", "Fill", "Crop/Zoom")

    // Volume 0..200 (%): 0-100 system volume, 100-200 LoudnessEnhancer boost.
    private var volumePercent = 100
    private var loudness: LoudnessEnhancer? = null
    private var loudnessSession = 0
    private var boostWarned = false
    private var brightness = 0.7f

    // Real video size for PiP aspect ratio (updated on every size change).
    private var videoWidth = 0
    private var videoHeight = 0
    private var videoRotation = 0

    // Track dialogs requested before tracks are loaded are queued, not shown empty.
    private var tracksReady = false
    private var pendingTrackDialog: String? = null // "audio" or "subtitle"
    private var loadingTracksDialog: AlertDialog? = null

    private val handler = Handler(Looper.getMainLooper())
    private var seeking = false
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun currentUri(): String = uris.getOrElse(index) { "" }
    private fun currentTitle(): String = titles.getOrElse(index) { "Video" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        uris = intent.getStringArrayListExtra("uris") ?: emptyList()
        titles = intent.getStringArrayListExtra("titles") ?: emptyList()
        index = intent.getIntExtra("index", 0)
        if (uris.isEmpty()) handleExternalIntent(intent) // "Open with CinePlay"
        if (uris.isEmpty()) {
            // Reopened from the background-play notification after process death.
            val saved = prefs.playlist()
            if (saved != null) {
                uris = saved.first; titles = saved.second; index = saved.third
            }
        }
        index = index.coerceIn(0, maxOf(0, uris.lastIndex))
        if (uris.isEmpty()) { finish(); return }
        // Start from the phone's real volume; only a saved boost (>100) overrides.
        val am = getSystemService(AudioManager::class.java)
        val sysPct = if (am != null) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max > 0) am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max else 100
        } else 100
        volumePercent = if (prefs.boostPercent > 100) prefs.boostPercent else sysPct
        buildUi()
        initPlayer()
        loadVideo(resume = true)
    }

    /** Single-video playlist from an external VIEW intent (file manager etc.). */
    private fun handleExternalIntent(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (intent.action != Intent.ACTION_VIEW) return false
        try {
            if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                contentResolver.takePersistableUriPermission(
                    data, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        } catch (e: Exception) { /* temporary grant still works for this session */ }
        uris = listOf(data.toString())
        titles = listOf(displayName(data))
        index = 0
        return true
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) {
                    val name = c.getString(i)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (e: Exception) { /* fall through to path segment */ }
        return Logic.titleFromPathSegment(
            try { Uri.decode(uri.lastPathSegment) } catch (e: Exception) { uri.lastPathSegment }
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handleExternalIntent(intent)) {
            savePosition()
            externalSubUri = null
            loadVideo(resume = true)
        }
    }

    // ---------- UI ----------
    private fun iconButton(iconRes: Int, desc: String, action: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(iconRes); setColorFilter(Color.WHITE)
            contentDescription = desc
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 20, 20, 32)); cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(48)).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            }
            setOnClickListener { if (!locked) action() }
        }

    private fun ctlButton(label: String, iconRes: Int, action: () -> Unit): Button = Button(this).apply {
        text = label; textSize = 14f; isAllCaps = false; setTextColor(Color.WHITE)
        setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
        compoundDrawablePadding = dp(6)
        contentDescription = label
        background = GradientDrawable().apply {
            setColor(Color.argb(140, 20, 20, 32)); cornerRadius = dp(14).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)
        ).apply { leftMargin = dp(5); rightMargin = dp(5) }
        setOnClickListener { if (!locked) action() }
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = resizeModes[0]
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(playerView)

        // Gesture overlay (below controls)
        val overlay = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(overlay)
        attachGestures(overlay)

        centerInfo = TextView(this).apply {
            textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.argb(150, 0, 0, 0)); cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        root.addView(centerInfo)

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(170, 0, 0, 0), Color.TRANSPARENT, Color.argb(190, 0, 0, 0))
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        // Top row: back, title, lock
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(iconButton(R.drawable.ic_back, "পেছনে") { finish() })
        titleText = TextView(this).apply {
            textSize = 16f; setTextColor(Color.WHITE); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
            setPadding(dp(8), 0, dp(8), 0)
        }
        top.addView(titleText)
        lockBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_lock_open); setColorFilter(Color.WHITE)
            contentDescription = "স্ক্রিন লক"
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 20, 20, 32)); cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(48))
            setOnClickListener { toggleLock() }
        }
        top.addView(iconButton(R.drawable.ic_pip, "পিকচার-ইন-পিকচার") { enterPip() })
        top.addView(lockBtn)
        controls.addView(top)

        controls.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        // Seek row
        timeText = TextView(this).apply {
            textSize = 13f; setTextColor(Color.WHITE); setPadding(dp(6), 0, 0, 0)
        }
        controls.addView(timeText)
        seekBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pl = player ?: return
                    if (fromUser && pl.duration > 0) {
                        val target = pl.duration * p / 1000
                        timeText.text = "${Logic.formatDuration(target)} / ${Logic.formatDuration(pl.duration)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    seeking = false
                    val pl = player ?: return
                    if (pl.duration > 0) pl.seekTo(pl.duration * (sb?.progress ?: 0) / 1000)
                }
            })
        }
        controls.addView(seekBar)

        // Transport row
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        }
        transport.addView(iconButton(R.drawable.ic_prev, "আগের ভিডিও") { playAt(index - 1) })
        transport.addView(ctlButton("10", R.drawable.ic_rewind) { seekBy(-10_000) })
        playBtn = iconButton(R.drawable.ic_pause, "প্লে / পজ") { togglePlay() }
        transport.addView(playBtn)
        transport.addView(ctlButton("10", R.drawable.ic_forward) { seekBy(10_000) })
        transport.addView(iconButton(R.drawable.ic_next, "পরের ভিডিও") { playAt(index + 1) })
        controls.addView(transport)

        // Options row
        val options = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        options.addView(ctlButton("Audio", R.drawable.ic_audio) { showAudioDialog() })
        options.addView(ctlButton("Subtitle", R.drawable.ic_subtitle) { showSubtitleDialog() })
        volumeBtn = ctlButton("${volumePercent}%", R.drawable.ic_volume) { showVolumeDialog() }
        options.addView(volumeBtn)
        options.addView(ctlButton("Speed", R.drawable.ic_speed) { showSpeedDialog() })
        options.addView(iconButton(R.drawable.ic_aspect, "স্ক্রিন সাইজ") { cycleResize() })
        options.addView(iconButton(R.drawable.ic_more, "আরো অপশন") { showMoreDialog() })
        controls.addView(options)

        root.addView(controls)
        setContentView(root)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private fun showCenter(text: String, iconRes: Int = 0) {
        centerInfo.text = text
        centerInfo.setCompoundDrawablesWithIntrinsicBounds(0, iconRes, 0, 0)
        centerInfo.compoundDrawablePadding = if (iconRes != 0) dp(6) else 0
        centerInfo.compoundDrawables.getOrNull(1)?.setTint(Color.WHITE)
        centerInfo.visibility = View.VISIBLE
        handler.removeCallbacksAndMessages("center")
        handler.postAtTime({ centerInfo.visibility = View.GONE },
            "center", android.os.SystemClock.uptimeMillis() + 900)
    }

    private fun setControlsVisible(v: Boolean) {
        controlsVisible = v
        controls.visibility = if (v) View.VISIBLE else View.GONE
        if (v) hideSystemBars()
    }

    private fun toggleLock() {
        locked = !locked
        seekBar.isEnabled = !locked
        lockBtn.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
        Toast.makeText(
            this,
            if (locked) "স্ক্রিন লক — খুলতে লক আইকন চাপুন" else "লক খুলেছে",
            Toast.LENGTH_SHORT
        ).show()
        if (locked) setControlsVisible(false)
    }

    // ---------- Player ----------
    private fun initPlayer() {
        val pl = ExoPlayer.Builder(this).build()
        player = pl
        playerView.player = pl
        val builder = pl.trackSelectionParameters.buildUpon()
        prefs.preferredAudioLang?.let { builder.setPreferredAudioLanguage(it) }
        prefs.preferredSubLang?.let { builder.setPreferredTextLanguage(it) }
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !prefs.subtitlesOn)
        pl.trackSelectionParameters = builder.build()
        pl.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                playBtn.setImageResource(if (pl.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                if (state == Player.STATE_ENDED) playAt(index + 1)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playBtn.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                if (isPlaying && volumePercent > 100) {
                    applyVolume(volumePercent, showUi = false, setSystem = false)
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
                videoRotation = videoSize.unappliedRotationDegrees
                if (isInPictureInPictureMode) {
                    try { setPictureInPictureParams(pipParams()) } catch (e: Exception) {}
                }
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (tracks.groups.isEmpty()) return // still loading, not ready yet
                tracksReady = true
                loadingTracksDialog?.dismiss()
                loadingTracksDialog = null
                when (pendingTrackDialog) {
                    "audio" -> { pendingTrackDialog = null; showAudioDialog() }
                    "subtitle" -> { pendingTrackDialog = null; showSubtitleDialog() }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                pendingTrackDialog = null
                loadingTracksDialog?.dismiss()
                loadingTracksDialog = null
                Toast.makeText(
                    this@PlayerActivity,
                    "এই ভিডিওটি চালানো যায়নি — ফরম্যাট/কোডেক সাপোর্ট নাও থাকতে পারে।",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
    }

    private fun loadVideo(resume: Boolean) {
        val pl = player ?: return
        tracksReady = false
        videoWidth = 0; videoHeight = 0; videoRotation = 0
        titleText.text = currentTitle()
        prefs.addRecent(currentUri(), currentTitle())
        val itemBuilder = MediaItem.Builder().setUri(Uri.parse(currentUri()))
        externalSubUri?.let { sub ->
            itemBuilder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(sub)
                        .setMimeType(externalSubMime)
                        .setLanguage("und")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        }
        pl.setMediaItem(itemBuilder.build())
        pl.prepare()
        val pos = if (resume) prefs.position(currentUri()) else 0L
        if (pos > 0) pl.seekTo(pos)
        pl.playWhenReady = true
        prefs.savePlaylist(uris, titles, index)
        applyVolume(volumePercent, showUi = false, setSystem = false)
    }

    private fun savePosition() {
        val pl = player ?: return
        prefs.savePosition(currentUri(), pl.currentPosition, pl.duration)
    }

    private fun playAt(newIndex: Int) {
        if (newIndex !in uris.indices) {
            if (newIndex >= uris.size) Toast.makeText(this, "শেষ ভিডিও", Toast.LENGTH_SHORT).show()
            return
        }
        savePosition()
        index = newIndex
        externalSubUri = null
        loadVideo(resume = true)
    }

    private fun togglePlay() {
        val pl = player ?: return
        when {
            pl.isPlaying -> pl.pause()
            pl.playbackState == Player.STATE_ENDED -> { pl.seekTo(0); pl.play() }
            else -> pl.play()
        }
    }

    private fun seekBy(deltaMs: Long) {
        val pl = player ?: return
        val target = (pl.currentPosition + deltaMs).coerceIn(0, maxOf(0, pl.duration))
        pl.seekTo(target)
        showCenter(if (deltaMs > 0) "+10s" else "−10s")
    }

    private fun updateProgress() {
        val pl = player ?: return
        if (seeking || pl.duration <= 0) return
        seekBar.progress = (pl.currentPosition * 1000 / pl.duration).toInt()
        seekBar.secondaryProgress = (pl.bufferedPosition * 1000 / pl.duration).toInt()
        timeText.text =
            "${Logic.formatDuration(pl.currentPosition)} / ${Logic.formatDuration(pl.duration)}"
    }

    // ---------- Volume 0..200% ----------
    private fun applyVolume(percent: Int, showUi: Boolean = true, setSystem: Boolean = true) {
        volumePercent = percent.coerceIn(0, 200)
        val am = getSystemService(AudioManager::class.java)
        if (am != null && setSystem) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val sysPct = minOf(volumePercent, 100)
            am.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                (max * sysPct / 100f).toInt().coerceIn(0, max), 0
            )
        }
        // Boost above 100% via LoudnessEnhancer on the player's audio session.
        val sessionId = player?.audioSessionId ?: 0
        try {
            if (volumePercent > 100 && sessionId != 0) {
                if (loudness == null || loudnessSession != sessionId) {
                    try { loudness?.release() } catch (e: Exception) {}
                    loudness = LoudnessEnhancer(sessionId)
                    loudnessSession = sessionId
                }
                loudness?.setTargetGain(Logic.boostGainMb(volumePercent))
                loudness?.enabled = true
                if (!boostWarned) {
                    boostWarned = true
                    Toast.makeText(
                        this,
                        "১০০%-এর বেশি ভলিউমে শব্দ বিকৃত (distortion) হতে পারে",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                loudness?.enabled = false
            }
        } catch (e: Exception) {
            // Some devices reject the effect; system volume still applies.
        }
        prefs.boostPercent = maxOf(100, volumePercent)
        if (::volumeBtn.isInitialized) volumeBtn.text = "$volumePercent%"
        if (showUi) showCenter("ভলিউম $volumePercent%", R.drawable.ic_volume)
    }

    private fun showVolumeDialog() {
        val seek = SeekBar(this).apply {
            max = 200; progress = volumePercent
            setPadding(dp(24), dp(20), dp(24), dp(8))
        }
        val label = TextView(this).apply {
            text = "ভলিউম: $volumePercent% (১০০%-এর বেশি = বুস্ট, শব্দ বিকৃত হতে পারে)"
            setPadding(dp(24), dp(16), dp(24), 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; addView(label); addView(seek)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                label.text = "ভলিউম: $p% (১০০%-এর বেশি = বুস্ট, শব্দ বিকৃত হতে পারে)"
                if (fromUser) applyVolume(p, showUi = false)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        AlertDialog.Builder(this).setTitle("ভলিউম (0–200%)")
            .setView(box).setPositiveButton("ঠিক আছে", null).show()
    }

    // ---------- Tracks ----------
    private data class TrackOption(
        val group: Tracks.Group, val trackIndex: Int,
        val label: String, val language: String?, val selected: Boolean
    )

    private fun trackOptions(type: Int): List<TrackOption> {
        val pl = player ?: return emptyList()
        val out = mutableListOf<TrackOption>()
        for (group in pl.currentTracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val f = group.getTrackFormat(i)
                val codec = f.codecs ?: f.sampleMimeType?.substringAfter('/')
                out.add(
                    TrackOption(
                        group, i,
                        Logic.trackLabel(f.language, f.label, codec, f.channelCount, out.size),
                        f.language, group.isTrackSelected(i)
                    )
                )
            }
        }
        return out
    }

    /** Queue the dialog until tracks load; shows a loading state meanwhile. */
    private fun queueTrackDialog(kind: String): Boolean {
        if (tracksReady) return false
        pendingTrackDialog = kind
        if (loadingTracksDialog == null) {
            loadingTracksDialog = AlertDialog.Builder(this)
                .setTitle(if (kind == "audio") "অডিও ভাষা" else "সাবটাইটেল")
                .setMessage("ট্র্যাক লোড হচ্ছে… একটু অপেক্ষা করুন")
                .setNegativeButton("বাতিল") { _, _ -> pendingTrackDialog = null }
                .setOnCancelListener { pendingTrackDialog = null }
                .show()
        }
        return true
    }

    private fun showAudioDialog() {
        if (queueTrackDialog("audio")) return
        val options = trackOptions(C.TRACK_TYPE_AUDIO)
        if (options.isEmpty()) {
            Toast.makeText(this, "অডিও ট্র্যাক পাওয়া যায়নি", Toast.LENGTH_SHORT).show(); return
        }
        val labels = options.map {
            (if (it.selected) "● " else "○ ") + it.label
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("অডিও ভাষা সিলেক্ট করুন")
            .setItems(labels) { _, which ->
                val opt = options[which]
                val pl = player ?: return@setItems
                pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                    .setOverrideForType(
                        TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex)
                    )
                    .apply { opt.language?.let { setPreferredAudioLanguage(it) } }
                    .build()
                opt.language?.let { prefs.preferredAudioLang = it }
                Toast.makeText(this, opt.label, Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun showSubtitleDialog() {
        if (queueTrackDialog("subtitle")) return
        val options = trackOptions(C.TRACK_TYPE_TEXT)
        val labels = mutableListOf<String>()
        labels.add(if (!prefs.subtitlesOn) "● সাবটাইটেল বন্ধ" else "○ সাবটাইটেল বন্ধ")
        options.forEach { labels.add((if (it.selected && prefs.subtitlesOn) "● " else "○ ") + it.label) }
        labels.add("নিজের সাবটাইটেল ফাইল (.srt/.vtt)…")
        AlertDialog.Builder(this)
            .setTitle("সাবটাইটেল সিলেক্ট করুন")
            .setItems(labels.toTypedArray()) { _, which ->
                val pl = player ?: return@setItems
                when {
                    which == 0 -> {
                        prefs.subtitlesOn = false
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                    }
                    which == labels.lastIndex -> pickSubtitleFile()
                    else -> {
                        val opt = options[which - 1]
                        prefs.subtitlesOn = true
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(
                                TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex)
                            )
                            .apply { opt.language?.let { setPreferredTextLanguage(it) } }
                            .build()
                        opt.language?.let { prefs.preferredSubLang = it }
                    }
                }
            }.show()
    }

    private fun pickSubtitleFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/x-subrip", "text/vtt", "text/plain", "*/*")
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 200)
        } catch (e: Exception) {
            Toast.makeText(this, "ফাইল পিকার খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 200 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: Exception) { /* temporary grant still works */ }
        var name = ""
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: ""
            }
        } catch (e: Exception) { /* ignore */ }
        externalSubMime = when {
            name.endsWith(".vtt", true) -> MimeTypes.TEXT_VTT
            name.endsWith(".ass", true) || name.endsWith(".ssa", true) -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        externalSubUri = uri
        prefs.subtitlesOn = true
        val pl = player ?: return
        val pos = pl.currentPosition
        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        val wasPlaying = pl.isPlaying
        loadVideo(resume = false)
        pl.seekTo(pos)
        pl.playWhenReady = wasPlaying
        Toast.makeText(this, "সাবটাইটেল যোগ হয়েছে: $name", Toast.LENGTH_SHORT).show()
    }

    // ---------- More options ----------
    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("প্লেব্যাক স্পিড")
            .setItems(labels) { _, which ->
                player?.setPlaybackSpeed(speeds[which])
                showCenter("${speeds[which]}x")
            }.show()
    }

    private fun cycleResize() {
        resizeModeIdx = (resizeModeIdx + 1) % resizeModes.size
        playerView.resizeMode = resizeModes[resizeModeIdx]
        playerView.scaleX = 1f; playerView.scaleY = 1f
        showCenter(resizeNames[resizeModeIdx])
    }

    private fun showMoreDialog() {
        val fav = prefs.isFavorite(currentUri())
        val items = arrayOf(
            if (fav) "প্রিয় থেকে বাদ" else "প্রিয়তে যোগ",
            if (prefs.backgroundPlay) "ব্যাকগ্রাউন্ড প্লে: চালু" else "ব্যাকগ্রাউন্ড প্লে: বন্ধ",
            "পিকচার-ইন-পিকচার (PiP)",
            "About CinePlay"
        )
        AlertDialog.Builder(this).setTitle("আরো অপশন")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val now = prefs.toggleFavorite(currentUri())
                        Toast.makeText(
                            this,
                            if (now) "প্রিয়তে যোগ হয়েছে" else "প্রিয় থেকে বাদ",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    1 -> {
                        prefs.backgroundPlay = !prefs.backgroundPlay
                        if (prefs.backgroundPlay &&
                            Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            requestPermissions(
                                arrayOf(Manifest.permission.POST_NOTIFICATIONS), 300
                            )
                        }
                        Toast.makeText(
                            this,
                            if (prefs.backgroundPlay) "ব্যাকগ্রাউন্ড প্লে চালু — অ্যাপ থেকে বের হলেও শব্দ চলবে"
                            else "ব্যাকগ্রাউন্ড প্লে বন্ধ",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    2 -> enterPip()
                    3 -> startActivity(Intent(this, AboutActivity::class.java))
                }
            }.show()
    }

    private fun pipParams(): PictureInPictureParams {
        val (w, h) = Logic.pipAspect(videoWidth, videoHeight, videoRotation)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h)).build()
    }

    private fun enterPip() {
        try {
            enterPictureInPictureMode(pipParams())
        } catch (e: Exception) {
            Toast.makeText(this, "এই ফোনে PiP সাপোর্ট নেই", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.isPlaying == true && !prefs.backgroundPlay) {
            // Keep video visible in a small window instead of stopping.
            try { enterPip() } catch (e: Exception) { /* ignore */ }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        setControlsVisible(!isInPictureInPictureMode && !locked)
    }

    // ---------- Gestures ----------
    private fun attachGestures(overlay: View) {
        var downX = 0f; var downY = 0f
        var startVolume = 100; var startBrightness = 0.7f
        var startPos = 0L; var mode = 0 // 1 volume, 2 brightness, 3 seek
        var seekTarget = 0L

        val scaleDetector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val s = (playerView.scaleX * detector.scaleFactor).coerceIn(1f, 3f)
                    playerView.scaleX = s; playerView.scaleY = s
                    return true
                }
            })

        val tapDetector = GestureDetector(this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (locked) {
                        controls.visibility = View.VISIBLE
                        handler.postDelayed({
                            if (locked) controls.visibility = View.GONE
                        }, 2000)
                    } else setControlsVisible(!controlsVisible)
                    return true
                }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (locked) return true
                    val w = overlay.width.toFloat()
                    when {
                        e.x < w * 0.35f -> seekBy(-10_000)
                        e.x > w * 0.65f -> seekBy(10_000)
                        else -> { togglePlay(); showCenter(if (player?.isPlaying == true) "প্লে" else "পজ") }
                    }
                    return true
                }
            })

        overlay.setOnTouchListener { v, event ->
            scaleDetector.onTouchEvent(event)
            tapDetector.onTouchEvent(event)
            if (locked) return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y
                    startVolume = volumePercent; startBrightness = brightness
                    startPos = player?.currentPosition ?: 0L
                    mode = 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1) return@setOnTouchListener true
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (mode == 0 && (abs(dx) > dp(24) || abs(dy) > dp(24))) {
                        mode = when {
                            abs(dx) > abs(dy) -> 3
                            downX > v.width / 2f -> 1
                            else -> 2
                        }
                    }
                    when (mode) {
                        1 -> { // volume 0..200, full swipe = 200%
                            val delta = (-dy / v.height * 200).toInt()
                            applyVolume(startVolume + delta)
                        }
                        2 -> {
                            brightness = (startBrightness - dy / v.height).coerceIn(0.01f, 1f)
                            val lp = window.attributes
                            lp.screenBrightness = brightness
                            window.attributes = lp
                            showCenter("ব্রাইটনেস ${(brightness * 100).toInt()}%", R.drawable.ic_brightness)
                        }
                        3 -> {
                            val dur = player?.duration ?: 0L
                            if (dur > 0) {
                                val deltaMs = (dx / v.width * dur).toLong()
                                seekTarget = (startPos + deltaMs).coerceIn(0, dur)
                                val diff = (seekTarget - startPos) / 1000
                                showCenter(
                                    "${if (diff >= 0) "+" else ""}${diff}s\n" +
                                        "${Logic.formatDuration(seekTarget)} / ${Logic.formatDuration(dur)}"
                                )
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode == 3) player?.seekTo(seekTarget)
                    mode = 0
                }
            }
            true
        }
    }

    // ---------- Lifecycle ----------
    override fun onStart() {
        super.onStart()
        try { stopService(Intent(this, PlaybackService::class.java)) } catch (e: Exception) {}
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(ticker)
        savePosition()
        val pl = player ?: return
        if (isInPictureInPictureMode) return
        if (prefs.backgroundPlay && pl.isPlaying) {
            try {
                val intent = Intent(this, PlaybackService::class.java)
                    .putExtra("title", currentTitle())
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent)
                else startService(intent)
            } catch (e: Exception) {
                pl.pause()
            }
        } else {
            pl.pause()
        }
    }

    override fun onDestroy() {
        savePosition()
        handler.removeCallbacks(ticker)
        try { loudness?.release() } catch (e: Exception) {}
        loudness = null
        playerView.player = null
        player?.release()
        player = null
        try { stopService(Intent(this, PlaybackService::class.java)) } catch (e: Exception) {}
        super.onDestroy()
    }
}
