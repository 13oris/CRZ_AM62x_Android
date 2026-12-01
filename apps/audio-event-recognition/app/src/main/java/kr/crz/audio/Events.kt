package kr.crz.audio

import com.google.gson.JsonObject
import java.util.Locale

data class Detection(val watched: Watched, val score: Float)

interface DetectionPolicy {
    fun observe(scores: FloatArray, sampleMs: Long): Detection?
    fun discontinuity()
}

data class EpisodeRules(val onsetFrames: Int = 1, val releaseFrames: Int = 2) {
    init {
        require(onsetFrames > 0 && releaseFrames > 0)
    }
}

class EpisodeDetector(
    private val watched: List<Watched>,
    private val cooldownMs: Long,
    private val rules: EpisodeRules = EpisodeRules(),
) : DetectionPolicy {
    private val lastFired = mutableMapOf<Int, Long>()
    private var active = false
    private var onset = 0
    private var release = 0

    override fun observe(scores: FloatArray, sampleMs: Long): Detection? {
        val above = watched.filter { scores[it.index] >= it.threshold }
        if (active) {
            release = if (above.isEmpty()) release + 1 else 0
            if (release >= rules.releaseFrames) discontinuity()
            return null
        }
        onset = if (above.isEmpty()) 0 else onset + 1
        if (onset < rules.onsetFrames) return null
        active = true
        val chosen = above.filter {
            val last = lastFired[it.index]
            last == null || sampleMs - last >= cooldownMs
        }.maxByOrNull { scores[it.index] } ?: return null
        // Linux also applies cooldown to the aliases heard in the firing frame.
        above.forEach { lastFired[it.index] = sampleMs }
        return Detection(chosen, scores[chosen.index])
    }

    override fun discontinuity() {
        active = false
        onset = 0
        release = 0
    }
}

data class Event(val device: String, val id: Long, val detection: Detection, val unixSec: Long, val source: String = "") {
    fun json(): String = JsonObject().apply {
        addProperty("device", device)
        addProperty("event_id", id)
        addProperty("class", detection.watched.name)
        addProperty("score", String.format(Locale.ROOT, "%.3f", detection.score).toDouble())
        addProperty("threshold", String.format(Locale.ROOT, "%.3g", detection.watched.threshold).toDouble())
        addProperty("time", unixSec)
    }.toString()
}

class AlertHistory(private val dismissMs: Long) {
    private val events = ArrayDeque<Event>(4)
    private var open: Event? = null
    private var deadline = Long.MAX_VALUE

    fun accept(event: Event, monoMs: Long) {
        if (events.size == 4) events.removeLast()
        events.addFirst(event)
        open = event
        deadline = if (dismissMs == 0L) Long.MAX_VALUE else monoMs + dismissMs
    }

    fun current(monoMs: Long): Event? {
        if (monoMs >= deadline) close()
        return open
    }

    fun close() { open = null }
    fun recent(): List<Event> = events.toList()
}

data class ScoredClass(val index: Int, val name: String, val score: Float)

fun topClasses(scores: FloatArray, labels: List<String>): List<ScoredClass> {
    val best = ArrayList<Int>(5)
    scores.indices.forEach { index ->
        val slot = best.indexOfFirst { scores[index] > scores[it] }
        if (slot >= 0) best.add(slot, index)
        else if (best.size < 5) best.add(index)
        if (best.size > 5) best.removeAt(5)
    }
    return best.map { ScoredClass(it, labels[it], scores[it]) }
}
