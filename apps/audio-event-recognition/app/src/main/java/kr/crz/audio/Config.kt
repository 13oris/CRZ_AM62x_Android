package kr.crz.audio

import java.io.Reader

const val CLASS_COUNT = 521
const val SAMPLE_RATE = 16_000
const val FRAME_SAMPLES = 15_600
const val HOP_SAMPLES = 7_680
const val HOP_MS = 480L

data class Watched(val index: Int, val threshold: Float, val name: String)

data class Config(
    val board: String,
    val mic: String,
    val modelPath: String,
    val classMapPath: String,
    val threads: Int,
    val cooldownMs: Long,
    val watched: List<Watched>,
    val dismissMs: Long,
    val brokerPort: Int,
    val topic: String,
    val simulationPublish: Boolean,
) {
    companion object {
        fun read(source: Reader): Config {
            val sections = mutableMapOf<String, LinkedHashMap<String, String>>()
            var section = ""
            source.buffered().useLines { lines ->
                lines.forEachIndexed { index, raw ->
                    val line = raw.removePrefix("\uFEFF").trim()
                    if (line.isEmpty() || line.startsWith(';') || line.startsWith('#')) return@forEachIndexed
                    if (line.startsWith('[') && line.contains(']')) {
                        section = line.substring(1, line.indexOf(']')).trim()
                    } else {
                        val split = line.indexOf('=')
                        require(split > 0 && section.isNotEmpty()) { "config.ini ${index + 1}행: INI 구문 오류" }
                        sections.getOrPut(section) { linkedMapOf() }[line.take(split).trim()] =
                            line.substring(split + 1).trim()
                    }
                }
            }
            fun value(s: String, k: String, default: String) = sections[s]?.get(k) ?: default
            fun int(s: String, k: String, default: Int, range: IntRange): Int {
                val result = value(s, k, default.toString()).toIntOrNull()
                require(result != null && result in range) { "config.ini [$s] $k: 허용 범위 $range" }
                return result
            }
            val watched = linkedMapOf<Int, Watched>()
            for ((key, entry) in sections["watched_classes"].orEmpty()) {
                val index = key.toIntOrNull()
                val cut = entry.indexOf(',')
                val threshold = entry.take(cut.coerceAtLeast(0)).trim().toFloatOrNull()
                val name = entry.substring(cut + 1).trim()
                require(index != null && index in 0 until CLASS_COUNT && cut > 0 &&
                    threshold != null && threshold in 0f..1f && name.isNotBlank()) {
                    "config.ini [watched_classes] $key: 인덱스, 임계값 또는 이름 오류"
                }
                watched[index] = Watched(index, threshold, name)
            }
            val topic = value("mqtt", "topic", "audio-event")
            require(topic.isNotBlank() && topic.none { it in "\u0000+#" } &&
                topic.toByteArray(Charsets.UTF_8).size <= 65535) { "config.ini [mqtt] topic 오류" }
            return Config(
                value("board", "name", "CRZ AM62x"),
                value("audio_input", "mic_name", "USB"),
                value("inference", "model_path", "/opt/audio-event/yamnet.tflite"),
                value("display", "class_map_path", "/opt/audio-event/yamnet_class_map.csv"),
                int("inference", "num_threads", 1, 1..64),
                int("detector", "cooldown_sec", 5, 0..86400) * 1000L,
                watched.values.toList(),
                int("display", "alert_dismiss_sec", 60, 0..86400) * 1000L,
                int("mqtt", "broker_port", 1883, 1..65535),
                topic,
                int("mqtt", "simulation_publish", 0, 0..1) == 1,
            )
        }
    }
}

fun importedName(path: String): String {
    val name = path.substringAfterLast('/')
    require(name !in setOf("", ".", "..") && '/' !in name && '\\' !in name) { "파일 경로 오류: $path" }
    return if (name == "yamnet.tflite") "YAMNet.tflite" else name
}
