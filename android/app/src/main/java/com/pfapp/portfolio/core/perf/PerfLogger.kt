package com.pfapp.portfolio.core.perf

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import java.lang.ref.WeakReference
import com.pfapp.portfolio.BuildConfig
import com.pfapp.portfolio.core.settings.SettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 诊断性能日志（默认关闭，设置页「诊断日志采集」开关控制）。
 *
 * 开启后只做记录、不改任何业务行为：
 * - 主线程 Choreographer 帧监控：按秒汇总帧数/最大帧耗时/掉帧数，单帧严重卡顿单独记录；
 * - 场景标记：切 Tab、滑动动画、应用锁/解锁等关键节点；
 * - 业务耗时：各 ViewModel 初始化/读取/计算、冷启动预热的每一步（带线程名，便于发现主线程业务逻辑）。
 *
 * 日志按进程启动分文件写入应用专属目录 `perf_logs/`，保留最近 5 个文件，可在设置页分享。
 */
@Singleton
class PerfLogger @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {

    companion object {
        private const val PREFS = "perf_log_state"
        private const val KEY_ENABLED = "enabled"
        private const val MAX_FILES = 5
        private const val TAG = "PerfLog"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "perf-log-writer").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val fileFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /** 是否正在采集（读写都跨线程，用 @Volatile） */
    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    private var scene: String = "app"

    /** 当前界面交互上下文（如滚动方向 / 下拉进度），只写不读状态，慢帧日志里带 tag= 便于区分手势方向 */
    @Volatile
    private var uiTag: String = ""

    /** uiTag 的所属场景（如 tab:assets / tab:cashbook）：只有当前 scene 匹配时才写进慢帧日志，避免常驻 Tab 的旧 tag 串到别的页面 */
    @Volatile
    private var uiTagOwner: String = ""

    @Volatile
    private var sessionStartMs: Long = 0L

    private var writer: BufferedWriter? = null
    private var frameCallback: Choreographer.FrameCallback? = null
    private var frameMetricsListener: Window.OnFrameMetricsAvailableListener? = null
    private var attachedWindow: WeakReference<Window>? = null

    /** 单帧超过该值算掉帧：按刷新率 1.5 帧预算算（120Hz ≈ 12.5ms，90Hz ≈ 16.7ms，60Hz ≈ 25ms），下限 12ms */
    private val jankThresholdMs: Float
    private val refreshRate: Float

    init {
        val rate = runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            @Suppress("DEPRECATION")
            wm.defaultDisplay.refreshRate
        }.getOrDefault(60f).let { if (it in 30f..165f) it else 60f }
        refreshRate = rate
        jankThresholdMs = max(1000f / rate * 1.5f, 12f)

