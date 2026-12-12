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
 * tempo (50%..150%), and silent clock fallback when editing standalone .cdg without audio.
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

    private var tempoPercent: Int = 100
    private var keySemitones: Int = 0
    private var tickerJob: Job? = null

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (_hasAudioSource.value) {
                    _isPlaying.value = isPlaying
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && exoPlayer.duration > 0) {
                    _durationMs.value = exoPlayer.duration
                } else if (playbackState == Player.STATE_ENDED) {
                    _isPlaying.value = false
                }
            }
        })
    }

    fun loadAudio(pathOrUri: String?, fallbackDurationMs: Long) {
        stopTicker()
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
        if (_hasAudioSource.value) {
            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
            }
            exoPlayer.play()
            _isPlaying.value = true
        } else {
            if (_positionMs.value >= _durationMs.value) {
                _positionMs.value = 0L
            }
            _isPlaying.value = true
        }
        startTicker()
    }

    fun pause() {
        if (_hasAudioSource.value) {
            exoPlayer.pause()
        }
        _isPlaying.value = false
        stopTicker()
    }

    fun togglePlayPause() {
        if (_isPlaying.value) pause() else play()
    }

    fun seekTo(ms: Long) {
        val clamped = ms.coerceIn(0L, _durationMs.value)
        _positionMs.value = clamped
        if (_hasAudioSource.value) {
            exoPlayer.seekTo(clamped)
        }
    }

    fun setTempoAndKey(tempoPct: Int, semitones: Int) {
        tempoPercent = tempoPct.coerceIn(50, 150)
        keySemitones = semitones.coerceIn(-6, 6)
        applyPlaybackParams()
    }

    private fun applyPlaybackParams() {
        val speed = tempoPercent / 100f
        val pitch = 2.0.pow(keySemitones / 12.0).toFloat()
        exoPlayer.playbackParameters = PlaybackParameters(speed, pitch)
    }

    private fun startTicker() {
        stopTicker()
        tickerJob = scope.launch(Dispatchers.Main) {
            var lastTick = System.currentTimeMillis()
            while (isActive && _isPlaying.value) {
                if (_hasAudioSource.value) {
                    _positionMs.value = exoPlayer.currentPosition.coerceIn(0L, _durationMs.value)
                } else {
                    val now = System.currentTimeMillis()
                    val delta = ((now - lastTick) * (tempoPercent / 100f)).toLong()
                    lastTick = now
                    val next = _positionMs.value + delta
                    if (next >= _durationMs.value) {
                        _positionMs.value = _durationMs.value
                        _isPlaying.value = false
                    } else {
                        _positionMs.value = next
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
}
