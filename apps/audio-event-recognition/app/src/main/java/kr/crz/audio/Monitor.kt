package kr.crz.audio

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class Mode { MIC, SIMULATION, WAV }

data class BoardState(
    val config: Config?,
    val input: String,
    val mqtt: String,
    val mode: Mode?,
    val scores: List<ScoredClass>,
    val recent: List<Event>,
    val level: Float?,
    val alert: Event?,
    val detail: String,
)

object Monitor {
    private val gate = Any()
    private val inputWorker = Executors.newSingleThreadExecutor()
    private var config: Config? = null
    private var history = AlertHistory(60_000)
    private var input = "정지 · USB 녹음을 시작할 수 있습니다"
    private var mqtt = "MQTT 정지"
    private var detail = ""
    private var scores = emptyList<ScoredClass>()
    private var level: Float? = null
    private var nextId = 1L
    @android.annotation.SuppressLint("StaticFieldLeak") // Run holds only the application Context.
    private var session: Run? = null

    fun config(context: Context): Config = synchronized(gate) {
        config ?: run {
            val file = File(context.filesDir, "config.ini")
            val source = if (file.isFile) file.reader(Charsets.UTF_8)
                else InputStreamReader(context.assets.open("config.ini"), Charsets.UTF_8)
            val loaded = source.use(Config::read)
            history = AlertHistory(loaded.dismissMs)
            config = loaded
            loaded
        }
    }

    fun error(message: String) = synchronized(gate) { input = message }
    fun dismiss() = synchronized(gate) { history.close() }

    fun snapshot(): BoardState = synchronized(gate) {
        BoardState(config, input, session?.currentMqtt() ?: mqtt, session?.mode, scores, history.recent(), level,
            history.current(SystemClock.elapsedRealtime()), detail)
    }

    fun start(context: Context, mode: Mode, wav: Uri? = null, finished: () -> Unit = {}): Boolean =
        synchronized(gate) {
            if (session != null) return false
            val settings = config(context)
            val run = Run(context.applicationContext, settings, mode)
            session = run
            scores = emptyList()
            level = null
            detail = ""
            history.close()
            input = when (mode) {
                Mode.MIC -> "모델 확인 중 · USB 마이크 준비"
                Mode.WAV -> "WAV · 모델 확인 중"
                Mode.SIMULATION -> "시뮬레이션 · 예시 이벤트를 선택하세요"
            }
            mqtt = when (mode) {
                Mode.MIC -> "MQTT 연결 중"
                Mode.WAV -> "MQTT 비활성 · WAV 비교"
                Mode.SIMULATION -> if (settings.simulationPublish) "MQTT 연결 중 · 시뮬레이션 테스트"
                    else "MQTT 비활성 · 시뮬레이션"
            }
            if (mode == Mode.SIMULATION) {
                run.startPublisher()
                simulationFrame(run, null)
            } else {
                inputWorker.execute {
                    synchronized(gate) {
                        if (session === run) run.worker = Thread.currentThread()
                    }
                    try {
                        if (!run.cancelled) run.execute(wav)
                    } catch (_: InterruptedException) {
                        // The worker is stopped from the Activity or service.
                    } catch (failure: Exception) {
                        Log.e(LOG_TAG, "Input session failed", failure)
                        run.complete("감지 불가 · ${failure.message ?: failure.javaClass.simpleName}")
                    } finally {
                        synchronized(gate) {
                            run.worker = null
                            run.closePublisher()
                            if (session === run) {
                                session = null
                                if (mode == Mode.MIC) mqtt = "MQTT 정지"
                            }
                        }
                        Thread.interrupted()
                        finished()
                    }
                }
            }
            true
        }

    fun stop(mode: Mode) = synchronized(gate) {
        val run = session ?: return
        if (run.mode != mode) return
        run.cancelled = true
        run.worker?.interrupt()
        run.closePublisher()
        session = null
        input = "정지"
        mqtt = "MQTT 정지"
        scores = emptyList()
        level = null
        history.close()
    }

