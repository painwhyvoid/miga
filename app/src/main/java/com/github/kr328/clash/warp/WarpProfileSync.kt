package com.github.kr328.clash.warp

import android.content.Context
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.remote.Broadcasts
import com.github.kr328.clash.remote.Remote
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.pendingDir
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.UUID

/**
 * Generates the unified Mihomo YAML from WarpAppState, writes config.yaml,
 * registers/updates the profile in ClashMetaForAndroid's Room database,
 * compiles/validates it via commit(), activates it, ensures external-controller
 * (127.0.0.1:9090), and synchronizes all active route selectors when VPN runs.
 */
object WarpProfileSync {
    private const val PROFILE_NAME = "MIGA"
    private const val LEGACY_PROFILE_NAME = "WarpMihomo"

    suspend fun syncProfile(context: Context, state: WarpAppState): String {
        AppLogger.init(context)
        var disabledProviders = emptySet<String>()
        var yaml = MihomoConfigBuilder.buildYaml(state, disabledProviders)
        AppLogger.core("Сгенерирован config.yaml:\n${AppLogger.maskYamlSecrets(yaml)}")

        // Ensure Mihomo REST API stays enabled even though CMFA strips external-controller from config.yaml
        runCatching {
            withClash {
                val override = queryOverride(Clash.OverrideSlot.Persist)
                if (override.externalController != "127.0.0.1:9090") {
                    override.externalController = "127.0.0.1:9090"
                    patchOverride(Clash.OverrideSlot.Persist, override)
                    AppLogger.core("Включен external-controller 127.0.0.1:9090 в OverrideSlot.Persist")
                }
            }
        }.onFailure {
            AppLogger.core("Предупреждение настройки OverrideSlot.Persist: ${it.message}", it)
        }

        val wasRunning = Remote.broadcasts.clashRunning
        var profileLoadedSignal: CompletableDeferred<Unit>? = null
        var observer: Broadcasts.Observer? = null
        if (wasRunning) {
            val signal = CompletableDeferred<Unit>()
            profileLoadedSignal = signal
            observer = object : Broadcasts.Observer {
                override fun onServiceRecreated() = Unit
                override fun onStarted() = Unit
                override fun onStopped(cause: String?) {
                    signal.complete(Unit)
                }
                override fun onProfileChanged() = Unit
                override fun onProfileUpdateCompleted(uuid: UUID?) = Unit
                override fun onProfileUpdateFailed(uuid: UUID?, reason: String?) = Unit
                override fun onProfileLoaded() {
                    signal.complete(Unit)
                }
            }
            Remote.broadcasts.addObserver(observer)
        }

        var importedConfigPath: String? = null
        try {
            withProfile {
                queryAll().filter { it.name == LEGACY_PROFILE_NAME }.forEach { legacy ->
                    runCatching { delete(legacy.uuid) }
                }
                val existing = queryAll().firstOrNull { it.name == PROFILE_NAME }
                val uuid = if (existing != null) {
                    val patched = runCatching {
                        patch(existing.uuid, PROFILE_NAME, "", 0L, null)
                        existing.uuid
                    }.getOrNull()
                    if (patched != null) {
                        AppLogger.system("Обновляется существующий профиль $PROFILE_NAME ($patched)")
                        patched
                    } else {
                        runCatching { delete(existing.uuid) }
                        val created = create(Profile.Type.File, PROFILE_NAME)
                        AppLogger.system("Пересоздан профиль $PROFILE_NAME ($created)")
                        created
                    }
                } else {
                    val created = create(Profile.Type.File, PROFILE_NAME)
                    AppLogger.system("Создан новый профиль $PROFILE_NAME ($created)")
                    created
                }

                suspend fun writeAndCommit(candidateYaml: String) {
                    withContext(Dispatchers.IO) {
                        val dir = context.pendingDir.resolve(uuid.toString())
                        dir.mkdirs()
                        dir.resolve("config.yaml").writeText(candidateYaml)
                    }
                    commit(uuid)
                }

                try {
                    writeAndCommit(yaml)
                } catch (commitErr: Throwable) {
                    AppLogger.core("Ошибка первичной компиляции (${commitErr.message}); проверяю доступность rule-providers...", commitErr)
                    val broken = probeBrokenRuleProviders(context, uuid, state.ruleProviderUrls)
                    if (broken.isNotEmpty()) {
                        disabledProviders = broken
                        AppLogger.core("Отключены недоступные .mrs провайдеры (fallback на доменные правила): ${broken.joinToString(", ")}")
                        yaml = MihomoConfigBuilder.buildYaml(state, disabledProviders)
                        writeAndCommit(yaml)
                    } else {
                        throw commitErr
                    }
                }

                ProxyLatencyTester.markConfigReloaded()
                AppLogger.core("Профиль $uuid успешно скомпилирован (commit)")

                val updated = queryByUUID(uuid)
                    ?: error("Профиль $PROFILE_NAME ($uuid) не найден в базе после commit")
                if (queryActive()?.uuid != uuid) {
                    setActive(updated)
                }
                AppLogger.system("Профиль $PROFILE_NAME ($uuid) установлен активным")
                importedConfigPath = context.importedDir.resolve(uuid.toString()).resolve("config.yaml").absolutePath
            }
        } catch (e: Throwable) {
            AppLogger.core("Ошибка синхронизации/компиляции профиля Mihomo: ${e.message}", e)
            throw e
        } finally {
            observer?.let { Remote.broadcasts.removeObserver(it) }
        }

        syncActiveRoutes(
            state = state,
            importedConfigPath = importedConfigPath,
            profileLoadedSignal = profileLoadedSignal,
            wasRunning = wasRunning,
        )
        return yaml
    }

