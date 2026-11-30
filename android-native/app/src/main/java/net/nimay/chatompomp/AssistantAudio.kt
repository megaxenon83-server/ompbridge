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

    /**
     * Testinngang for hele tale-sloyfen: naar denne er satt og filen finnes,
     * leser mikrofonen filen i stedet for ekte lyd. Settes bare av debug-bygget
     * naar testfilen er lagt inn paa enheten.
     */
    @Volatile var testWav: java.io.File? = null

    /** Leser en 16-bits WAV og gir samplingsfrekvens og samplene som ShortArray. */
    internal fun readWav(file: java.io.File): Pair<Int, ShortArray>? {
        return try {
            val bytes = file.readBytes()
            if (bytes.size < 44) return null
            var pos = 12
            var rate = 16000
            var bits = 16
            var dataStart = -1
            var dataSize = 0
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = (bytes[pos + 4].toInt() and 0xff) or ((bytes[pos + 5].toInt() and 0xff) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xff) shl 16) or ((bytes[pos + 7].toInt() and 0xff) shl 24)
                if (id == "fmt ") {
                    rate = (bytes[pos + 12].toInt() and 0xff) or ((bytes[pos + 13].toInt() and 0xff) shl 8) or
                        ((bytes[pos + 14].toInt() and 0xff) shl 16) or ((bytes[pos + 15].toInt() and 0xff) shl 24)
                    bits = (bytes[pos + 22].toInt() and 0xff) or ((bytes[pos + 23].toInt() and 0xff) shl 8)
                } else if (id == "data") {
                    dataStart = pos + 8
                    dataSize = minOf(size, bytes.size - dataStart)
                    break
                }
                pos += 8 + size + (size and 1)
            }
            if (dataStart < 0 || bits != 16) return null
            val count = dataSize / 2
            val samples = ShortArray(count)
            for (i in 0 until count) {
                val lo = bytes[dataStart + i * 2].toInt() and 0xff
                val hi = bytes[dataStart + i * 2 + 1].toInt()
                samples[i] = ((hi shl 8) or lo).toShort()
            }
            rate to samples
        } catch (_: Exception) {
            null
        }
    }

    /** Enkel nedskalering til 16 kHz - godt nok for talegjenkjenning i test. */
    internal fun resampleTo16k(samples: ShortArray, rate: Int): ShortArray {
        if (rate <= 0 || rate == TARGET_RATE) return samples
        val ratio = rate.toDouble() / TARGET_RATE
        val outSize = (samples.size / ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(outSize)
        for (i in 0 until outSize) {
            val start = (i * ratio).toInt()
            val end = minOf(samples.size, ((i + 1) * ratio).toInt().coerceAtLeast(start + 1))
            var sum = 0L
            for (j in start until end) sum += samples[j]
            out[i] = (sum / (end - start).coerceAtLeast(1)).toShort()
        }
        return out
    }

    class Mic {
        private var record: AudioRecord? = null
        private var worker: Thread? = null
        private val raw = ByteArrayOutputStream()
        private val lock = Any()
        @Volatile var level: Float = 0f
            private set
        @Volatile private var running = false

        /**
         * Testinngang: hvis denne filen finnes, leses den som om den kom fra
         * mikrofonen. Brukes for aa teste hele tale-sloyfen uten aa snakke.
         * Filen finnes aldri i en vanlig installasjon.
         */
        val testWav: java.io.File? get() = AssistantAudio.testWav

        val isRunning: Boolean get() = running

        fun start(): Boolean {
            if (running) return true
            raw.reset()
            val testFile = testWav?.takeIf { it.exists() }
            if (testFile != null) {
                val (rate, samples) = readWav(testFile) ?: return false
                if (samples.isEmpty()) return false
                val pcm16 = resampleTo16k(samples, rate)
                running = true
                worker = Thread {
                    val chunk = 1600 // 100 ms ved 16 kHz
                    var offset = 0
                    while (running && offset < pcm16.size) {
                        val size = minOf(chunk, pcm16.size - offset)
                        val buffer = ByteArray(size * 2)
                        var sum = 0.0
                        for (i in 0 until size) {
                            val value = pcm16[offset + i].toInt()
                            buffer[i * 2] = (value and 0xff).toByte()
                            buffer[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
                            val v = value / 32768.0
                            sum += v * v
                        }
                        synchronized(lock) { raw.write(buffer, 0, buffer.size) }
                        level = minOf(1f, (sqrt(sum / size) * 6.0).toFloat())
                        offset += size
                        Thread.sleep(100)
                    }
                    level = 0f
                }.apply { isDaemon = true; start() }
                return true
            }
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
        val pcm = pcmOf(wav) ?: run {
            android.util.Log.w("NimayAudio", "fant ingen data-chunk i WAV")
            onDone(); return
        }
        val rate = rateOf(wav) ?: TARGET_RATE
        android.util.Log.i("NimayAudio", "spiller " + pcm.size + " byte ved " + rate + " Hz")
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
                android.util.Log.i("NimayAudio", "track state=" + player.state + " buffer=" + size)
                player.play()
                var offset = 0
                val chunk = 4096
                while (playing && offset < pcm.size) {
                    val written = player.write(pcm, offset, minOf(chunk, pcm.size - offset))
                    if (written <= 0) {
                        android.util.Log.e("NimayAudio", "write returnerte " + written)
                        break
                    }
                    offset += written
                }
                android.util.Log.i("NimayAudio", "skrev " + offset + " av " + pcm.size + " byte")
                // AudioTrack godtar alle dataene umiddelbart. Uten denne ventingen
                // trodde appen at hun var ferdig mens lyden fortsatt laa i bufferen,
                // og neste avspilling stoppet den for den ble hoert.
                val frames = pcm.size / 2
                val frist = System.currentTimeMillis() + (frames * 1000L / rate) + 4000
                while (playing && player.playbackHeadPosition < frames &&
                    System.currentTimeMillis() < frist) {
                    Thread.sleep(25)
                }
                android.util.Log.i("NimayAudio", "spilt " + player.playbackHeadPosition + " av " + frames + " frames")
                try { player.stop() } catch (_: Exception) {}
            } catch (e: Exception) {
                android.util.Log.e("NimayAudio", "avspilling feilet: " + e)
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