        // 设置加载后同步开关状态（开关变更也会走这里）
        scope.launch {
            settingsRepository.settings.collect { s ->
                if (!s.loaded) return@collect
                applyEnabled(s.perfLogEnabled)
            }
        }
    }

    /** 进程启动时先按上次落盘的开关状态立即开始采集，不必等 DataStore 加载完（覆盖冷启动最初几秒） */
    fun startFromPrefs() {
        if (prefs.getBoolean(KEY_ENABLED, false)) {
            if (!enabled) startSession()
        }
    }

    private fun applyEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        if (on && !enabled) startSession()
        if (!on && enabled) stopSession()
    }

    // ---------------- 对外 API ----------------

    /** 切换场景标签（如 tab:home / tab:assets / tab-anim:assets），会记一条 SCENE 日志 */
    fun scene(tag: String) {
        if (!enabled) return
        if (scene == tag) return
        scene = tag
        log("SCENE $tag")
    }

    /**
     * 设置当前界面交互上下文（由滚动/下拉指示器每帧写入一个短字符串，只做一次 volatile 赋值，无状态订阅）。
     * [ownerScene] 指定该 tag 属于哪个场景（如 "tab:assets"）：只有 PerfLogger 当前 scene 与之相同才输出 tag，
     * 因为底部 Tab 页面常驻不销毁，旧页面的 tag 否则会一直挂在别的页面的慢帧日志上。
     */
    fun setUiTag(tag: String, ownerScene: String = "") {
        if (enabled) {
            uiTagOwner = ownerScene
            uiTag = tag
        }
    }

    /** 记一条日志（任意线程可调） */
    fun log(msg: String) {
        if (!enabled) return
        val elapsed = if (sessionStartMs == 0L) 0L else SystemClock.elapsedRealtime() - sessionStartMs
        val line = "${timeFmt.format(Date())} +${elapsed}ms [${shortThread()}] $msg"
        writeExecutor.execute {
            synchronized(writeLock) {
                runCatching {
                    writer?.let {
                        it.write(line)
                        it.newLine()
                        // 每条立即落盘：日志量很小，避免进程被杀/分享时缓冲区里的内容还没写进文件
                        it.flush()
                    }
                }
            }
        }
    }

    /** 同步业务块耗时记录（带执行线程名，便于识别是否压在主线程） */
    fun <T> trace(name: String, block: () -> T): T {
        if (!enabled) return block()
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            return block()
        } finally {
            val costMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000.0
            if (costMs >= 1.0) log("TASK $name thread=${shortThread()} costMs=${fmt1(costMs)}")
        }
    }

    /** 挂起业务块耗时记录：区分进入线程/完成线程，耗时含挂起等待（wall clock），不代表压在某线程上执行 */
    suspend fun <T> traceSuspend(name: String, block: suspend () -> T): T {
        if (!enabled) return block()
        val startNs = SystemClock.elapsedRealtimeNanos()
        val startThread = shortThread()
        try {
            return block()
        } finally {
            val costMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000.0
            if (costMs >= 1.0) {
                log("TASK $name startThread=$startThread endThread=${shortThread()} wallMs=${fmt1(costMs)}")
            }
        }
    }

    /** 最近一次采集的日志文件，没有返回 null */
    fun latestLogFile(): File? =
        logDir().listFiles { f -> f.isFile && f.name.endsWith(".log") }
            ?.sortedByDescending { it.name }
            ?.firstOrNull()

    fun logDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "perf_logs")

    // ---------------- 慢帧细分（FrameMetrics） ----------------

    /**
     * 绑定当前 Activity 的 Window：开启采集后，对每个慢帧记录主线程各阶段耗时
     * （input / animation / measure+layout / draw / sync / command / swap / gpu），
     * 用来区分卡顿发生在主线程绘制整理还是 GPU 合成阶段。
     */
    fun attachWindow(window: Window) {
        stopFrameMetrics()
        attachedWindow = WeakReference(window)
        if (enabled) mainHandler.post { if (enabled) startFrameMetrics() }
    }

    private fun startFrameMetrics() {
        if (frameMetricsListener != null) return
        val window = attachedWindow?.get() ?: return
        var lastSig = ""
        var lastSigAtNs = 0L
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (!enabled) return@OnFrameMetricsAvailableListener
            fun ms(id: Int): Float = metrics.getMetric(id) / 1_000_000f
            val total = ms(FrameMetrics.TOTAL_DURATION)
            val gpu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ms(FrameMetrics.GPU_DURATION) else 0f
            // 只记录明显偏慢的帧；正常帧不产生任何日志写入，避免采集本身影响流畅度
            if (total >= jankThresholdMs || gpu >= jankThresholdMs) {
                val sc = scene
                val tag = uiTag
                val owner = uiTagOwner
                val tagPart = if (tag.isNotEmpty() && (owner.isEmpty() || owner == sc)) " tag=$tag" else ""
                val line = "SLOWFRAME scene=$sc total=${fmt1(total)} input=${fmt1(ms(FrameMetrics.INPUT_HANDLING_DURATION))} " +
                    "anim=${fmt1(ms(FrameMetrics.ANIMATION_DURATION))} layout=${fmt1(ms(FrameMetrics.LAYOUT_MEASURE_DURATION))} " +
                    "draw=${fmt1(ms(FrameMetrics.DRAW_DURATION))} sync=${fmt1(ms(FrameMetrics.SYNC_DURATION))} " +
                    "cmd=${fmt1(ms(FrameMetrics.COMMAND_ISSUE_DURATION))} swap=${fmt1(ms(FrameMetrics.SWAP_BUFFERS_DURATION))} " +
                    "gpu=${fmt1(gpu)}" + tagPart
                // 个别 ROM 会重复回调同一条慢帧数据，短时间内相同内容只记一次
                val nowNs = SystemClock.elapsedRealtimeNanos()
                if (line == lastSig && nowNs - lastSigAtNs < 5_000_000L) return@OnFrameMetricsAvailableListener
                lastSig = line
                lastSigAtNs = nowNs
                log(line)
            }
        }
        runCatching { window.addOnFrameMetricsAvailableListener(listener, mainHandler) }
            .onSuccess { frameMetricsListener = listener }
    }

    private fun stopFrameMetrics() {
        val listener = frameMetricsListener ?: return
        frameMetricsListener = null
        attachedWindow?.get()?.let { window ->
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
        }
    }

    // ---------------- 采集控制 ----------------

    private fun startSession() {
        enabled = true
        sessionStartMs = SystemClock.elapsedRealtime()
        val dir = logDir()
        runCatching { if (!dir.exists()) dir.mkdirs() }
        val file = File(dir, "perf-${fileFmt.format(Date())}.log")
        val thread = Thread.currentThread().name
        writeExecutor.execute {
            synchronized(writeLock) {
                runCatching {
                    // 只保留最近 MAX_FILES 个文件
                    dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
                        ?.sortedByDescending { it.name }
                        ?.drop(MAX_FILES - 1)
                        ?.forEach { old -> runCatching { old.delete() } }
                    val out = BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), "UTF-8"))
                    writer = out
                    out.write("===== PERF SESSION ${file.name} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) =====")
                    out.newLine()
                    val dm = context.resources.displayMetrics
                    out.write(
                        "DEVICE ${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} " +
                            "debug=${BuildConfig.DEBUG} " +
                            "refreshRate=${fmt1(refreshRate)} jankThresholdMs=${fmt1(jankThresholdMs)} " +
                            "density=${fmt1(dm.density)} fontScale=${fmt1(context.resources.configuration.fontScale)}",
                    )
                    out.newLine()
                    out.write("START by=$thread")
                    out.newLine()
                    out.flush()
                }
            }
        }
        startFrameMonitor()
        mainHandler.post { if (enabled) startFrameMetrics() }
        log("SESSION monitorOn")
    }

    private fun stopSession() {
        enabled = false
        stopFrameMonitor()
        mainHandler.post { stopFrameMetrics() }
        writeExecutor.execute {
            synchronized(writeLock) {
                runCatching {
                    writer?.write("===== PERF SESSION END =====")
                    writer?.newLine()
                    writer?.flush()
                    writer?.close()
                }
                writer = null
            }
        }
    }

    private fun startFrameMonitor() {
        mainHandler.post {
            if (!enabled) return@post
            if (frameCallback != null) return@post
            val cb = object : Choreographer.FrameCallback {
                private var lastNs = 0L
                private var windowStartNs = 0L
                private var winFrames = 0
                private var winJank = 0
                private var winMaxMs = 0f
                private var winSumMs = 0f
                private var quietTicks = 0

                override fun doFrame(frameTimeNanos: Long) {
                    if (!enabled) return
                    if (lastNs != 0L) {
                        val ms = (frameTimeNanos - lastNs) / 1_000_000f
                        winFrames++
                        winSumMs += ms
                        if (ms > winMaxMs) winMaxMs = ms
                        if (ms >= jankThresholdMs) {
                            winJank++
                            // 严重卡顿（≥ 3 倍掉帧阈值）单独记一条，方便定位具体时间点
                            if (ms >= jankThresholdMs * 3f) {
                                log("JANK scene=$scene frameMs=${fmt1(ms)}")
                            }
                        }
                    }
                    lastNs = frameTimeNanos
                    if (windowStartNs == 0L) windowStartNs = frameTimeNanos
                    val windowMs = (frameTimeNanos - windowStartNs) / 1_000_000f
                    if (windowMs >= 1000f && winFrames > 0) {
                        val avg = winSumMs / winFrames
                        val fps = winFrames * 1000f / windowMs
                        if (winJank > 0 || fps < refreshRate * 0.9f) {
                            log(
                                "FRAME scene=$scene frames=$winFrames fps=${fmt1(fps)} avgMs=${fmt1(avg)} " +
                                    "maxMs=${fmt1(winMaxMs)} jank(>${fmt1(jankThresholdMs)}ms)=$winJank",
                            )
                            quietTicks = 0
                        } else {
                            quietTicks++
                            // 平滑时每 10 秒留一条心跳，确认采集器仍在工作
                            if (quietTicks >= 10) {
                                log("HEARTBEAT scene=$scene fps=${fmt1(fps)} maxMs=${fmt1(winMaxMs)} jank=0")
                                quietTicks = 0
                            }
                        }
                        windowStartNs = frameTimeNanos
                        winFrames = 0
                        winJank = 0
                        winMaxMs = 0f
                        winSumMs = 0f
                    }
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
            frameCallback = cb
            Choreographer.getInstance().postFrameCallback(cb)
        }
    }

    private fun stopFrameMonitor() {
        mainHandler.post {
            val cb = frameCallback
            if (cb != null) runCatching { Choreographer.getInstance().removeFrameCallback(cb) }
            frameCallback = null
        }
    }

    private fun shortThread(): String {
        val n = Thread.currentThread().name
        return when {
            n == "main" -> "main"
            n.startsWith("DefaultDispatcher") -> "Default"
            n.startsWith("pool-") && n.contains("-thread-") -> "IO"
            n.length > 22 -> n.substring(0, 22)
            else -> n
        }
    }

    private fun fmt1(v: Float): String = String.format(Locale.US, "%.1f", v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PerfLoggerEntryPoint {
    fun perfLogger(): PerfLogger
}

/** 给 Compose 层（无法构造注入的地方）取进程唯一的 [PerfLogger] */
fun Context.obtainPerfLogger(): PerfLogger =
    EntryPointAccessors.fromApplication(applicationContext, PerfLoggerEntryPoint::class.java).perfLogger()