    suspend fun syncActiveRoutesAfterStart(state: WarpAppState) {
        if (!MihomoApiClient.waitControllerReachable(timeoutMs = 3000L)) {
            AppLogger.core("REST API 127.0.0.1:9090 не ответил после старта VPN для синхронизации маршрутов")
            return
        }
        applySelectorsEverywhere(state)
    }

    private suspend fun syncActiveRoutes(
        state: WarpAppState,
        importedConfigPath: String?,
        profileLoadedSignal: CompletableDeferred<Unit>?,
        wasRunning: Boolean,
    ) {
        val activeNow = wasRunning || Remote.broadcasts.clashRunning || MihomoApiClient.isControllerReachable()
        if (!activeNow) {
            val channels = MihomoConfigBuilder.availableChannels(state)
            runCatching {
                withClash {
                    for (cat in MihomoConfigBuilder.categories) {
                        val target = MihomoConfigBuilder.effectiveChannel(cat, state.serviceSelections, channels)
                        patchSelector(cat.groupName, target)
                    }
                }
            }
            return
        }

        if (profileLoadedSignal != null) {
            val loaded = withTimeoutOrNull(3500L) { profileLoadedSignal.await() }
            if (loaded == null) {
                AppLogger.core("Таймаут ожидания ACTION_PROFILE_LOADED; продолжаю синхронизацию через REST API")
            }
        }

        // Best-effort PUT /configs?force=true (embedded CMFA core disables /configs, so non-2xx is ignored safely)
        if (!importedConfigPath.isNullOrBlank()) {
            MihomoApiClient.reloadConfigs(importedConfigPath)
        }

        if (!MihomoApiClient.waitControllerReachable(timeoutMs = 3000L)) {
            AppLogger.core("REST API 127.0.0.1:9090 недоступен после обновления конфига")
            return
        }
        applySelectorsEverywhere(state)
    }

    private suspend fun applySelectorsEverywhere(state: WarpAppState) {
        val channels = MihomoConfigBuilder.availableChannels(state)
        var okCount = 0
        for (cat in MihomoConfigBuilder.categories) {
            val target = MihomoConfigBuilder.effectiveChannel(cat, state.serviceSelections, channels)
            runCatching {
                withClash {
                    patchSelector(cat.groupName, target)
                }
            }
            val apiRes = MihomoApiClient.switchProxy(cat.groupName, target)
            if (apiRes.isSuccess) {
                okCount++
            } else {
                AppLogger.core("Не удалось синхронизировать ${cat.groupName} -> $target: ${apiRes.exceptionOrNull()?.message}")
            }
        }
        AppLogger.core("Синхронизация маршрутов после обновления конфига: $okCount/${MihomoConfigBuilder.categories.size} групп")
    }

    private suspend fun probeBrokenRuleProviders(
        context: Context,
        uuid: UUID,
        urls: Map<String, String>,
    ): Set<String> = withContext(Dispatchers.IO) {
        val broken = mutableSetOf<String>()
        val importedRulesDir = context.importedDir.resolve(uuid.toString()).resolve("ruleset")
        val pendingRulesDir = context.pendingDir.resolve(uuid.toString()).resolve("ruleset")

        for ((name, rawUrl) in urls) {
            val importedFile = importedRulesDir.resolve("$name.mrs")
            val pendingFile = pendingRulesDir.resolve("$name.mrs")
            if ((importedFile.exists() && importedFile.length() > 0L) ||
                (pendingFile.exists() && pendingFile.length() > 0L)
            ) {
                continue
            }
            val reachable = runCatching {
                val conn = (URL(rawUrl).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 2500
                    readTimeout = 2500
                    setRequestProperty("Connection", "close")
                }
                try {
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)

            if (!reachable) {
                broken.add(name)
            }
        }
        broken
    }
}
