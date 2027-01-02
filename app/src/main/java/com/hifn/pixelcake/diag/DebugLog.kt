package com.hifn.pixelcake.diag

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 内置结构化调试日志模块（DEV_PLAN §7）。
 *
 * 这是「无本地构建环境」下唯一的联调回路：真机跑起来后，所有关键路径都打点，
 * 用户通过系统分享把日志文件发回来即可定位问题。
 *
 * 设计要点：
 * - 落盘到 `files/debug/log_<session>.txt`，单文件约 2MB 滚动；
 * - 格式 `yyyy-MM-dd HH:mm:ss.SSS [LEVEL] TAG: msg {kv}`；
 * - 启动即在 [LIFECYCLE] 打设备能力 + 分辨率选档快照，便于排查 OOM；
 * - 写日志永不抛异常（避免日志拖垮主流程）。
 */
object DebugLog {
    /**
     * v0.7.3（安全审计 低-3）：日志里的用户 uri 只记最后一段 —— 调试日志可被系统
     * 分享导出，完整 content:// 串没有诊断价值，文件名/路径信息不该跟着出门。
     */
    fun shortUri(uri: Any?): String = when (val t = uri?.toString()) {
        null -> "-"
        else -> t.substringAfterLast('/')
    }

    const val TAG_LIFECYCLE = "LIFECYCLE"
    const val TAG_IMPORT = "IMPORT"
    const val TAG_DECODE = "DECODE"
    const val TAG_EDIT = "EDIT"
    const val TAG_ML = "ML"
    const val TAG_CAMERA = "CAMERA"
    const val TAG_API = "API"
    const val TAG_ERROR = "ERROR"

    private const val DIR = "debug"
    private const val MAX_BYTES = 2L * 1024 * 1024
    /** 跨会话保留的日志文件数量上限（按修改时间留最新），防止 files/debug 无限累积。 */
    private const val MAX_SESSION_FILES = 5
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    /** D3：DEBUG/INFO 的攒批刷盘间隔。拖滑块时每帧一条 INFO，逐条 flush = 每帧一次磁盘写。 */
    private const val FLUSH_EVERY = 16

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val sessionFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    private var logFile: File? = null
    private var writer: BufferedWriter? = null
    private val ready = AtomicBoolean(false)

    /** 自上次 flush 以来未落盘的条数（仅 DEBUG/INFO 计数）。 */
    private var unflushed = 0

    fun init(context: Context) {
        if (ready.get()) return
        synchronized(this) {
            if (ready.get()) return
            // 日志初始化失败（磁盘满 / 目录不可写）绝不能让 Application.onCreate 崩溃。
            try {
                val appCtx = context.applicationContext
                val dir = File(appCtx.filesDir, DIR)
                if (!dir.exists()) dir.mkdirs()
                pruneOldLogs(dir)
                logFile = File(dir, "log_${sessionFmt.format(Date())}.txt")
                writer = BufferedWriter(FileWriter(logFile, true))
                ready.set(true)
                i(TAG_LIFECYCLE, "DebugLog initialized", mapOf("file" to (logFile?.absolutePath ?: "null")))
            } catch (_: Throwable) {
                writer = null
                logFile = null
                ready.set(false)
            }
        }
    }