    fun simulate() = synchronized(gate) {
        val run = session?.takeIf { it.mode == Mode.SIMULATION } ?: return
        val watched = run.settings.watched
        if (watched.isEmpty()) {
            input = "시뮬레이션 · 관심 클래스 설정이 비어 있습니다"
            return
        }
        val choice = watched[run.simulationIndex++ % watched.size]
        simulationFrame(run, choice)
    }

    private fun simulationFrame(run: Run, choice: Watched?) {
        val examples = mapOf(0 to "Speech", 132 to "Music", 500 to "Inside, small room",
            398 to "Mechanisms", 494 to "Silence")
        val labels = List(CLASS_COUNT) { index ->
            run.settings.watched.firstOrNull { it.index == index }?.name ?: examples[index] ?: "Class $index"
        }
        val neutral = FloatArray(CLASS_COUNT)
        val now = SystemClock.elapsedRealtime()
        // Each button press simulates a new sound after two quiet frames.
        run.detector.observe(neutral, now)
        run.detector.observe(neutral, now)
        val simulated = neutral.copyOf()
        val watched = run.settings.watched.map { it.index }.toSet()
        examples.keys.filterNot(watched::contains).forEachIndexed { index, id ->
            simulated[id] = 0.25f - index * 0.04f
        }
        choice?.let { simulated[it.index] = maxOf(it.threshold, 0.91f) }
        run.frame(simulated, labels, if (choice == null) -40f else -18f, now)
    }

    private data class AudioFrame(val values: FloatArray, val level: Float, val at: Long, val epoch: Long)

    private class Run(val context: Context, val settings: Config, val mode: Mode) {
        @Volatile var cancelled = false
        var worker: Thread? = null
        var simulationIndex = 0
        val detector: DetectionPolicy = EpisodeDetector(settings.watched, settings.cooldownMs)
        private var publisher: MqttPublisher? = null
        private var routeEpoch = 0L
        private var routeOnline = false
        private val overwritten = AtomicLong()

        fun startPublisher() = synchronized(gate) {
            if (session !== this || publisher != null) return
            if (mode == Mode.MIC || (mode == Mode.SIMULATION && settings.simulationPublish)) {
                publisher = MqttPublisher(settings) { text ->
                    // The MQTT thread only owns connection state. Do not enter gate from its lock.
                    mqttReport = text
                }.also { it.start() }
            }
        }

        @Volatile private var mqttReport: String? = null
        fun currentMqtt() = mqttReport

        fun closePublisher() {
            publisher?.close()
            publisher = null
        }

        fun complete(status: String) = synchronized(gate) {
            if (session === this) {
                input = status
                if (mode == Mode.MIC) {
                    scores = emptyList()
                    level = null
                }
            }
        }

        fun execute(wav: Uri?) {
            Yamnet.open(context, settings).use { model ->
                if (cancelled) return
                if (mode == Mode.WAV) replay(model, requireNotNull(wav)) else listen(model)
            }
        }

        fun frame(
            values: FloatArray, labels: List<String>, db: Float, sampleMs: Long,
            packet: AudioFrame? = null, latencyMs: Long = 0,
        ): Unit = synchronized(gate) {
            if (session !== this || (packet != null && (!routeOnline || routeEpoch != packet.epoch))) return
            if (packet != null) detail = "추론 $latencyMs ms · 큐 드롭 ${overwritten.get()} · 녹음 재시작 ${packet.epoch - 1}"
            scores = topClasses(values, labels)
            level = db
            detector.observe(values, sampleMs)?.let { hit ->
                val source = when (mode) {
                    Mode.SIMULATION -> "시뮬레이션"
                    Mode.WAV -> "WAV 비교"
                    Mode.MIC -> ""
                }
                val event = Event(settings.board, nextId++, hit, System.currentTimeMillis() / 1000, source)
                history.accept(event, SystemClock.elapsedRealtime())
                publisher?.send(event)
                Log.i(LOG_TAG, "Event ${event.id} mode=$mode, ${hit.watched.name}, score=${hit.score}")
            }
        }

