package com.example.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.pow

/**
 * Media3 ExoPlayer wrapper with Stage Mode key transpose (-6..+6 semitones),
 * custom preview scan speed (0.25x..20x), and monotonic clock fallback for
 * standalone .cdg playback and high-speed visual scanning (>2x without audio stutter).
 */
class PlaybackEngine(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val exoPlayer: ExoPlayer = ExoPlayer.Builder(appContext).build()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(30_000L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _hasAudioSource = MutableStateFlow(false)
    val hasAudioSource: StateFlow<Boolean> = _hasAudioSource.asStateFlow()

    private val _scanSpeed = MutableStateFlow(1.0f)
    val scanSpeed: StateFlow<Float> = _scanSpeed.asStateFlow()

    private var keySemitones: Int = 0
    private var tickerJob: Job? = null
    private var pendingSeekMs: Long? = null
    private var lastSeekRequestTimeMs: Long = 0L
    private var isUserScrubbing: Boolean = false
    private var wantPlaying: Boolean = false

    private val isHighSpeedVisualScan: Boolean
        get() = _scanSpeed.value > MAX_AUDIO_SYNC_SPEED

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (_hasAudioSource.value && !isHighSpeedVisualScan) {
                    if (isPlaying) {
                        _isPlaying.value = true
                        if (tickerJob?.isActive != true) {
                            startTicker()
                        }
                    } else if (!exoPlayer.playWhenReady || exoPlayer.playbackState == Player.STATE_ENDED) {
                        // Do NOT kill playback/ticker during temporary STATE_BUFFERING from a seek!
                        wantPlaying = false
                        _isPlaying.value = false
                        stopTicker()
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    if (exoPlayer.duration > 0) {
                        _durationMs.value = exoPlayer.duration
                    }
                    if (wantPlaying && !isHighSpeedVisualScan) {
                        _isPlaying.value = true
                        if (tickerJob?.isActive != true) {
                            startTicker()
                        }
                    }
                } else if (playbackState == Player.STATE_ENDED && !isHighSpeedVisualScan && !isUserScrubbing) {
                    wantPlaying = false
                    _isPlaying.value = false
                    stopTicker()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !isUserScrubbing) {
                    val target = pendingSeekMs
                    val reported = newPosition.positionMs.coerceIn(0L, _durationMs.value)
                    if (target == null || kotlin.math.abs(reported - target) < 600L) {
                        pendingSeekMs = null
                        _positionMs.value = reported
                    }
                }
            }
        })
    }

    fun loadAudio(pathOrUri: String?, fallbackDurationMs: Long) {
        stopTicker()
        wantPlaying = false
        isUserScrubbing = false
        pendingSeekMs = null
        _isPlaying.value = false
        _positionMs.value = 0L
        _durationMs.value = fallbackDurationMs.coerceAtLeast(1000L)

        if (pathOrUri.isNullOrBlank()) {
            _hasAudioSource.value = false
            exoPlayer.clearMediaItems()
            return
        }

        val uri = if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")) {
            Uri.parse(pathOrUri)
        } else {
            Uri.fromFile(File(pathOrUri))
        }
        _hasAudioSource.value = true
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
        applyPlaybackParams()
    }

    fun setDurationFallback(durationMs: Long) {
        if (!_hasAudioSource.value || exoPlayer.duration <= 0) {
            _durationMs.value = durationMs.coerceAtLeast(1000L)
        }
    }

    fun play() {
        wantPlaying = true
        isUserScrubbing = false
        if (_positionMs.value >= _durationMs.value) {
            _positionMs.value = 0L
            if (_hasAudioSource.value) {
                exoPlayer.seekTo(0L)
            }
        }
        if (_hasAudioSource.value && !isHighSpeedVisualScan) {
            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
            }
            applyPlaybackParams()
            exoPlayer.seekTo(_positionMs.value)
            exoPlayer.play()
        } else if (_hasAudioSource.value) {
            // Visual high-speed scan (>2x): pause audio to prevent buffer stutter/phone lag
            exoPlayer.pause()
        }
        _isPlaying.value = true
        startTicker()
    }

    fun pause() {
        wantPlaying = false
        isUserScrubbing = false
        if (_hasAudioSource.value) {
            exoPlayer.pause()
            exoPlayer.seekTo(_positionMs.value)
        }
        _isPlaying.value = false
        stopTicker()
    }

    fun togglePlayPause() {
        if (_isPlaying.value) pause() else play()
    }

    fun seekTo(ms: Long, isScrubbing: Boolean = false) {
        val clamped = ms.coerceIn(0L, _durationMs.value)
        isUserScrubbing = isScrubbing
        _positionMs.value = clamped
        if (_hasAudioSource.value) {
            pendingSeekMs = clamped
            lastSeekRequestTimeMs = System.currentTimeMillis()
            if (!isScrubbing) {
                // Dispatch a single clean ExoPlayer seek on tap/release so scrubbing never stalls the decoder
                exoPlayer.seekTo(clamped)
                if (wantPlaying && !isHighSpeedVisualScan) {
                    if (!exoPlayer.playWhenReady) {
                        exoPlayer.play()
                    }
                    if (tickerJob?.isActive != true) {
                        startTicker()
                    }
                }
            }
        }
    }

    fun finishScrubSeek(ms: Long) {
        seekTo(ms, isScrubbing = false)
    }

    fun setScanSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SCAN_SPEED, MAX_SCAN_SPEED)
        val wasHighSpeed = isHighSpeedVisualScan
        _scanSpeed.value = clamped
        val nowHighSpeed = isHighSpeedVisualScan

        if (_hasAudioSource.value) {
            if (nowHighSpeed) {
                if (_isPlaying.value && !wasHighSpeed) {
                    _positionMs.value = exoPlayer.currentPosition.coerceIn(0L, _durationMs.value)
                }
                exoPlayer.pause()
            } else {
                applyPlaybackParams()
                if (_isPlaying.value && wasHighSpeed) {
                    exoPlayer.seekTo(_positionMs.value)
                    exoPlayer.play()
                }
            }
        }
    }

    fun setTempoAndKey(tempoPct: Int, semitones: Int) {
        val clampedTempo = tempoPct.coerceIn(50, 150)
        keySemitones = semitones.coerceIn(-6, 6)
        _scanSpeed.value = clampedTempo / 100f
        applyPlaybackParams()
    }

    private fun applyPlaybackParams() {
        val speed = _scanSpeed.value.coerceIn(MIN_SCAN_SPEED, MAX_AUDIO_SYNC_SPEED)
        val pitch = 2.0.pow(keySemitones / 12.0).toFloat()
        exoPlayer.playbackParameters = PlaybackParameters(speed, pitch)
    }

    private fun startTicker() {
        stopTicker()
        tickerJob = scope.launch(Dispatchers.Main) {
            var lastNs = System.nanoTime()
            var fractionalMs = 0.0
            while (isActive && (_isPlaying.value || wantPlaying)) {
                val nowNs = System.nanoTime()
                val elapsedMs = ((nowNs - lastNs) / 1_000_000.0).coerceIn(0.0, 250.0)
                lastNs = nowNs

                if (isUserScrubbing) {
                    // Preserve smooth scrub preview position while user is dragging
                    fractionalMs = 0.0
                } else if (_hasAudioSource.value && !isHighSpeedVisualScan) {
                    val pSeek = pendingSeekMs
                    if (pSeek != null) {
                        val elapsed = System.currentTimeMillis() - lastSeekRequestTimeMs
                        val exoPos = exoPlayer.currentPosition.coerceIn(0L, _durationMs.value)
                        val isReady = exoPlayer.playbackState == Player.STATE_READY
                        if ((isReady && kotlin.math.abs(exoPos - pSeek) < 150L) || (isReady && elapsed > 900L)) {
                            pendingSeekMs = null
                            _positionMs.value = exoPos
                        } else {
                            _positionMs.value = pSeek
                        }
                    } else if (exoPlayer.playbackState == Player.STATE_READY) {
                        _positionMs.value = exoPlayer.currentPosition.coerceIn(0L, _durationMs.value)
                    }
                    fractionalMs = 0.0
                } else {
                    fractionalMs += elapsedMs * _scanSpeed.value.toDouble()
                    val wholeDelta = fractionalMs.toLong()
                    if (wholeDelta > 0L) {
                        fractionalMs -= wholeDelta.toDouble()
                        val next = _positionMs.value + wholeDelta
                        if (next >= _durationMs.value) {
                            _positionMs.value = _durationMs.value
                            wantPlaying = false
                            _isPlaying.value = false
                            if (_hasAudioSource.value) {
                                exoPlayer.seekTo(_durationMs.value)
                            }
                        } else {
                            _positionMs.value = next
                        }
                    }
                }
                delay(16L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    fun release() {
        stopTicker()
        exoPlayer.release()
    }

    companion object {
        const val MIN_SCAN_SPEED = 0.25f
        const val MAX_AUDIO_SYNC_SPEED = 2.0f
        const val MAX_SCAN_SPEED = 20.0f
    }
}
