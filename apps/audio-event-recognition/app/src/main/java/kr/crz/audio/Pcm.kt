package kr.crz.audio

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.*

/** Streaming windowed-sinc resampler with the Linux filter's delay and phase convention. */
class PcmFramer(rate: Int, private val channels: Int, private val emit: (FloatArray, Float) -> Unit) {
    private val gcd = gcd(rate, SAMPLE_RATE)
    private val up = SAMPLE_RATE / gcd
    private val down = rate / gcd
    private val fc = 0.5 * 0.92 / max(up, down)
    private val taps = ceil(32.0 / (2 * fc) / up).toInt() + 1
    private val length = taps * up
    private val center = (length - 1) / 2.0
    private val kernel = FloatArray(length)
    private val ring = FloatArray(taps * 2)
    private val window = FloatArray(FRAME_SAMPLES)
    private var position = center.toLong()
    private var inputIndex = 0L
    private var count = 0

    init {
        require(rate in 8000..192000 && channels in 1..2)
        val divisor = i0(8.0)
        for (p in 0 until up) for (k in 0 until taps) {
            val t = p + k * up - center
            val x = 2 * t / (length - 1)
            val h = if (t == 0.0) 2 * fc else sin(2 * PI * fc * t) / (PI * t)
            kernel[p * taps + taps - 1 - k] = (h * i0(8 * sqrt(1 - x * x)) * up / divisor).toFloat()
        }
    }

    fun push(pcm: ShortArray, size: Int) {
        require(size % channels == 0)
        var offset = 0
        while (offset < size) {
            var sum = 0
            repeat(channels) { sum += pcm[offset++].toInt() }
            ring[(inputIndex % ring.size).toInt()] = sum / (32768f * channels)
            while (position / up == inputIndex) {
                val phase = (position % up).toInt() * taps
                val start = max(0L, inputIndex - taps + 1)
                var idx = (start % ring.size).toInt()
                var acc = 0f
                for (k in (start - inputIndex + taps - 1).toInt() until taps) {
                    acc += kernel[phase + k] * ring[idx]
                    idx++
                    if (idx == ring.size) idx = 0
                }
                append(acc)
                position += down
            }
            inputIndex++
        }
    }

    private fun append(sample: Float) {
        window[count++] = sample
        if (count == FRAME_SAMPLES) {
            var sum = 0.0
            for (value in window) sum += value.toDouble() * value
            val db = max(-120.0, 10 * log10(sum / count + 1e-30)).toFloat()
            emit(window.copyOf(), db)
            window.copyInto(window, 0, HOP_SAMPLES)
            count -= HOP_SAMPLES
        }
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    private fun i0(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        for (k in 1 until 50) {
            val y = x / (2 * k)
            term *= y * y
            sum += term
            if (term < sum * 1e-12) break
        }
        return sum
    }
}

class WavReader(source: InputStream) {
    private val input = DataInputStream(source.buffered())
    private var remaining = 0L
    val rate: Int
    val channels: Int

    init {
        require(tag() == "RIFF") { "RIFF WAV 파일이 필요합니다" }
        var left = u32()
        require(tag() == "WAVE" && left >= 4) { "WAVE 헤더 오류" }
        left -= 4
        var sampleRate = 0
        var channelCount = 0
        while (true) {
            require(left >= 8) { "WAV data 청크가 없습니다" }
            val type = tag()
            val length = u32()
            val padded = length + (length % 2)
            require(padded <= left - 8) { "WAV 청크 길이 오류" }
            left -= 8 + padded
            if (type == "data") {
                require(channelCount in 1..2 && length % (channelCount * 2) == 0L) {
                    "WAV fmt/data 순서 또는 PCM 크기 오류"
                }
                remaining = length
                break
            }
            if (type == "fmt ") {
                require(length >= 16 && u16() == 1) { "PCM16 WAV가 필요합니다" }
                channelCount = u16()
                sampleRate = u32().toInt()
                val byteRate = u32()
                val alignment = u16()
                val bits = u16()
                require(channelCount in 1..2 && sampleRate in 8000..192000 && bits == 16 &&
                    alignment == channelCount * 2 && byteRate == sampleRate.toLong() * alignment) {
                    "PCM16 모노/스테레오 WAV (8–192 kHz)가 필요합니다"
                }
                skip(padded - 16)
            } else {
                skip(padded)
            }
        }
        rate = sampleRate
        channels = channelCount
    }

    fun read(pcm: ShortArray): Int {
        val size = min(remaining / 2, pcm.size.toLong()).toInt() / channels * channels
        for (i in 0 until size) pcm[i] = u16().toShort()
        remaining -= size * 2L
        return size
    }

    private fun tag(): String = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)
    private fun u16(): Int = java.lang.Short.reverseBytes(input.readShort()).toInt() and 0xffff
    private fun u32(): Long = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
    private fun skip(bytes: Long) {
        var left = bytes
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped == 0L) {
                input.readByte()
                left--
            } else {
                left -= skipped
            }
        }
    }
}
