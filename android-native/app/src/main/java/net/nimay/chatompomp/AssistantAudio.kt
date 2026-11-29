package net.nimay.chatompomp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * Mikrofon og hoyttaler for assistenten paa Android.
 *
 * Samme avtale som desktop: 16 kHz mono 16-bit WAV ut til Nimay, WAV tilbake.
 * Opptaket bruker VOICE_RECOGNITION (mindre stoy), med MIC som reserve - emulator
 * og enkelte telefoner stotter ikke den forste.
 */
object AssistantAudio {
    const val TARGET_RATE = 16000

    class Mic {
        private var record: AudioRecord? = null
        private var worker: Thread? = null
        private val raw = ByteArrayOutputStream()
        private val lock = Any()
        @Volatile var level: Float = 0f
            private set
        @Volatile private var running = false

        val isRunning: Boolean get() = running

        fun start(): Boolean {
            if (running) return true
            raw.reset()
            val minBuffer = AudioRecord.getMinBufferSize(
                TARGET_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return false
            val bufferBytes = maxOf(minBuffer, TARGET_RATE) // minst en halv sekund
            var rec: AudioRecord? = null
            for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                val candidate = try {
                    AudioRecord(
                        source, TARGET_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufferBytes * 2,
                    )
                } catch (_: Exception) {
                    null
                }
                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                    rec = candidate
                    break
                }
                candidate?.release()
            }
            val mic = rec ?: return false
            try {
                mic.startRecording()
            } catch (_: Exception) {
                mic.release()
                return false
            }
            record = mic
            running = true
            worker = Thread {
                val buffer = ByteArray(maxOf(minBuffer, 3200))
                while (running) {
                    val read = try { mic.read(buffer, 0, buffer.size) } catch (_: Exception) { -1 }
                    if (read <= 0) {
                        Thread.sleep(10)
                        continue
                    }
                    synchronized(lock) { raw.write(buffer, 0, read) }
                    var sum = 0.0
                    var i = 0
                    while (i + 1 < read) {
                        val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)).toShort().toInt()
                        val v = sample / 32768.0
                        sum += v * v
                        i += 2
                    }
                    level = minOf(1f, (sqrt(sum / (read / 2).coerceAtLeast(1)) * 6.0).toFloat())
                }
            }.apply { isDaemon = true; start() }
            return true
        }

        /** Stopper og returnerer en komplett 16 kHz WAV. */
        fun stop(): ByteArray {
            running = false
            worker?.join(300)
            worker = null
            record?.let {
                try { it.stop() } catch (_: Exception) {}
                it.release()
            }
            record = null
            level = 0f
            return wav(synchronized(lock) { raw.toByteArray() }, TARGET_RATE)
        }

        /** WAV med det som er tatt opp saa langt, uten aa stoppe opptaket. */
        fun snapshotWav(): ByteArray = wav(synchronized(lock) { raw.toByteArray() }, TARGET_RATE)

        fun cancel() {
            stop()
            raw.reset()
        }
    }

    // ------------------------------------------------------------ avspilling

    private var track: AudioTrack? = null
    @Volatile private var playing = false

    val isPlaying: Boolean get() = playing

    /** Spiller en 16-bit WAV. onDone kalles naar den er ferdig eller stoppet. */
    fun play(wav: ByteArray, onDone: () -> Unit = {}) {
        stopPlayback()
        val pcm = pcmOf(wav) ?: run { onDone(); return }
        val rate = rateOf(wav) ?: TARGET_RATE
        playing = true
        Thread {
            var player: AudioTrack? = null
            try {
                val size = maxOf(pcm.size, AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
                player = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(size)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = player
                player.play()
                var offset = 0
                val chunk = 4096
                while (playing && offset < pcm.size) {
                    val written = player.write(pcm, offset, minOf(chunk, pcm.size - offset))
                    if (written <= 0) break
                    offset += written
                }
                try { player.stop() } catch (_: Exception) {}
            } catch (_: Exception) {
                // enheten var opptatt - hun tier heller enn aa krasje
            } finally {
                try { player?.release() } catch (_: Exception) {}
                track = null
                playing = false
                onDone()
            }
        }.apply { isDaemon = true; start() }
    }

    fun stopPlayback() {
        playing = false
        track?.let {
            try { it.pause() } catch (_: Exception) {}
            try { it.flush() } catch (_: Exception) {}
        }
        track = null
    }

    // ------------------------------------------------------------------- WAV

    fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun i32(v: Int) = out.write(
            byteArrayOf(
                (v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(),
                ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte(),
            ),
        )
        fun i16(v: Int) = out.write(byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte()))
        ascii("RIFF"); i32(36 + pcm.size); ascii("WAVE")
        ascii("fmt "); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        ascii("data"); i32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }

    private fun rateOf(wav: ByteArray): Int? {
        if (wav.size <= 28) return null
        return (wav[24].toInt() and 0xff) or ((wav[25].toInt() and 0xff) shl 8) or
            ((wav[26].toInt() and 0xff) shl 16) or ((wav[27].toInt() and 0xff) shl 24)
    }

    private fun pcmOf(wav: ByteArray): ByteArray? {
        if (wav.size < 44) return null
        // finn «data»-chunken i stedet for aa anta 44 byte header
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = (wav[i + 4].toInt() and 0xff) or ((wav[i + 5].toInt() and 0xff) shl 8) or
                ((wav[i + 6].toInt() and 0xff) shl 16) or ((wav[i + 7].toInt() and 0xff) shl 24)
            if (id == "data") {
                val start = i + 8
                val end = minOf(wav.size, start + size)
                return wav.copyOfRange(start, end)
            }
            i += 8 + size + (size and 1)
        }
        return null
    }
}