    /** 只保留最新的 [MAX_SESSION_FILES] 个日志文件（含 .old.txt 轮转备份）。 */
    private fun pruneOldLogs(dir: File) {
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("log_") && f.name.endsWith(".txt")
        } ?: return
        files.sortedByDescending { it.lastModified() }
            .drop(MAX_SESSION_FILES)
            .forEach { runCatching { it.delete() } }
    }

    @Synchronized
    fun d(tag: String, msg: String, kv: Map<String, Any>? = null) = write("DEBUG", tag, msg, kv)

    @Synchronized
    fun i(tag: String, msg: String, kv: Map<String, Any>? = null) = write("INFO", tag, msg, kv)

    @Synchronized
    fun w(tag: String, msg: String, kv: Map<String, Any>? = null) = write("WARN", tag, msg, kv)

    @Synchronized
    fun e(tag: String, msg: String, kv: Map<String, Any>? = null) = write("ERROR", tag, msg, kv)

    /**
     * 详细调试日志开关（v0.9.8，设置页「详细调试日志」，默认开）。
     *
     * 为真时 [v] 才落盘：逐轮状态快照 / 皮肤统计 / 逐条事务等排障细节。
     * 真机测试期默认开着；关掉后日志里只剩常规 INFO/WARN/ERROR。
     */
    @Volatile
    var verbose: Boolean = false
        private set

    /** 切换详细日志（只在值变化时记一行生命周期日志）。 */
    fun setVerbose(on: Boolean) {
        if (verbose == on) return
        verbose = on
        i(TAG_LIFECYCLE, "debug log verbose", mapOf("verbose" to on))
    }

    /** 详细模式专用日志（DEBUG 级）：[verbose] 关闭时不写盘，不占日志环。 */
    @Synchronized
    fun v(tag: String, msg: String, kv: Map<String, Any>? = null) {
        if (verbose) write("DEBUG", tag, msg, kv)
    }

    private fun write(level: String, tag: String, msg: String, kv: Map<String, Any>?) {
        if (!ready.get()) return
        try {
            val ts = dateFmt.format(Date())
            val kvStr = kv?.entries?.joinToString(", ") { "${it.key}=${it.value}" }
                ?.let { " {$it}" } ?: ""
            writer?.append("$ts [$level] $tag: $msg$kvStr\n")
            // D3：ERROR/WARN 立即落盘（真机排障的关键几条不能丢在缓冲里）；
            // DEBUG/INFO 攒 16 条刷一次 —— 逐条 flush 是「每帧一次磁盘写 + 监视器竞争」。
            if (level == "ERROR" || level == "WARN") {
                writer?.flush()
                unflushed = 0
            } else {
                unflushed += 1
                if (unflushed >= FLUSH_EVERY) {
                    writer?.flush()
                    unflushed = 0
                }
            }
            maybeRotate()
            if (writer == null) unflushed = 0
        } catch (_: Exception) {
            // 日志失败绝不影响主流程（非 suspend：无 CE 可吞，静态闸门豁免）
        }
    }

    /** 分享/导出前强制刷盘：保证拿到的日志包含攒批里的最后几条。 */
    @Synchronized
    fun flushNow() {
        try { writer?.flush() } catch (_: Exception) {}
        unflushed = 0
    }

    private fun maybeRotate() {
        val f = logFile ?: return
        if (f.length() <= MAX_BYTES) return
        try {
            writer?.close()
            val backup = File(f.parentFile, "${f.nameWithoutExtension}.old.txt")
            if (backup.exists()) backup.delete()
            // ⚠️ `File.renameTo` 在跨挂载点、`filesDir` 正被系统清理、目标文件被占用等情况下
            // **返回 false 而不是抛异常**。以前忽略了这个返回值就接着
            // `FileWriter(f, false)` —— 那是**无条件截断**为0 字节：2MB+ 的排障证据全丢，
            // `.old.txt` 也没生成，而且**日志里不会有任何记录**（记录本身刚被截断）。
            // 现在失败就放弃本轮轮转并**追加**写：宁可让文件超一点，也绝不丢证据。
            if (!f.renameTo(backup)) {
                writer = BufferedWriter(FileWriter(f, true))
                return
            }
            writer = BufferedWriter(FileWriter(f, false))
        } catch (_: Exception) {
            // ⚠️ 这里若已close 成功而重新打开失败，`writer` 会指向一个**已关闭**的对象 ⇒
            // 之后每条日志的 flush 都抛 IOException，被 [write] 的 catch 静默吞掉
            // ⇒ 日志从此完全停止且无任何提示。所以必须把 writer 置空 + 把 ready 复位，
            // 让下一个会话重新初始化。
            writer = null
            ready.set(false)
        }
    }

    /** 启动快照：设备能力 + 分辨率选档（来自 [com.hifn.pixelcake.ui.home.resolutionProfile]）。 */
    fun dumpBoot(snapshot: String) {
        i(TAG_LIFECYCLE, "boot snapshot", mapOf("summary" to snapshot))
    }

    /**
     * 导出调试日志：通过系统分享把当前日志文件发出去。
     * 调用方传入的 [context] 必须是 Activity（Compose 的 LocalContext 即为 Activity）。
     * 返回是否成功唤起分享。
     */
    fun export(context: Context): Boolean {
        val f = logFile ?: return false
        if (!f.exists()) return false
        flushNow()
        return try {
            val authority = context.applicationContext.packageName + AUTHORITY_SUFFIX
            val current: Uri = FileProvider.getUriForFile(context.applicationContext, authority, f)
            // 轮转过的上一份日志（log_<session>.old.txt）一并分享：2MB 写满后的前半段证据也在里面
            val old = File(f.parentFile, "${f.nameWithoutExtension}.old.txt")
            val oldUri: Uri? = if (old.exists() && old.length() > 0) {
                try {
                    FileProvider.getUriForFile(context.applicationContext, authority, old)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val intent = if (oldUri != null) {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "text/plain"
                    // API 33+ 的带类型重载（compileSdk 36）：无需 Suppress，lint 也不会报弃用
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(listOf(current, oldUri)))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, current)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            context.startActivity(Intent.createChooser(intent, "导出调试日志"))
            true
        } catch (e: Exception) {
            this.e(TAG_ERROR, "export log failed", mapOf("err" to (e.message ?: e.javaClass.simpleName)))
            false
        }
    }
}
