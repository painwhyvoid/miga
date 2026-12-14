package com.github.kr328.clash.warp

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.github.kr328.clash.core.model.LogMessage
import com.github.kr328.clash.service.remote.ILogObserver
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified thread-safe logger with an in-memory ring buffer and file persistence
 * under cacheDir/warpmihomo_logs.txt (auto-rotated when exceeding 2 MB).
 */
object AppLogger {

    const val TAG_CORE = "CORE"
    const val TAG_WARP = "WARP"
    const val TAG_BYEDPI = "BYEDPI"
    const val TAG_SYSTEM = "SYSTEM"
    const val TAG_PING = "PING"
    const val TAG_UI = "UI"

    private const val LOG_FILE_NAME = "miga_logs.txt"
    private const val ROTATED_FILE_NAME = "miga_logs.old.txt"
    private const val MAX_FILE_BYTES = 4L * 1024L * 1024L // 4 MB
    private const val MAX_RING_LINES = 3000

    private val lock = Any()
    private val ringBuffer = ArrayDeque<String>(MAX_RING_LINES)
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var rotatedFile: File? = null

    @Volatile
    private var coreObserverJob: Job? = null

    private val _logTick = MutableStateFlow(0L)
    val logTick: StateFlow<Long> = _logTick.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        synchronized(lock) {
            if (logFile != null) return
            val dir = appCtx.cacheDir
            dir.mkdirs()
            val primary = File(dir, LOG_FILE_NAME)
            val backup = File(dir, ROTATED_FILE_NAME)
            logFile = primary
            rotatedFile = backup
            if (primary.exists()) {
                runCatching {
                    primary.readLines().takeLast(MAX_RING_LINES).forEach { line ->
                        if (ringBuffer.size >= MAX_RING_LINES) ringBuffer.removeFirst()
                        ringBuffer.addLast(line)
                    }
                }
            }
        }
        system("AppLogger инициализирован (файл: ${logFile?.absolutePath})")
    }

    fun core(msg: String, t: Throwable? = null) = log(TAG_CORE, msg, t)
    fun warp(msg: String, t: Throwable? = null) = log(TAG_WARP, msg, t)
    fun byedpi(msg: String, t: Throwable? = null) = log(TAG_BYEDPI, msg, t)
    fun system(msg: String, t: Throwable? = null) = log(TAG_SYSTEM, msg, t)
    fun ping(msg: String, t: Throwable? = null) = log(TAG_PING, msg, t)
    fun ui(msg: String, t: Throwable? = null) = log(TAG_UI, msg, t)

    fun settingChange(key: String, oldValue: Any?, newValue: Any?, source: String) {
        if (oldValue == newValue) return
        ui("DataStore[$source] $key: $oldValue -> $newValue")
    }

    val uiExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        ui("Необработанная ошибка UI корутины: ${throwable.message}", throwable)
    }

    @Volatile
    private var crashHandlerInstalled = false

    fun installGlobalExceptionHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                ui("CRASH в потоке [${thread.name}]: ${throwable.message}", throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    @Keep
    @JvmStatic
    fun logNativeByeDpi(msg: String) {
        val clean = msg.trim()
        if (clean.isNotEmpty()) {
            byedpi(clean)
        }
    }

    fun log(tag: String, message: String, throwable: Throwable? = null) {
        val ts = timeFormat.get()?.format(Date()) ?: "00:00:00.000"
        val fullMessage = buildString {
            append(message)
            if (throwable != null) {
                append('\n')
                append(Log.getStackTraceString(throwable).trimEnd())
            }
        }
        val lines = fullMessage.lines().map { "[$ts] [$tag] $it" }

        synchronized(lock) {
            for (line in lines) {
                if (ringBuffer.size >= MAX_RING_LINES) {
                    ringBuffer.removeFirst()
                }
                ringBuffer.addLast(line)
            }
            val target = logFile
            if (target != null) {
                runCatching {
                    if (target.exists() && target.length() >= MAX_FILE_BYTES) {
                        val backup = rotatedFile
                        if (backup != null) {
                            if (backup.exists()) backup.delete()
                            target.renameTo(backup)
                        } else {
                            target.delete()
                        }
                    }
                    FileWriter(target, true).use { fw ->
                        for (line in lines) {
                            fw.append(line).append('\n')
                        }
                    }
                }
            }
            _logTick.value = _logTick.value + 1
        }
    }

    fun maskYamlSecrets(yaml: String): String {
        return yaml.lines().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("private-key:") -> {
                    val indent = line.substringBefore("private-key:")
                    "${indent}private-key: \"***MASKED***\""
                }
                trimmed.startsWith("pre-shared-key:") -> {
                    val indent = line.substringBefore("pre-shared-key:")
                    "${indent}pre-shared-key: \"***MASKED***\""
                }
                else -> line
            }
        }
    }

    fun readAllText(): String {
        synchronized(lock) {
            val f = logFile
            if (f != null && f.exists()) {
                val content = runCatching { f.readText() }.getOrNull()
                if (!content.isNullOrBlank()) return content
            }
            return if (ringBuffer.isEmpty()) "Журнал пуст." else ringBuffer.joinToString("\n")
        }
    }

    fun clear() {
        synchronized(lock) {
            ringBuffer.clear()
            runCatching { logFile?.writeText("") }
            runCatching { rotatedFile?.delete() }
            _logTick.value = _logTick.value + 1
        }
        system("Журнал очищен пользователем")
    }

    fun attachCoreLogObserver() {
        if (coreObserverJob?.isActive == true) return
        coreObserverJob = scope.launch {
            runCatching {
                withClash {
                    setLogObserver(object : ILogObserver {
                        override fun newItem(log: LogMessage) {
                            core("[${log.level.name}] ${log.message}")
                        }
                    })
                }
            }.onFailure {
                system("Не удалось подключить наблюдатель логов ядра Mihomo: ${it.message}", it)
            }
        }
    }

    fun detachCoreLogObserver() {
        coreObserverJob?.cancel()
        coreObserverJob = null
        scope.launch {
            runCatching { withClash { setLogObserver(null) } }
        }
    }
}
