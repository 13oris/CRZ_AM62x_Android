package kr.crz.audio

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log

private data class PcmFormat(val rate: Int, val channels: Int) {
    val mask get() = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
    override fun toString() = "$rate Hz · ${if (channels == 2) "stereo" else "mono"} · PCM16"
}

class UsbInput(private val manager: AudioManager, private val hint: String) {
    fun run(onRoute: (String, Boolean) -> Unit, emit: (FloatArray, Float) -> Unit) {
        while (!Thread.currentThread().isInterrupted) {
            val devices = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            val matching = devices.filter { hint.isNotBlank() && it.productName.contains(hint, ignoreCase = true) }
            val device = matching.singleOrNull() ?: devices.singleOrNull()
            if (device == null) {
                val reason = if (devices.isEmpty()) "USB 마이크 연결 대기"
                else "USB 마이크 여러 대 · mic_name으로 선택하세요 (${devices.joinToString { it.productName }})"
                onRoute("감지 불가 · $reason", false)
            } else {
                val formats = candidates(device)
                var routed = false
                for (format in formats) {
                    if (Thread.currentThread().isInterrupted) return
                    val record = open(device, format) ?: continue
                    try {
                        if (capture(record, device, onRoute, emit)) {
                            routed = true
                            break
                        }
                    } catch (failure: IllegalStateException) {
                        Log.w(LOG_TAG, "AudioRecord failed for $format", failure)
                    } finally {
                        runCatching { record.stop() }
                        record.release()
                    }
                }
                if (!routed && !Thread.currentThread().isInterrupted) {
                    onRoute("감지 불가 · ${device.productName} USB 라우팅/PCM16 열기 실패", false)
                }
            }
            Thread.sleep(1000)
        }
    }

    private fun candidates(device: AudioDeviceInfo): List<PcmFormat> {
        val rates = listOf(48_000, 44_100, 16_000) + device.sampleRates.filter { it in 8000..192000 }
        return buildList {
            add(PcmFormat(48_000, 2))
            for (rate in rates.distinct()) {
                add(PcmFormat(rate, 1))
                add(PcmFormat(rate, 2))
            }
        }.distinct()
    }

    @SuppressLint("MissingPermission")
    private fun open(device: AudioDeviceInfo, format: PcmFormat): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(format.rate, format.mask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        return try {
            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(AudioFormat.Builder().setChannelMask(format.mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(format.rate).build())
                .setBufferSizeInBytes(maxOf(min * 2, format.rate / 10 * format.channels * 2))
                .build()
            if (record.state == AudioRecord.STATE_INITIALIZED && record.setPreferredDevice(device)) {
                record
            } else {
                record.release()
                null
            }
        } catch (failure: RuntimeException) {
            Log.d(LOG_TAG, "Cannot open $format", failure)
            null
        }
    }

    // A read may be needed to establish a route. Only forward data once both ends of a read
    // see the selected USB route. A new recorder discards any samples from an invalid route.
    private fun capture(
        record: AudioRecord,
        usb: AudioDeviceInfo,
        onRoute: (String, Boolean) -> Unit,
        emit: (FloatArray, Float) -> Unit,
    ): Boolean {
        val channels = record.channelCount
        val rate = record.sampleRate
        val pcm = ShortArray((rate / 50) * channels)
        val format = PcmFormat(rate, channels)
        val framer = PcmFramer(rate, channels, emit)
        var routed = false
        var probeFrames = record.bufferSizeInFrames
        var lastDataAt = SystemClock.elapsedRealtime()
        fun routeIsValid() = record.routedDevice?.id == usb.id &&
            record.activeRecordingConfiguration?.isClientSilenced == false

        try {
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord start 실패" }
            while (!Thread.currentThread().isInterrupted) {
                val before = routeIsValid()
                if (routed && !before) break
                val count = record.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
                val after = routeIsValid()
                if (count < 0 || (routed && !after)) break
                val now = SystemClock.elapsedRealtime()
                if (!before || !after) probeFrames = record.bufferSizeInFrames
                if (before && after && count > 0 && count % channels == 0) {
                    lastDataAt = now
                    if (probeFrames > 0) {
                        probeFrames -= count / channels
                        continue
                    }
                    if (!routed) {
                        val actual = record.activeRecordingConfiguration?.format
                        val hardware = actual?.let {
                            "${it.sampleRate} Hz / ${it.channelCount}ch / encoding ${it.encoding}"
                        } ?: "미확인"
                        routed = true
                        onRoute("녹음 중 · ${usb.productName} #${usb.id} · $format", true)
                        Log.i(LOG_TAG, "USB route verified: ${usb.productName} id=${usb.id}; client=$format; HAL=$hardware")
                    }
                    framer.push(pcm, count)
                } else {
                    if (now - lastDataAt >= 900L) break
                    Thread.sleep(8)
                }
            }
            return routed
        } finally {
            if (routed) onRoute("감지 불가 · USB 라우팅/녹음 중단, 재연결 대기", false)
        }
    }
}
