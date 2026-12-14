package com.github.kr328.clash.warp

import android.content.Context
import android.os.SystemClock
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.remote.Remote
import com.google.gson.JsonParser
import io.github.romanvht.byedpi.services.ServiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Measures real end-to-end HTTP GET latency through any Mihomo proxy channel
 * (Auto-WARP, Proton-WG, AmneziaWG, VLESS, HY2, TUIC, SS, Trojan, ByeByeDPI,
 * and subscription servers).
 *
 * When VPN is running, queries the live REST API on 127.0.0.1:9090 directly.
 * When VPN is stopped, temporarily boots a headless (tun.enable = false) Mihomo
 * core instance in the app process, probes GET /proxies/{name}/delay via
 * OkHttpClient(Proxy.NO_PROXY), and shuts down the temporary core afterward.
 */
object ProxyLatencyTester {

    sealed class PingResult {
        data class Success(val delayMs: Int) : PingResult()
        data class Error(val reason: String) : PingResult()

        fun toStored(): StoredPingResult = when (this) {
            is Success -> StoredPingResult(delayMs = delayMs, error = null)
            is Error -> StoredPingResult(delayMs = -1, error = reason)
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val testMutex = Mutex()

    @Volatile
    private var reloadCooldownUntilMs: Long = 0L

    fun markConfigReloaded() {
        reloadCooldownUntilMs = SystemClock.elapsedRealtime() + 1500L
    }

    fun remainingCooldownMs(): Long {
        return (reloadCooldownUntilMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    suspend fun measureSingle(
        context: Context,
        state: WarpAppState,
        proxyName: String,
    ): PingResult {
        val results = measureAll(context, state, listOf(proxyName))
        return results[proxyName] ?: PingResult.Error("Нет ответа")
    }

    suspend fun measureAll(
        context: Context,
        state: WarpAppState,
        proxyNames: List<String>,
        onResult: (proxyName: String, result: PingResult) -> Unit = { _, _ -> },
    ): Map<String, PingResult> {
        val targets = proxyNames.distinct().filter { it.isNotBlank() }
        if (targets.isEmpty()) return emptyMap()

        val testUrl = state.pingTestUrl.trim().ifEmpty { WarpAppState.DEFAULT_PING_TEST_URL }
        val hostLabel = runCatching { URL(testUrl).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: testUrl

        return testMutex.withLock {
            withMihomoController(context, state, targets) {
                val semaphore = Semaphore(permits = 5)
                coroutineScope {
                    targets.map { name ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val res = probeSingleProxy(name, testUrl)
                                when (res) {
                                    is PingResult.Success -> AppLogger.ping(
                                        "HTTP GET через \"$name\" ($hostLabel): ${res.delayMs} ms"
                                    )
                                    is PingResult.Error -> AppLogger.ping(
                                        "HTTP GET через \"$name\" ($hostLabel): Ошибка (${res.reason})"
                                    )
                                }
                                onResult(name, res)
                                name to res
                            }
                        }
                    }.awaitAll().toMap()
                }
            }
        }
    }

    private suspend fun <T> withMihomoController(
        context: Context,
        state: WarpAppState,
        targetNames: List<String>,
        block: suspend () -> T,
    ): T {
        val cd = remainingCooldownMs()
        if (cd > 0) {
            AppLogger.ping("Ожидание стабилизации ядра после перезагрузки конфига (${cd} ms)...")
            delay(cd)
        }

        val needsByeDpi = targetNames.any { it == MihomoConfigBuilder.PROXY_BYEDPI }
        var startedTempByeDpi = false
        if (needsByeDpi) {
            val alreadyUp = io.github.romanvht.byedpi.services.appStatus.first ==
                io.github.romanvht.byedpi.data.AppStatus.Running
            val started = runCatching {
                ServiceManager.ensureProxyRunning(context, state.byedpiStrategyCmd)
            }.getOrDefault(false)
            if (started) {
                if (!alreadyUp) startedTempByeDpi = true
                delay(200)
            }
        }

        val liveAlreadyRunning = Remote.broadcasts.clashRunning || isControllerReady()
        if (liveAlreadyRunning) {
            if (!isControllerReady()) {
                for (attempt in 0 until 30) {
                    delay(100)
                    if (isControllerReady()) break
                }
            }
            return try {
                block()
            } finally {
                if (startedTempByeDpi && !Remote.broadcasts.clashRunning) {
                    runCatching { ServiceManager.waitStop() }
                }
            }
        }

        // Start temporary headless Mihomo core (tun.enable = false) on 127.0.0.1:9090
        val tempDir = File(context.cacheDir, "ping_headless_core")
        var loadedHeadless = false
        try {
            withContext(Dispatchers.IO) {
                tempDir.mkdirs()
                val yaml = MihomoConfigBuilder.buildHeadlessPingYaml(state)
                File(tempDir, "config.yaml").writeText(yaml)

                val override = Clash.queryOverride(Clash.OverrideSlot.Session)
                override.externalController = "127.0.0.1:9090"
                Clash.patchOverride(Clash.OverrideSlot.Session, override)
            }

            AppLogger.ping("Временный запуск безголового ядра Mihomo (tun=false) для GET-пинга...")
            Clash.load(tempDir).await()
            loadedHeadless = true

            // Poll GET http://127.0.0.1:9090/version (100ms step, up to 3 seconds) until 200 OK
            var ready = false
            for (attempt in 0 until 30) {
                if (isControllerReady()) {
                    ready = true
                    break
                }
                delay(100)
            }
            if (!ready) {
                AppLogger.ping("REST API 127.0.0.1:9090 не ответил 200 OK за 3с, пробую выполнить GET-тест...")
            }
            return block()
        } finally {
            if (loadedHeadless) {
                withContext(Dispatchers.IO) {
                    runCatching { Clash.reset() }
                    runCatching { Clash.clearOverride(Clash.OverrideSlot.Session) }
                    runCatching { tempDir.deleteRecursively() }
                }
                AppLogger.ping("Временное безголовое ядро Mihomo остановлено")
            } else {
                withContext(Dispatchers.IO) {
                    runCatching { Clash.clearOverride(Clash.OverrideSlot.Session) }
                    runCatching { tempDir.deleteRecursively() }
                }
            }
            if (startedTempByeDpi && !Remote.broadcasts.clashRunning) {
                runCatching { ServiceManager.waitStop() }
            }
        }
    }

    private suspend fun isControllerReady(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://127.0.0.1:9090/version")
                .get()
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun probeSingleProxy(proxyName: String, testUrl: String): PingResult {
        val mihomoName = ProxyUriParser.sanitizeProxyName(proxyName)
        val encodedName = URLEncoder.encode(mihomoName, "UTF-8").replace("+", "%20")
        val encodedUrl = URLEncoder.encode(testUrl, "UTF-8")
        val endpoint = "http://127.0.0.1:9090/proxies/$encodedName/delay?timeout=5000&url=$encodedUrl"

        val request = Request.Builder()
            .url(endpoint)
            .get()
            .build()

        var lastError: PingResult.Error? = null
        for (attempt in 0..1) {
            try {
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    val body = response.body?.string().orEmpty()
                    if (code == 200 && body.isNotBlank()) {
                        val delayVal = runCatching {
                            JsonParser.parseString(body).asJsonObject.get("delay")?.asInt
                        }.getOrNull()
                        if (delayVal != null && delayVal > 0) {
                            return PingResult.Success(delayVal)
                        }
                        return PingResult.Error("Некорректный ответ")
                    }
                    val msg = extractErrorMessage(body)
                    return when (code) {
                        408, 504 -> PingResult.Error("Таймаут / Блокировка DPI")
                        503 -> PingResult.Error(msg ?: "Прокси недоступен (503)")
                        404 -> PingResult.Error("Прокси не найден в конфиге")
                        else -> PingResult.Error(msg ?: "HTTP $code")
                    }
                }
            } catch (_: SocketTimeoutException) {
                return PingResult.Error("Таймаут / Блокировка DPI")
            } catch (e: java.io.IOException) {
                lastError = PingResult.Error(e.message ?: "Ошибка потока")
                if (attempt == 0 && e.message?.contains("unexpected end of stream", ignoreCase = true) == true) {
                    runCatching { Thread.sleep(600) }
                    continue
                }
                return lastError
            } catch (e: Exception) {
                return PingResult.Error(e.message ?: "Ошибка соединения")
            }
        }
        return lastError ?: PingResult.Error("Ошибка соединения")
    }

    private fun extractErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            JsonParser.parseString(body).asJsonObject.get("message")?.asString?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
