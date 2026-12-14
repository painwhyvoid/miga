package com.github.kr328.clash.warp

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.github.kr328.clash.remote.Remote
import io.github.romanvht.byedpi.services.ServiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.net.ssl.SSLSocketFactory

/**
 * Happ-compatible subscription fetcher, metadata header parser, and server ping tester.
 */
object SubscriptionManager {

    private const val HAPP_USER_AGENT = "Happ/2.1.0"

    private data class FetchResponse(
        val body: String,
        val headers: Map<String, String>,
    )

    suspend fun fetchSubscription(
        context: Context,
        rawUrl: String,
        existingId: String? = null,
        existingTitle: String? = null,
    ): Result<SubscriptionProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val urlStr = rawUrl.trim()
            require(urlStr.startsWith("http://", ignoreCase = true) || urlStr.startsWith("https://", ignoreCase = true)) {
                "Некорректный URL подписки"
            }

            val response = try {
                AppLogger.system("Загрузка подписки напрямую: $urlStr")
                httpGet(urlStr, useSocksFallback = false)
            } catch (directErr: Exception) {
                AppLogger.system("Прямая загрузка подписки не удалась (${directErr.message}), пробую через SOCKS5 127.0.0.1:1080...")
                val store = WarpPreferencesStore(context)
                val strategyCmd = runCatching { store.getState().byedpiStrategyCmd }.getOrDefault("-o1 -a1 -r-5+se")
                val started = ServiceManager.ensureProxyRunning(context, strategyCmd)
                if (started) {
                    delay(200)
                }
                httpGet(urlStr, useSocksFallback = true)
            }

            val headers = response.headers
            val rawTitle = parseProfileTitle(headers["profile-title"])
                ?: existingTitle?.takeIf { it.isNotBlank() }
                ?: runCatching { URL(urlStr).host }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Подписка"
            val parsedTitle = ProxyUriParser.sanitizeProxyName(rawTitle)

            val parsedNodesRaw = ProxyUriParser.parseInput(response.body)
            require(parsedNodesRaw.isNotEmpty()) {
                "В ответе подписки не найдено ни одного поддерживаемого сервера"
            }

            // Ensure node names within this subscription are unique
            val seen = mutableSetOf<String>()
            val nodes = parsedNodesRaw.map { entry ->
                val uniqueName = makeUniqueName(entry.name, seen)
                val finalYaml = if (uniqueName != entry.name) {
                    ProxyUriParser.renameYamlBlock(entry.yamlBlock, uniqueName)
                } else {
                    entry.yamlBlock
                }
                SubscriptionNode(
                    name = uniqueName,
                    protocol = entry.protocol,
                    server = entry.server,
                    port = entry.port,
                    yamlBlock = finalYaml,
                )
            }

            val userInfo = parseUserInfo(headers["subscription-userinfo"])
            val intervalHours = headers["profile-update-interval"]?.trim()?.toIntOrNull()?.coerceIn(1, 720) ?: 24
            val supportUrl = parseHeaderUrl(headers["support-url"])
            val webPageUrl = parseHeaderUrl(headers["profile-web-page-url"])

            val subId = existingId ?: UUID.randomUUID().toString()
            val autoGroupName = "Авто: $parsedTitle"

            AppLogger.system("Подписка \"$parsedTitle\" загружена: ${nodes.size} серверов")
            SubscriptionProfile(
                id = subId,
                url = urlStr,
                title = parsedTitle,
                autoGroupName = autoGroupName,
                uploadBytes = userInfo.upload,
                downloadBytes = userInfo.download,
                totalBytes = userInfo.total,
                expireEpochSec = userInfo.expire,
                updateIntervalHours = intervalHours,
                supportUrl = supportUrl,
                webPageUrl = webPageUrl,
                lastUpdatedMs = System.currentTimeMillis(),
                nodes = nodes,
            )
        }
    }

    suspend fun measurePings(
        context: Context,
        state: WarpAppState,
        subscription: SubscriptionProfile,
    ): Map<String, StoredPingResult> {
        val rawResults = ProxyLatencyTester.measureAll(
            context = context,
            state = state,
            proxyNames = subscription.nodes.map { it.name },
        )
        return rawResults.mapValues { (_, res) -> res.toStored() }
    }

    private fun httpGet(urlStr: String, useSocksFallback: Boolean): FetchResponse {
        var currentUrl = urlStr
        val proxy = if (useSocksFallback) {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 1080))
        } else {
            Proxy.NO_PROXY
        }

        for (redirect in 0..4) {
            val conn = (URL(currentUrl).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("User-Agent", HAPP_USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() }
                        ?: error("HTTP $code redirect without Location header")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    val errText = conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(200).orEmpty()
                    error("HTTP $code ${errText.ifBlank { conn.responseMessage.orEmpty() }}".trim())
                }
                val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val headersMap = linkedMapOf<String, String>()
                conn.headerFields.forEach { (k, values) ->
                    if (k != null && values.isNotEmpty()) {
                        headersMap[k.lowercase()] = values.last()
                    }
                }
                return FetchResponse(body, headersMap)
            } finally {
                conn.disconnect()
            }
        }
        error("Слишком много редиректов")
    }

    private data class UserInfo(
        val upload: Long = 0L,
        val download: Long = 0L,
        val total: Long = 0L,
        val expire: Long = 0L,
    )

    private fun parseUserInfo(header: String?): UserInfo {
        if (header.isNullOrBlank()) return UserInfo()
        var upload = 0L
        var download = 0L
        var total = 0L
        var expire = 0L
        val parts = header.split(';', ',', ' ')
        for (part in parts) {
            val trimmed = part.trim()
            if ('=' !in trimmed) continue
            val k = trimmed.substringBefore('=').trim().lowercase()
            val v = trimmed.substringAfter('=').trim().toLongOrNull() ?: continue
            when (k) {
                "upload" -> upload = v
                "download" -> download = v
                "total" -> total = v
                "expire" -> expire = v
            }
        }
        return UserInfo(upload, download, total, expire)
    }

    private fun parseProfileTitle(rawHeader: String?): String? {
        val raw = rawHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("base64:", ignoreCase = true)) {
            val b64 = raw.substring(7).trim()
            val decoded = runCatching {
                val padded = when (b64.length % 4) {
                    2 -> "$b64=="
                    3 -> "$b64="
                    else -> b64
                }
                String(Base64.decode(padded.replace('-', '+').replace('_', '/'), Base64.DEFAULT), StandardCharsets.UTF_8)
            }.getOrNull()
            return decoded?.trim()?.takeIf { it.isNotEmpty() }
        }
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrElse { raw }
    }

    private fun parseHeaderUrl(rawHeader: String?): String? {
        val raw = rawHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val decoded = if (raw.startsWith("base64:", ignoreCase = true)) {
            parseProfileTitle(raw)
        } else {
            raw
        }
        return decoded?.takeIf {
            it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("tg://", ignoreCase = true)
        }
    }

    private fun makeUniqueName(base: String, seen: MutableSet<String>): String {
        val clean = base.trim().ifEmpty { "Proxy" }
        if (seen.add(clean)) return clean
        var idx = 2
        while (true) {
            val candidate = "$clean ($idx)"
            if (seen.add(candidate)) return candidate
            idx++
        }
    }
}
