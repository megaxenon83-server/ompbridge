package net.nimay.chatompomp.desktop

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.sqrt

/**
 * Mikrofon og hoyttaler for assistenten.
 *
 * Nimay vil ha 16 kHz mono 16-bit WAV inn, og sender WAV tilbake. Lydkortet vil
 * ofte ha 44,1 eller 48 kHz, saa opptaket samples ned foer det sendes.
 */
object AssistantAudio {
    const val TARGET_RATE = 16000

    // ---------------------------------------------------------------- opptak

    class Mic {
        private var line: TargetDataLine? = null
        private var sourceRate = TARGET_RATE
        private val raw = ByteArrayOutputStream()
        private val lock = Any()
        @Volatile private var running = false
        private var worker: Thread? = null

        /** Nivaa 0..1 for bolgen i komponisten. */
        @Volatile var level: Float = 0f
            private set

        val isRunning: Boolean get() = running

        fun start(): Boolean {
            if (running) return true
            raw.reset()
            val rates = intArrayOf(TARGET_RATE, 48000, 44100)
            var opened: TargetDataLine? = null
            var used = TARGET_RATE
            for (rate in rates) {
                try {
                    val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
                    val info = DataLine.Info(TargetDataLine::class.java, format)
                    if (!AudioSystem.isLineSupported(info)) continue
                    val candidate = AudioSystem.getLine(info) as TargetDataLine
                    candidate.open(format)
                    candidate.start()
                    opened = candidate
                    used = rate
                    break
                } catch (_: Exception) {
                    // proev neste frekvens
                }
            }
            val mic = opened ?: return false
            line = mic
            sourceRate = used
            running = true
            worker = Thread {
                val buffer = ByteArray(3200)
                while (running) {
                    val read = try { mic.read(buffer, 0, buffer.size) } catch (_: Exception) { -1 }
                    if (read <= 0) { Thread.sleep(10); continue }
                    synchronized(lock) { raw.write(buffer, 0, read) }
                    var sum = 0.0
                    var i = 0
                    while (i + 1 < read) {
                        val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)).toShort().toInt()
                        sum += (sample / 32768.0) * (sample / 32768.0)
                        i += 2
                    }
                    val rms = sqrt(sum / (read / 2).coerceAtLeast(1))
                    level = minOf(1f, (rms * 6.0).toFloat())
                }
            }.apply { isDaemon = true; start() }
            return true
        }

        /** Stopper og returnerer en komplett 16 kHz WAV. */
        fun stop(): ByteArray {
            running = false
            worker?.join(300)
            worker = null
            line?.let {
                try { it.stop() } catch (_: Exception) {}
                try { it.close() } catch (_: Exception) {}
            }
            line = null
            level = 0f
            val pcm = synchronized(lock) { raw.toByteArray() }
            val downsample = sourceRate / TARGET_RATE
            val converted = if (downsample <= 1) pcm else averageDown(pcm, downsample)
            return wav(converted, TARGET_RATE)
        }

        /** WAV med det som er tatt opp saa langt - uten aa stoppe opptaket. */
        fun snapshotWav(): ByteArray {
            val pcm = synchronized(lock) { raw.toByteArray() }
            val downsample = sourceRate / TARGET_RATE
            val converted = if (downsample <= 1) pcm else averageDown(pcm, downsample)
            return wav(converted, TARGET_RATE)
        }

        fun cancel() {
            stop()
            raw.reset()
        }
    }

    private fun averageDown(pcm: ByteArray, factor: Int): ByteArray {
        if (factor <= 1) return pcm
        val frames = pcm.size / 2
        val outFrames = frames / factor
        val out = ByteArray(outFrames * 2)
        var o = 0
        for (f in 0 until outFrames) {
            var sum = 0
            for (k in 0 until factor) {
                val idx = (f * factor + k) * 2
                if (idx + 1 >= pcm.size) break
                sum += ((pcm[idx + 1].toInt() shl 8) or (pcm[idx].toInt() and 0xff)).toShort().toInt()
            }
            val v = (sum / factor).coerceIn(-32768, 32767)
            out[o++] = (v and 0xff).toByte()
            out[o++] = ((v shr 8) and 0xff).toByte()
        }
        return out
    }

    // ------------------------------------------------------------ avspilling

    private var playerLine: SourceDataLine? = null
    private var playerThread: Thread? = null
    @Volatile private var playing = false

    val isPlaying: Boolean get() = playing

    /** Spiller en WAV. onDone kalles naar den er ferdig eller stoppet. */
    fun play(wav: ByteArray, onDone: () -> Unit = {}) {
        stopPlayback()
        playing = true
        playerThread = Thread {
            try {
                AudioSystem.getAudioInputStream(ByteArrayInputStream(wav)).use { stream ->
                    val format = stream.format
                    val info = DataLine.Info(SourceDataLine::class.java, format)
                    if (!AudioSystem.isLineSupported(info)) return@use
                    val line = AudioSystem.getLine(info) as SourceDataLine
                    line.open(format)
                    line.start()
                    playerLine = line
                    val buffer = ByteArray(8192)
                    while (playing) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        line.write(buffer, 0, read)
                    }
                    try { line.drain() } catch (_: Exception) {}
                    try { line.stop(); line.close() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                // enheten kan vaere opptatt; da tier hun heller enn aa krasje
            } finally {
                playing = false
                playerLine = null
                onDone()
            }
        }.apply { isDaemon = true; start() }
    }

    fun stopPlayback() {
        playing = false
        playerLine?.let {
            try { it.stop() } catch (_: Exception) {}
            try { it.flush() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        playerLine = null
        playerThread = null
    }

    // ------------------------------------------------------------------- WAV

    fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun i32(v: Int) = out.write(byteArrayOf(
            (v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(),
            ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte()))
        fun i16(v: Int) = out.write(byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte()))
        ascii("RIFF"); i32(36 + pcm.size); ascii("WAVE")
        ascii("fmt "); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        ascii("data"); i32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