        private fun listen(model: Yamnet) {
            startPublisher()
            val queue = ArrayBlockingQueue<AudioFrame>(2)
            val audio = UsbInput(context.getSystemService(AudioManager::class.java), settings.mic)
            val capture = Thread({
                try {
                    audio.run({ status, valid ->
                        synchronized(gate) {
                            if (session === this) {
                                if (valid && !routeOnline) routeEpoch++
                                routeOnline = valid
                                if (!valid) {
                                    queue.clear()
                                    scores = emptyList()
                                    level = null
                                    detector.discontinuity()
                                }
                                if (input != status) Log.i(LOG_TAG, status)
                                input = status
                            }
                        }
                    }, { values, db ->
                        synchronized(gate) {
                            if (session === this && routeOnline) {
                                val packet = AudioFrame(values, db, SystemClock.elapsedRealtime(), routeEpoch)
                                if (!queue.offer(packet)) {
                                    if (queue.poll() != null) overwritten.incrementAndGet()
                                    queue.offer(packet)
                                }
                            }
                        }
                    })
                } catch (_: InterruptedException) {
                    // Stop.
                } catch (failure: Exception) {
                    Log.e(LOG_TAG, "AudioRecord worker stopped", failure)
                    complete("감지 불가 · ${failure.message}")
                }
            }, "crz-capture")
            capture.start()
            try {
                while (!cancelled && capture.isAlive) {
                    val packet = queue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                    val start = SystemClock.elapsedRealtime()
                    val values = model.score(packet.values)
                    frame(values, model.labels, packet.level, packet.at, packet, SystemClock.elapsedRealtime() - start)
                }
            } finally {
                capture.interrupt()
                // Complete native AudioRecord cleanup before another session opens the device.
                while (capture.isAlive) {
                    try {
                        capture.join()
                    } catch (_: InterruptedException) {
                        capture.interrupt()
                    }
                }
            }
        }

        private fun replay(model: Yamnet, uri: Uri) {
            val temp = File(context.filesDir, "wav_scores.csv.tmp")
            val output = File(context.filesDir, "wav_scores.csv")
            try {
                requireNotNull(context.contentResolver.openInputStream(uri)) { "WAV 파일을 열 수 없습니다" }.use { source ->
                    val wav = WavReader(source)
                    complete("WAV 재생 · ${wav.rate} Hz / ${wav.channels}ch PCM16")
                    var sequence = 0
                    var totalSamples = 0L
                    temp.bufferedWriter().use { writer ->
                        writer.appendLine("frame,end_sample,dbfs," + (0 until CLASS_COUNT).joinToString(","))
                        val framer = PcmFramer(wav.rate, wav.channels) { values, db ->
                            if (cancelled) throw InterruptedException()
                            val result = model.score(values)
                            val end = FRAME_SAMPLES + sequence * HOP_SAMPLES
                            frame(result, model.labels, db, end * 1000L / SAMPLE_RATE)
                            writer.appendLine("$sequence,$end,$db,${result.joinToString(",")}")
                            sequence++
                        }
                        val pcm = ShortArray(4096 * wav.channels)
                        while (!cancelled) {
                            val count = wav.read(pcm)
                            if (count == 0) break
                            totalSamples += count / wav.channels
                            require(totalSamples <= wav.rate * 600L) { "WAV 비교는 최대 10분까지 지원합니다" }
                            framer.push(pcm, count)
                        }
                    }
                    if (cancelled) return
                    require(sequence > 0) { "WAV에서 완전한 추론 프레임을 얻지 못했습니다" }
                    check(temp.renameTo(output)) { "WAV 점수 내보내기 실패" }
                    complete("WAV 완료 · $sequence 프레임 · wav_scores.csv")
                    Log.i(LOG_TAG, "WAV completed: frames=$sequence, ${wav.rate} Hz, ${wav.channels}ch")
                }
            } finally {
                temp.delete()
            }
        }
    }
}
