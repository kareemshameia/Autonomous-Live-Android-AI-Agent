package com.skydroid.agent.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight 16 kHz mono 16-bit PCM microphone streamer using VOICE_COMMUNICATION source.
 * Strictly capture-only: SkyDroid never initializes AudioTrack or plays TTS audio.
 */
class MicAudioStreamer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private val isMuted = AtomicBoolean(false)
    private val isRunning = AtomicBoolean(false)

    fun setMuted(muted: Boolean) {
        isMuted.set(muted)
    }

    fun isMuted(): Boolean = isMuted.get()

    fun isStreaming(): Boolean = isRunning.get()

    @SuppressLint("MissingPermission")
    fun start(
        onChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit = {}
    ): Boolean {
        if (isRunning.get()) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            onError("Microphone buffer initialization failed.")
            return false
        }

        val bufferSize = maxOf(minBuf * 2, CHUNK_BYTES * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: SecurityException) {
            onError("RECORD_AUDIO permission required for voice steering.")
            return false
        } catch (e: Exception) {
            onError("Failed creating AudioRecord: ${e.message}")
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onError("AudioRecord failed to initialize.")
            return false
        }

        audioRecord = recorder
        isRunning.set(true)

        recordJob = scope.launch {
            val readBuffer = ByteArray(CHUNK_BYTES)
            try {
                recorder.startRecording()
                while (isActive && isRunning.get()) {
                    val read = recorder.read(readBuffer, 0, readBuffer.size)
                    if (read > 0 && !isMuted.get()) {
                        val copy = readBuffer.copyOf(read)
                        onChunk(copy)
                    }
                }
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Mic stream error: ${e.message}")
                }
                onError("Voice capture interrupted.")
            } finally {
                releaseRecorder()
            }
        }
        return true
    }

    fun stop() {
        isRunning.set(false)
        recordJob?.cancel()
        recordJob = null
        releaseRecorder()
    }

    @Synchronized
    private fun releaseRecorder() {
        val recorder = audioRecord ?: return
        audioRecord = null
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Exception) {
            // Ignore stop race
        }
        try {
            recorder.release()
        } catch (_: Exception) {
            // Ignore release race
        }
    }

    companion object {
        private const val TAG = "MicAudioStreamer"
        const val SAMPLE_RATE_HZ = 16_000
        // 100 ms of 16 kHz mono 16-bit PCM = 3200 bytes
        private const val CHUNK_BYTES = 3_200
    }
}
