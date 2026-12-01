package kr.crz.audio

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private lateinit var root: LinearLayout
    private lateinit var dashboard: LinearLayout
    private lateinit var alert: LinearLayout
    private lateinit var dashboardClock: TextView
    private lateinit var alertClock: TextView
    private lateinit var headerMode: TextView
    private lateinit var alertMode: TextView
    private lateinit var inputStatus: TextView
    private lateinit var mqttStatus: TextView
    private lateinit var diagnostics: TextView
    private lateinit var db: TextView
    private lateinit var meter: ProgressBar
    private lateinit var hearing: List<ScoreRow>
    private lateinit var recent: List<TextView>
    private lateinit var start: Button
    private lateinit var stop: Button
    private lateinit var simulate: Button
    private lateinit var example: Button
    private lateinit var wav: Button
    private lateinit var alertName: TextView
    private lateinit var alertScore: TextView
    private lateinit var alertThreshold: TextView
    private lateinit var alertAt: TextView
    private lateinit var alertStatus: TextView
    private var displayed: Event? = null
    private var startingInput = false
    private var lastState: BoardState? = null
    private var lastClock = ""

    private val tick = object : Runnable {
        override fun run() {
            render(Monitor.snapshot())
            handler.postDelayed(this, 150)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = runCatching { Monitor.config(this) }.getOrElse {
            Monitor.error("설정 오류 · ${it.message}")
            null
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = column().apply {
            setBackgroundColor(BACKGROUND)
        }
        makeDashboard(config)
        makeAlert(config?.board ?: "CRZ AM62x")
        root.addView(dashboard, fill())
        root.addView(alert, fill())
        setContentView(root)
        render(Monitor.snapshot())
    }

    override fun onResume() {
        super.onResume()
        window.insetsController?.let { controller ->
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        }
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun beginMic() {
        if (startingInput || Monitor.snapshot().mode != null) return
        startingInput = true
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_PERMISSION)
            else -> notificationThenStart()
        }
    }

    private fun notificationThenStart() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("askedNotifications", false)
        ) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION)
        } else {
            startMicService()
        }
    }

    private fun startMicService() {
        runCatching { startForegroundService(Intent(this, MonitorService::class.java)) }.onFailure {
            Monitor.error("감지 불가 · ${it.message}")
        }
        handler.postDelayed({ startingInput = false }, 450)
    }

    @Deprecated("Platform permission callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            MIC_PERMISSION -> if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                notificationThenStart()
            } else {
                startingInput = false
                Monitor.error("감지 불가 · 마이크 권한을 허용하세요")
            }
            NOTIFICATION_PERMISSION -> startMicService()
        }
    }

    @Suppress("DEPRECATION")
    private fun pickWav() {
        val replay = File(filesDir, "replay.wav")
        if (replay.isFile) {
            Monitor.start(this, Mode.WAV, Uri.fromFile(replay))
            return
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*" // file providers use different MIME types for WAV
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(
                    "content://com.android.externalstorage.documents/document/primary%3ADownload"))
            }, WAV_PICKER)
        } catch (_: android.content.ActivityNotFoundException) {
            Monitor.error("WAV 파일 선택 앱이 없습니다 · 앱 전용 replay.wav를 배치하세요")
        }
    }

    @Deprecated("Platform document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == WAV_PICKER && resultCode == RESULT_OK) {
            data?.data?.let { uri -> Monitor.start(this, Mode.WAV, uri) }
        }
    }

    private inner class ScoreRow {
        val layout = column().apply { gravity = Gravity.CENTER_VERTICAL }
        val name = text(17, TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val value = text(17, TEXT, true)
        val progress = bar()
        init {
            val line = row()
            line.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
            line.addView(value)
            layout.addView(line)
            layout.addView(progress, LinearLayout.LayoutParams(MATCH, dp(10)).apply { topMargin = dp(4) })
        }
    }

    private fun makeDashboard(config: Config?) {
        dashboard = column().apply { setPadding(dp(24), dp(14), dp(24), dp(14)) }
        dashboardClock = text(20, TEXT, true)
        headerMode = text(13, AMBER, true)
        dashboard.addView(header(config?.board ?: "CRZ AM62x", dashboardClock, headerMode))

        val panels = row()
        val left = column()
        val right = column()
        panels.addView(left, LinearLayout.LayoutParams(0, MATCH, 1.85f).apply { marginEnd = dp(14) })
        panels.addView(right, LinearLayout.LayoutParams(0, MATCH, 1f))
        dashboard.addView(panels, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(14) })

        val hearingPanel = card()
        hearingPanel.addView(section("NOW HEARING"))
        hearing = List(5) {
            ScoreRow().also { row -> hearingPanel.addView(row.layout, LinearLayout.LayoutParams(MATCH, 0, 1f)) }
        }
        left.addView(hearingPanel, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val inputPanel = card()
        val inputTitle = row()
        inputTitle.addView(section("INPUT LEVEL"), LinearLayout.LayoutParams(0, WRAP, 1f))
        db = text(18, TEXT, true)
        inputTitle.addView(db)
        inputPanel.addView(inputTitle)
        meter = bar()
        inputPanel.addView(meter, LinearLayout.LayoutParams(MATCH, dp(13)).apply { topMargin = dp(10) })
        left.addView(inputPanel, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        val history = card()
        history.addView(section("RECENT EVENTS"))
        recent = List(4) {
            text(15, TEXT, true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), 0, dp(9), 0)
                background = rounded(BACKGROUND)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                history.addView(this, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(5) })
            }
        }
        right.addView(history, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val watch = card()
        val watched = config?.watched.orEmpty()
        watch.addView(section("WATCHED  ·  ${watched.size}"))
        val watchList = column()
        watched.forEach { item ->
            watchList.addView(text(14, TEXT).apply {
                text = getString(R.string.watched_row, item.index, item.name, thresholdText(item.threshold))
                setPadding(0, dp(2), 0, dp(2))
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        if (watched.isEmpty()) watchList.addView(text(14, MUTED).apply { text = "설정된 관심 클래스 없음" })
        watch.addView(ScrollView(this).apply {
            addView(watchList)
            isVerticalScrollBarEnabled = true
        }, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(5) })
        right.addView(watch, LinearLayout.LayoutParams(MATCH, 0, 1.25f).apply { topMargin = dp(12) })

        val status = row()
        inputStatus = text(13, TEXT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        mqttStatus = text(13, MUTED).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        status.addView(inputStatus, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) })
        status.addView(mqttStatus)
        dashboard.addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(9) })
        diagnostics = text(12, MUTED)
        dashboard.addView(diagnostics)
        val actions = row()
        start = button("USB 녹음 시작", primary = true) { beginMic() }
        stop = button("정지") {
            when (Monitor.snapshot().mode) {
                Mode.MIC -> stopService(Intent(this, MonitorService::class.java))
                Mode.SIMULATION -> Monitor.stop(Mode.SIMULATION)
                Mode.WAV -> Monitor.stop(Mode.WAV)
                null -> Unit
            }
        }
        simulate = button("시뮬레이션") { Monitor.start(this, Mode.SIMULATION) }
        example = button("예시 이벤트") { Monitor.simulate() }
        wav = button("WAV 비교") { pickWav() }
        for (control in listOf(start, stop, simulate, example, wav)) {
            actions.addView(control, LinearLayout.LayoutParams(WRAP, dp(46)).apply { marginEnd = dp(8) })
        }
        dashboard.addView(actions)
    }

    private fun makeAlert(board: String) {
        alert = column().apply {
            setBackgroundColor(RED)
            setPadding(dp(24), dp(14), dp(24), dp(20))
            setOnClickListener { Monitor.dismiss(); render(Monitor.snapshot()) }
        }
        alertClock = text(20, Color.WHITE, true)
        alertMode = text(15, Color.WHITE, true)
        alert.addView(header(board, alertClock, alertMode, Color.WHITE))
        val content = column().apply { gravity = Gravity.CENTER }
        alert.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        content.addView(text(21, Color.WHITE, true).apply {
            setText(R.string.event_detected)
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
        })
        alertName = text(74, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(22, 140, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        val titleHeight = (resources.configuration.screenHeightDp * 0.27f).roundToInt().coerceIn(76, 214)
        content.addView(alertName, LinearLayout.LayoutParams(MATCH, dp(titleHeight)))
        val facts = row().apply { gravity = Gravity.CENTER }
        alertScore = alertFact(facts, "SCORE")
        alertThreshold = alertFact(facts, "THRESHOLD")
        alertAt = alertFact(facts, "DETECTED AT")
        content.addView(facts, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) })
        val dismiss = button("화면을 터치해 닫기") { Monitor.dismiss(); render(Monitor.snapshot()) }
        dismiss.setTextColor(RED)
        dismiss.background = rounded(Color.WHITE, 28)
        content.addView(dismiss, LinearLayout.LayoutParams(WRAP, dp(48)))
        dismiss.minWidth = dp(240)
        content.setPadding(0, dp(16), 0, dp(16))
        alertStatus = text(13, Color.WHITE, true)
        alert.addView(alertStatus, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun alertFact(facts: LinearLayout, title: String): TextView {
        val group = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = rounded(DARK_RED)
        }
        group.addView(text(12, Color.WHITE, true).apply { text = title; letterSpacing = 0.1f })
        val value = text(24, Color.WHITE, true)
        group.addView(value)
        facts.addView(group, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        return value
    }

    private fun render(state: BoardState) {
        val now = clock.format(Date())
        val modeText = when (state.mode) {
            Mode.SIMULATION -> "시뮬레이션"
            Mode.WAV -> "WAV 비교"
            Mode.MIC, null -> ""
        }
        if (lastClock != now) {
            lastClock = now
            dashboardClock.text = now
            alertClock.text = now
        }

        val idle = state.mode == null && !startingInput && state.config != null
        start.isEnabled = idle
        wav.isEnabled = idle
        simulate.isEnabled = idle
        stop.isEnabled = state.mode != null
        example.visibility = if (state.mode == Mode.SIMULATION) View.VISIBLE else View.GONE
        if (state == lastState) return
        lastState = state
        headerMode.text = modeText
        inputStatus.text = state.input
        mqttStatus.text = state.mqtt
        diagnostics.text = state.detail
        diagnostics.visibility = if (state.detail.isEmpty()) View.GONE else View.VISIBLE

        val watched = state.config?.watched.orEmpty().associateBy { it.index }
        for ((index, scoreRow) in hearing.withIndex()) {
            val score = state.scores.getOrNull(index)
            val target = score?.let { watched[it.index] }
            scoreRow.name.text = if (score == null) "${index + 1}     —" else
                "${index + 1}     ${target?.name ?: score.name}" + if (target == null) ""
                else "   ·   기준 ${thresholdText(target.threshold)}"
            scoreRow.name.setTextColor(if (target == null) TEXT else AMBER)
            scoreRow.value.text = score?.let { number(it.score) } ?: "—"
            scoreRow.progress.progress = score?.let { (it.score * 1000).roundToInt() } ?: 0
        }
        db.text = state.level?.let { "${it.roundToInt()} dBFS" } ?: "— dBFS"
        meter.progress = state.level?.let { ((it + 60) / 60 * 1000).roundToInt().coerceIn(0, 1000) } ?: 0
        recent.forEachIndexed { index, cell ->
            val event = state.recent.getOrNull(index)
            cell.text = event?.let { "${clock.format(Date(it.unixSec * 1000))}   ${it.detection.watched.name}" +
                if (it.source.isEmpty()) "" else " · ${it.source}" } ?: "—"
        }

        val event = state.alert
        if (displayed != event) {
            displayed = event
            if (event != null) {
                alertName.text = event.detection.watched.name.uppercase(Locale.ROOT)
                alertScore.text = number(event.detection.score)
                alertThreshold.text = thresholdText(event.detection.watched.threshold)
                alertAt.text = clock.format(Date(event.unixSec * 1000))
            }
        }
        alertMode.text = event?.source.orEmpty()
        val unavailable = state.mode == Mode.MIC && state.input.startsWith("감지 불가")
        alertStatus.visibility = if (unavailable) View.VISIBLE else View.GONE
        if (unavailable) alertStatus.text = state.input
        dashboard.visibility = if (event == null) View.VISIBLE else View.GONE
        alert.visibility = if (event != null) View.VISIBLE else View.GONE
    }

    private fun header(board: String, time: TextView, mode: TextView, color: Int = TEXT) = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(19, color, true).apply { text = board }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(mode, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
        addView(time)
    }

    private fun bar() = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressDrawable = LayerDrawable(arrayOf(
            rounded(TRACK, 20),
            ClipDrawable(rounded(GREEN, 20), Gravity.START, ClipDrawable.HORIZONTAL),
        )).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = title
        setTextColor(android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(MUTED, if (primary) BACKGROUND else TEXT),
        ))
        isAllCaps = false
        minWidth = 0
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), rounded(CARD, 8))
            addState(intArrayOf(android.R.attr.state_pressed), rounded(if (primary) GREEN_PRESSED else MUTED, 8))
            addState(intArrayOf(), rounded(if (primary) GREEN else TRACK, 8))
        }
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { action(); render(Monitor.snapshot()) }
    }

    private fun card() = column().apply {
        background = rounded(CARD)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun section(title: String) = text(13, MUTED, true).apply {
        text = title
        letterSpacing = 0.11f
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun fill() = LinearLayout.LayoutParams(MATCH, MATCH)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun number(value: Float) = String.format(Locale.ROOT, "%.2f", value)
    private fun thresholdText(value: Float): String {
        val decimal = value.toBigDecimal().toPlainString()
        val whole = decimal.substringBefore('.')
        val fraction = decimal.substringAfter('.', "").padEnd(2, '0')
        return "$whole.$fraction"
    }

    private fun rounded(color: Int, radius: Int = 10) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val MIC_PERMISSION = 100
        private const val NOTIFICATION_PERMISSION = 101
        private const val WAV_PICKER = 102
        private val BACKGROUND = Color.rgb(14, 18, 23)
        private val CARD = Color.rgb(23, 29, 37)
        private val TRACK = Color.rgb(46, 55, 67)
        private val TEXT = Color.rgb(234, 239, 247)
        private val MUTED = Color.rgb(166, 179, 197)
        private val GREEN = Color.rgb(48, 212, 158)
        private val GREEN_PRESSED = Color.rgb(27, 163, 117)
        private val AMBER = Color.rgb(255, 193, 97)
        private val RED = Color.rgb(192, 32, 45)
        private val DARK_RED = Color.rgb(130, 21, 35)
    }
}
