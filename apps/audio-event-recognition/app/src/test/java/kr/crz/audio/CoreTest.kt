package kr.crz.audio

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

class CoreTest {
    private val config = File("src/main/assets/config.ini").reader().use(Config::read)
    private val siren = config.watched.first { it.index == 390 }
    private val police = config.watched.first { it.index == 317 }

    @Test fun readsProvidedConfigAndCommaSeparatedNames() {
        assertEquals("CRZ AM62x (Linux)", config.board)
        assertEquals("USB Audio Device", config.mic)
        assertEquals("YAMNet.tflite", importedName(config.modelPath))
        assertEquals("yamnet_class_map.csv", importedName(config.classMapPath))
        assertEquals(3, config.threads)
        assertEquals(5000L, config.cooldownMs)
        assertEquals(60_000L, config.dismissMs)
        assertEquals(13, config.watched.size)
        assertEquals("Fire engine, fire truck (siren)", config.watched.first { it.index == 319 }.name)
        assertEquals("Smash, crash", config.watched.first { it.index == 463 }.name)
        assertEquals(0.4f, siren.threshold)
        assertEquals(1883, config.brokerPort)
        assertEquals("audio-event", config.topic)
        assertFalse(config.simulationPublish)
    }

    @Test fun invalidThresholdAndIndexAreRejected() {
        for (line in listOf("521=0.5, Bad", "390=NaN, Nope", "390=0.5", "390=0.5, ")) {
            assertThrows(IllegalArgumentException::class.java) {
                Config.read(StringReader("[watched_classes]\n$line"))
            }
        }
    }

    @Test fun sustainedSoundDoesNotRepeatAfterCooldown() {
        val detector = EpisodeDetector(config.watched, config.cooldownMs)
        val frame = frame(0.9f, 0.6f)
        assertEquals(Detection(siren, 0.9f), detector.observe(frame, 0))
        for (i in 1..50) assertNull(detector.observe(frame, i * HOP_MS))
        assertEquals(0.6f, frame[police.index])
    }

    @Test fun releaseAllowsNewEventAndCooldownAppliesToAliases() {
        val detector = EpisodeDetector(config.watched, config.cooldownMs)
        assertEquals(siren, detector.observe(frame(0.9f, 0.7f), 0)?.watched)
        assertNull(detector.observe(frame(), 480))
        assertNull(detector.observe(frame(0.9f, 0.7f), 960)) // One below-threshold frame is not enough.
        assertNull(detector.observe(frame(), 1440))
        assertNull(detector.observe(frame(), 1920))
        assertNull(detector.observe(frame(0f, 0.9f), 2400)) // Alias is cooling down.
        assertNull(detector.observe(frame(0f, 0.9f), 5280))
        detector.observe(frame(), 5760)
        detector.observe(frame(), 6240)
        assertEquals(police, detector.observe(frame(0.41f, 0.87f), 6720)?.watched)
    }

    @Test fun eventJsonPreservesContractAndUtf8() {
        val event = Event("보드 \"A\"", 1, Detection(siren.copy(name = "유리, 파손"), 0.87342f), 1795064602)
        val parsed = JsonParser.parseString(event.json()).asJsonObject
        assertEquals(setOf("device", "event_id", "class", "score", "threshold", "time"), parsed.keySet())
        assertEquals("보드 \"A\"", parsed["device"].asString)
        assertEquals("유리, 파손", parsed["class"].asString)
        assertEquals("1", parsed["event_id"].toString())
        assertEquals("1795064602", parsed["time"].toString())
        assertEquals("0.873", parsed["score"].toString())
        assertEquals("0.4", parsed["threshold"].toString())
    }

    @Test fun simAlertReplacesDeadlineAndHistorySurvivesDismissal() {
        val target = AlertHistory(60_000)
        val detector = EpisodeDetector(config.watched, config.cooldownMs)
        fun trigger(id: Long, whenMs: Long): Event {
            detector.observe(frame(), whenMs - 960)
            detector.observe(frame(), whenMs - 480)
            val result = requireNotNull(detector.observe(frame(0.91f), whenMs))
            return Event(config.board, id, result, 1795064602, "시뮬레이션").also { target.accept(it, whenMs) }
        }
        val first = trigger(1, 960)
        assertEquals(first, target.current(1000))
        val newest = trigger(2, 59000)
        assertEquals(newest, target.current(61000))
        assertNull(target.current(119000))
        val third = trigger(3, 125000)
        target.close()
        assertNull(target.current(125001))
        assertEquals(listOf(third, newest, first), target.recent())
        for (i in 4L..7L) trigger(i, 130000 + i * 6000)
        assertEquals(listOf(7L, 6L, 5L, 4L), target.recent().map { it.id })
    }

    @Test fun pcmResamplingIsIndependentOfInputChunkSize() {
        val pcm = ShortArray(48_000 * 2 * 2) { i -> (sin((i / 2) * 2 * Math.PI / 48) * 16384).toInt().toShort() }
        fun run(chunks: Int): List<Pair<FloatArray, Float>> {
            val out = mutableListOf<Pair<FloatArray, Float>>()
            val framer = PcmFramer(48_000, 2) { samples, db -> out += samples to db }
            for (start in pcm.indices step chunks) {
                val block = pcm.copyOfRange(start, minOf(start + chunks, pcm.size))
                framer.push(block, block.size)
            }
            return out
        }
        val a = run(1920)
        val b = run(4096)
        assertEquals(3, a.size)
        for (i in a.indices) {
            assertArrayEquals(a[i].first, b[i].first, 0f)
            assertTrue(abs(a[i].second + 9.03f) < 0.05f)
        }
    }

    @Test fun wavReaderSkipsOddSizedChunksAndReadsPcm() {
        val bytes = ByteBuffer.allocate(58).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(50).put("WAVE".toByteArray())
        bytes.put("JUNK".toByteArray()).putInt(1).putShort(7)
        bytes.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        bytes.putInt(16000).putInt(32000).putShort(2).putShort(16)
        bytes.put("data".toByteArray()).putInt(4).putShort(123).putShort(-123)
        val wav = WavReader(ByteArrayInputStream(bytes.array()))
        assertEquals(16000, wav.rate)
        assertEquals(1, wav.channels)
        val block = ShortArray(2)
        assertEquals(2, wav.read(block))
        assertArrayEquals(shortArrayOf(123, -123), block)
        assertEquals(0, wav.read(block))
    }

    private fun frame(a: Float = 0f, b: Float = 0f) = FloatArray(CLASS_COUNT).apply {
        this[siren.index] = a
        this[police.index] = b
    }
}
