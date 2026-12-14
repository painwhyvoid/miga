package com.github.kr328.clash.warp

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.github.kr328.clash.service.store.ServiceStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.warpDataStore: DataStore<Preferences> by preferencesDataStore(name = "warp_mihomo_prefs")

data class ImportedWgProfile(
    val name: String,
    val confContent: String,
    val kind: String = "awg", // "proton" or "awg"
    val patchMode: String? = null,
    val originalPort: Int? = null,
    val cascadeViaWarp: Boolean = false,
)

data class ImportedUriProfile(
    val name: String,
    val uri: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val yamlBlock: String,
    val pingMs: Int? = null,
)

data class SubscriptionNode(
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val yamlBlock: String,
    val pingMs: Int? = null,
    val pingError: String? = null,
)

data class StoredPingResult(
    val delayMs: Int? = null,
    val error: String? = null,
)

data class SubscriptionProfile(
    val id: String,
    val url: String,
    val title: String,
    val autoGroupName: String,
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireEpochSec: Long = 0L,
    val updateIntervalHours: Int = 24,
    val supportUrl: String? = null,
    val webPageUrl: String? = null,
    val lastUpdatedMs: Long = 0L,
    val nodes: List<SubscriptionNode> = emptyList(),
)

data class WarpAppState(
    val autoWarpConf: String? = null,
    val autoWarpPatchMode: String? = null,
    val importedProfiles: List<ImportedWgProfile> = emptyList(),
    val uriProfiles: List<ImportedUriProfile> = emptyList(),
    val subscriptions: List<SubscriptionProfile> = emptyList(),
    val serviceSelections: Map<String, String> = emptyMap(),
    val byedpiCustomDomains: List<String> = emptyList(),
    val vpnCustomDomains: List<String> = emptyList(),
    val ruleProviderUrls: Map<String, String> = DefaultRuleProviders.urls,
    val byedpiStrategyCmd: String = "-o1 -a1 -r-5+se",
    val useDohDns: Boolean = true,
    val enableIpv6: Boolean = false,
    val pingTestUrl: String = DEFAULT_PING_TEST_URL,
    val profilePings: Map<String, StoredPingResult> = emptyMap(),
    val vpnStartTimestampMs: Long = 0L,
    val lastExternalIp: String? = null,
    val bypassedApps: Set<String> = ServiceStore.DEFAULT_RUSSIAN_BYPASS_PACKAGES,
    val warpNodeMode: String = WARP_NODE_FOREIGN,
) {
    companion object {
        const val DEFAULT_PING_TEST_URL = "http://www.gstatic.com/generate_204"
        const val WARP_NODE_FOREIGN = "foreign"
        const val WARP_NODE_DME_ONLY = "dme_only"
    }
}

object DefaultRuleProviders {
    val urls: Map<String, String> = linkedMapOf(
        "private-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/private.mrs",
        "ru-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/category-ru.mrs",
        "whitelist-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/whitelist.mrs",
        "youtube-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/youtube.mrs",
        "telegram-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/telegram.mrs",
        "twitch-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/twitch.mrs",
        "google-deepmind-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/google-deepmind.mrs",
        "discord-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/discord.mrs",
        "ai-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/category-ai-!cn.mrs",
        "meta-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/meta.mrs",
        "soundcloud-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/soundcloud.mrs",
        "tiktok-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/tiktok.mrs",
        "spotify-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/spotify.mrs",
        "twitter-domains" to "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@meta/geo/geosite/twitter.mrs",
        "github-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/github.mrs",
        "google-play-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/google-play.mrs",
        "steam-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/steam.mrs",
        "epicgames-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/epicgames.mrs",
        "riot-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/riot.mrs",
        "origin-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/origin.mrs",
        "faceit-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/faceit.mrs",
        "eft-domains" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geosite/release/mihomo/escapefromtarkov.mrs",
        "private-ip" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geoip/release/mihomo/private.mrs",
        "direct-ip" to "https://cdn.jsdelivr.net/gh/hydraponique/roscomvpn-geoip/release/mihomo/direct.mrs",
    )
}

class WarpPreferencesStore(private val context: Context) {

    private val gson = Gson()

    companion object {
        private val KEY_AUTO_WARP_CONF = stringPreferencesKey("auto_warp_conf")
        private val KEY_AUTO_WARP_PATCH_MODE = stringPreferencesKey("auto_warp_patch_mode")
        private val KEY_IMPORTED_PROFILES = stringPreferencesKey("imported_profiles")
        private val KEY_URI_PROFILES = stringPreferencesKey("uri_profiles")
        private val KEY_SUBSCRIPTIONS = stringPreferencesKey("subscriptions")
        private val KEY_SERVICE_SELECTIONS = stringPreferencesKey("service_selections")
        private val KEY_BYEDPI_DOMAINS = stringPreferencesKey("byedpi_custom_domains")
        private val KEY_VPN_DOMAINS = stringPreferencesKey("vpn_custom_domains")
        private val KEY_RULE_PROVIDER_URLS = stringPreferencesKey("rule_provider_urls")
        private val KEY_BYEDPI_STRATEGY_CMD = stringPreferencesKey("byedpi_strategy_cmd")
        private val KEY_USE_DOH_DNS = booleanPreferencesKey("use_doh_dns")
        private val KEY_ENABLE_IPV6 = booleanPreferencesKey("enable_ipv6")
        private val KEY_PING_TEST_URL = stringPreferencesKey("ping_test_url")
        private val KEY_PROFILE_PINGS = stringPreferencesKey("profile_pings")
        private val KEY_VPN_START_TS = longPreferencesKey("vpn_start_timestamp_ms")
        private val KEY_LAST_EXTERNAL_IP = stringPreferencesKey("last_external_ip")
        private val KEY_BYEDPI_TEST_OPTS = stringPreferencesKey("byedpi_test_options_snapshot")
        private val KEY_BYPASSED_APPS = stringPreferencesKey("bypassed_apps")
        private val KEY_WARP_NODE_MODE = stringPreferencesKey("warp_node_mode")
    }

    val stateFlow: Flow<WarpAppState> = context.warpDataStore.data.map { prefs ->
        val profilesJson = prefs[KEY_IMPORTED_PROFILES]
        val profiles: List<ImportedWgProfile> = if (profilesJson.isNullOrBlank()) {
            emptyList()
        } else {
            gson.fromJson(profilesJson, object : TypeToken<List<ImportedWgProfile>>() {}.type) ?: emptyList()
        }

        val selectionsJson = prefs[KEY_SERVICE_SELECTIONS]
        val selections: Map<String, String> = if (selectionsJson.isNullOrBlank()) {
            emptyMap()
        } else {
            gson.fromJson(selectionsJson, object : TypeToken<Map<String, String>>() {}.type) ?: emptyMap()
        }

        val byedpiDomainsJson = prefs[KEY_BYEDPI_DOMAINS]
        val byedpiDomains: List<String> = if (byedpiDomainsJson.isNullOrBlank()) {
            emptyList()
        } else {
            gson.fromJson(byedpiDomainsJson, object : TypeToken<List<String>>() {}.type) ?: emptyList()
        }

        val vpnDomainsJson = prefs[KEY_VPN_DOMAINS]
        val vpnDomains: List<String> = if (vpnDomainsJson.isNullOrBlank()) {
            emptyList()
        } else {
            gson.fromJson(vpnDomainsJson, object : TypeToken<List<String>>() {}.type) ?: emptyList()
        }

        val urlsJson = prefs[KEY_RULE_PROVIDER_URLS]
        val customUrls: Map<String, String> = if (urlsJson.isNullOrBlank()) {
            DefaultRuleProviders.urls
        } else {
            val parsed: Map<String, String>? = gson.fromJson(urlsJson, object : TypeToken<Map<String, String>>() {}.type)
            DefaultRuleProviders.urls + (parsed ?: emptyMap())
        }

        val uriProfilesJson = prefs[KEY_URI_PROFILES]
        val uriProfiles: List<ImportedUriProfile> = if (uriProfilesJson.isNullOrBlank()) {
            emptyList()
        } else {
            gson.fromJson(uriProfilesJson, object : TypeToken<List<ImportedUriProfile>>() {}.type) ?: emptyList()
        }

        val subsJson = prefs[KEY_SUBSCRIPTIONS]
        val subscriptions: List<SubscriptionProfile> = if (subsJson.isNullOrBlank()) {
            emptyList()
        } else {
            gson.fromJson(subsJson, object : TypeToken<List<SubscriptionProfile>>() {}.type) ?: emptyList()
        }

        val profilePingsJson = prefs[KEY_PROFILE_PINGS]
        val profilePings: Map<String, StoredPingResult> = if (profilePingsJson.isNullOrBlank()) {
            emptyMap()
        } else {
            gson.fromJson(profilePingsJson, object : TypeToken<Map<String, StoredPingResult>>() {}.type) ?: emptyMap()
        }

        val bypassedAppsJson = prefs[KEY_BYPASSED_APPS]
        val bypassedApps: Set<String> = if (bypassedAppsJson.isNullOrBlank()) {
            ServiceStore.DEFAULT_RUSSIAN_BYPASS_PACKAGES
        } else {
            gson.fromJson<Set<String>>(bypassedAppsJson, object : TypeToken<Set<String>>() {}.type)
                ?: ServiceStore.DEFAULT_RUSSIAN_BYPASS_PACKAGES
        }

        WarpAppState(
            autoWarpConf = prefs[KEY_AUTO_WARP_CONF],
            autoWarpPatchMode = prefs[KEY_AUTO_WARP_PATCH_MODE],
            importedProfiles = profiles,
            uriProfiles = uriProfiles,
            subscriptions = subscriptions,
            serviceSelections = selections,
            byedpiCustomDomains = byedpiDomains,
            vpnCustomDomains = vpnDomains,
            ruleProviderUrls = customUrls,
            byedpiStrategyCmd = prefs[KEY_BYEDPI_STRATEGY_CMD]?.takeIf { it.isNotBlank() } ?: "-o1 -a1 -r-5+se",
            useDohDns = prefs[KEY_USE_DOH_DNS] ?: true,
            enableIpv6 = prefs[KEY_ENABLE_IPV6] ?: false,
            pingTestUrl = prefs[KEY_PING_TEST_URL]?.takeIf { it.isNotBlank() } ?: WarpAppState.DEFAULT_PING_TEST_URL,
            profilePings = profilePings,
            vpnStartTimestampMs = prefs[KEY_VPN_START_TS] ?: 0L,
            lastExternalIp = prefs[KEY_LAST_EXTERNAL_IP],
            bypassedApps = bypassedApps,
            warpNodeMode = prefs[KEY_WARP_NODE_MODE]?.takeIf { it.isNotBlank() } ?: WarpAppState.WARP_NODE_FOREIGN,
        )
    }

    suspend fun getState(): WarpAppState = stateFlow.first()

    suspend fun saveAutoWarpConf(
        conf: String,
        patchMode: String? = AwgPatchMode.QUIC_31.id,
        source: String = "WARP",
    ) {
        context.warpDataStore.edit { prefs ->
            val oldMode = prefs[KEY_AUTO_WARP_PATCH_MODE]
            val oldLen = prefs[KEY_AUTO_WARP_CONF]?.length ?: 0
            prefs[KEY_AUTO_WARP_CONF] = conf
            if (patchMode != null) {
                prefs[KEY_AUTO_WARP_PATCH_MODE] = patchMode
            }
            AppLogger.settingChange("auto_warp_conf_len", oldLen, conf.length, source)
            if (patchMode != null) {
                AppLogger.settingChange("auto_warp_patch_mode", oldMode, patchMode, source)
            }
        }
    }

    suspend fun clearAutoWarpConf(source: String = "UI") {
        context.warpDataStore.edit { prefs ->
            val had = prefs[KEY_AUTO_WARP_CONF] != null
            prefs.remove(KEY_AUTO_WARP_CONF)
            prefs.remove(KEY_AUTO_WARP_PATCH_MODE)
            AppLogger.settingChange("auto_warp_conf", had, false, source)
        }
    }

    suspend fun addOrUpdateProfile(profile: ImportedWgProfile, source: String = "UI") {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_IMPORTED_PROFILES]?.let {
                gson.fromJson<List<ImportedWgProfile>>(it, object : TypeToken<List<ImportedWgProfile>>() {}.type)
            }?.toMutableList() ?: mutableListOf()
            val idx = current.indexOfFirst { it.name == profile.name }
            val oldMode = if (idx >= 0) current[idx].patchMode else null
            if (idx >= 0) current[idx] = profile else current.add(profile)
            prefs[KEY_IMPORTED_PROFILES] = gson.toJson(current)
            AppLogger.settingChange("profile[${profile.name}]", oldMode ?: "none", "${profile.kind}:${profile.patchMode ?: "raw"}", source)
        }
    }

    suspend fun removeProfile(name: String, source: String = "UI") {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_IMPORTED_PROFILES]?.let {
                gson.fromJson<List<ImportedWgProfile>>(it, object : TypeToken<List<ImportedWgProfile>>() {}.type)
            }?.filterNot { it.name == name } ?: emptyList()
            prefs[KEY_IMPORTED_PROFILES] = gson.toJson(current)
            AppLogger.settingChange("profile_removed", name, "deleted", source)
        }
    }

    suspend fun addOrUpdateUriProfile(profile: ImportedUriProfile) {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_URI_PROFILES]?.let {
                gson.fromJson<List<ImportedUriProfile>>(it, object : TypeToken<List<ImportedUriProfile>>() {}.type)
            }?.toMutableList() ?: mutableListOf()
            val idx = current.indexOfFirst { it.name == profile.name }
            if (idx >= 0) current[idx] = profile else current.add(profile)
            prefs[KEY_URI_PROFILES] = gson.toJson(current)
        }
    }

    suspend fun removeUriProfile(name: String) {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_URI_PROFILES]?.let {
                gson.fromJson<List<ImportedUriProfile>>(it, object : TypeToken<List<ImportedUriProfile>>() {}.type)
            }?.filterNot { it.name == name } ?: emptyList()
            prefs[KEY_URI_PROFILES] = gson.toJson(current)
        }
    }

    suspend fun addOrUpdateSubscription(sub: SubscriptionProfile) {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_SUBSCRIPTIONS]?.let {
                gson.fromJson<List<SubscriptionProfile>>(it, object : TypeToken<List<SubscriptionProfile>>() {}.type)
            }?.toMutableList() ?: mutableListOf()
            val idx = current.indexOfFirst { it.id == sub.id || it.url == sub.url }
            if (idx >= 0) current[idx] = sub else current.add(sub)
            prefs[KEY_SUBSCRIPTIONS] = gson.toJson(current)
        }
    }

    suspend fun removeSubscription(id: String) {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_SUBSCRIPTIONS]?.let {
                gson.fromJson<List<SubscriptionProfile>>(it, object : TypeToken<List<SubscriptionProfile>>() {}.type)
            }?.filterNot { it.id == id } ?: emptyList()
            prefs[KEY_SUBSCRIPTIONS] = gson.toJson(current)
        }
    }

    suspend fun updateSubscriptionPings(id: String, pingsByNodeName: Map<String, Int>) {
        updateSubscriptionPingResults(
            id,
            pingsByNodeName.mapValues { (_, v) ->
                if (v > 0) StoredPingResult(delayMs = v) else StoredPingResult(delayMs = -1, error = "Таймаут")
            }
        )
    }

    suspend fun updateSubscriptionPingResults(id: String, resultsByNodeName: Map<String, StoredPingResult>) {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_SUBSCRIPTIONS]?.let {
                gson.fromJson<List<SubscriptionProfile>>(it, object : TypeToken<List<SubscriptionProfile>>() {}.type)
            }?.toMutableList() ?: return@edit
            val idx = current.indexOfFirst { it.id == id }
            if (idx < 0) return@edit
            val sub = current[idx]
            val updatedNodes = sub.nodes.map { node ->
                val measured = resultsByNodeName[node.name]
                if (measured != null) {
                    node.copy(
                        pingMs = measured.delayMs ?: -1,
                        pingError = measured.error,
                    )
                } else {
                    node
                }
            }
            current[idx] = sub.copy(nodes = updatedNodes)
            prefs[KEY_SUBSCRIPTIONS] = gson.toJson(current)
        }
    }

    suspend fun savePingTestUrl(url: String, source: String = "UI") {
        val clean = url.trim().ifEmpty { WarpAppState.DEFAULT_PING_TEST_URL }
        context.warpDataStore.edit { prefs ->
            val oldVal = prefs[KEY_PING_TEST_URL] ?: WarpAppState.DEFAULT_PING_TEST_URL
            prefs[KEY_PING_TEST_URL] = clean
            AppLogger.settingChange("ping_test_url", oldVal, clean, source)
        }
    }

    suspend fun saveProfilePings(updates: Map<String, StoredPingResult>) {
        if (updates.isEmpty()) return
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_PROFILE_PINGS]?.let {
                gson.fromJson<MutableMap<String, StoredPingResult>>(
                    it,
                    object : TypeToken<MutableMap<String, StoredPingResult>>() {}.type
                )
            } ?: mutableMapOf()
            current.putAll(updates)
            prefs[KEY_PROFILE_PINGS] = gson.toJson(current)
        }
    }

    suspend fun saveServiceSelection(groupName: String, channelName: String, source: String = "Routing") {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_SERVICE_SELECTIONS]?.let {
                gson.fromJson<MutableMap<String, String>>(it, object : TypeToken<MutableMap<String, String>>() {}.type)
            } ?: mutableMapOf()
            val oldVal = current[groupName]
            current[groupName] = channelName
            prefs[KEY_SERVICE_SELECTIONS] = gson.toJson(current)
            AppLogger.settingChange("route[$groupName]", oldVal ?: "default", channelName, source)
        }
    }

    suspend fun saveByedpiCustomDomains(domains: List<String>, source: String = "UI") {
        val clean = domains.map { d -> d.trim() }.filter { d -> d.isNotEmpty() }
        context.warpDataStore.edit { prefs ->
            val oldCount = prefs[KEY_BYEDPI_DOMAINS]?.let {
                gson.fromJson<List<String>>(it, object : TypeToken<List<String>>() {}.type)?.size
            } ?: 0
            prefs[KEY_BYEDPI_DOMAINS] = gson.toJson(clean)
            AppLogger.settingChange("byedpi_custom_domains_count", oldCount, clean.size, source)
        }
    }

    suspend fun saveVpnCustomDomains(domains: List<String>, source: String = "UI") {
        val clean = domains.map { d -> d.trim() }.filter { d -> d.isNotEmpty() }
        context.warpDataStore.edit { prefs ->
            val oldCount = prefs[KEY_VPN_DOMAINS]?.let {
                gson.fromJson<List<String>>(it, object : TypeToken<List<String>>() {}.type)?.size
            } ?: 0
            prefs[KEY_VPN_DOMAINS] = gson.toJson(clean)
            AppLogger.settingChange("vpn_custom_domains_count", oldCount, clean.size, source)
        }
    }

    suspend fun saveRuleProviderUrls(urls: Map<String, String>, source: String = "Settings") {
        context.warpDataStore.edit { prefs ->
            val oldSize = prefs[KEY_RULE_PROVIDER_URLS]?.length ?: 0
            val json = gson.toJson(urls)
            prefs[KEY_RULE_PROVIDER_URLS] = json
            AppLogger.settingChange("rule_provider_urls_len", oldSize, json.length, source)
        }
    }

    suspend fun saveByedpiStrategyCmd(cmd: String, source: String = "ByeDPI") {
        context.warpDataStore.edit { prefs ->
            val oldCmd = prefs[KEY_BYEDPI_STRATEGY_CMD] ?: "-o1 -a1 -r-5+se"
            prefs[KEY_BYEDPI_STRATEGY_CMD] = cmd
            AppLogger.settingChange("byedpi_strategy_cmd", oldCmd, cmd, source)
        }
    }

    suspend fun saveUseDohDns(useDoh: Boolean, source: String = "Settings") {
        context.warpDataStore.edit { prefs ->
            val oldVal = prefs[KEY_USE_DOH_DNS] ?: true
            prefs[KEY_USE_DOH_DNS] = useDoh
            AppLogger.settingChange("use_doh_dns", oldVal, useDoh, source)
        }
    }

    suspend fun saveEnableIpv6(enableIpv6: Boolean, source: String = "Settings") {
        context.warpDataStore.edit { prefs ->
            val oldVal = prefs[KEY_ENABLE_IPV6] ?: false
            prefs[KEY_ENABLE_IPV6] = enableIpv6
            AppLogger.settingChange("enable_ipv6", oldVal, enableIpv6, source)
        }
    }

    suspend fun saveVpnStartTimestampMs(timestampMs: Long, source: String = "VPN") {
        context.warpDataStore.edit { prefs ->
            val oldTs = prefs[KEY_VPN_START_TS] ?: 0L
            prefs[KEY_VPN_START_TS] = timestampMs
            AppLogger.settingChange("vpn_start_timestamp_ms", oldTs, timestampMs, source)
        }
    }

    suspend fun saveLastExternalIp(ip: String?, source: String = "VPN") {
        context.warpDataStore.edit { prefs ->
            val clean = ip?.trim()?.takeIf { it.isNotEmpty() }
            if (clean == null) {
                prefs.remove(KEY_LAST_EXTERNAL_IP)
            } else {
                prefs[KEY_LAST_EXTERNAL_IP] = clean
            }
            AppLogger.settingChange("last_external_ip", "cached", clean ?: "cleared", source)
        }
    }

    suspend fun clearVpnSession(source: String = "VPN") {
        context.warpDataStore.edit { prefs ->
            prefs.remove(KEY_VPN_START_TS)
            prefs.remove(KEY_LAST_EXTERNAL_IP)
            AppLogger.settingChange("vpn_session", "active", "cleared", source)
        }
    }

    suspend fun saveByeDpiTestOptionsSnapshot(snapshot: String, source: String = "ByeDpiOptions") {
        context.warpDataStore.edit { prefs ->
            val oldVal = prefs[KEY_BYEDPI_TEST_OPTS] ?: ""
            prefs[KEY_BYEDPI_TEST_OPTS] = snapshot
            if (oldVal != snapshot) {
                AppLogger.settingChange("byedpi_test_options", oldVal, snapshot, source)
            }
        }
    }

    suspend fun updateProfileCascade(name: String, cascadeViaWarp: Boolean, source: String = "UI") {
        context.warpDataStore.edit { prefs ->
            val current = prefs[KEY_IMPORTED_PROFILES]?.let {
                gson.fromJson<List<ImportedWgProfile>>(it, object : TypeToken<List<ImportedWgProfile>>() {}.type)
            }?.toMutableList() ?: return@edit
            val idx = current.indexOfFirst { it.name == name }
            if (idx >= 0) {
                val oldVal = current[idx].cascadeViaWarp
                current[idx] = current[idx].copy(cascadeViaWarp = cascadeViaWarp)
                prefs[KEY_IMPORTED_PROFILES] = gson.toJson(current)
                AppLogger.settingChange("profile[$name].cascadeViaWarp", oldVal, cascadeViaWarp, source)
            }
        }
    }

    suspend fun saveWarpNodeMode(mode: String, source: String = "WARP") {
        val normalized = if (mode == WarpAppState.WARP_NODE_DME_ONLY) {
            WarpAppState.WARP_NODE_DME_ONLY
        } else {
            WarpAppState.WARP_NODE_FOREIGN
        }
        context.warpDataStore.edit { prefs ->
            val oldVal = prefs[KEY_WARP_NODE_MODE] ?: WarpAppState.WARP_NODE_FOREIGN
            prefs[KEY_WARP_NODE_MODE] = normalized
            if (oldVal != normalized) {
                AppLogger.settingChange("warp_node_mode", oldVal, normalized, source)
            }
        }
    }

    suspend fun saveBypassedApps(packages: Set<String>, source: String = "SplitTunnel") {
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        context.warpDataStore.edit { prefs ->
            val oldCount = prefs[KEY_BYPASSED_APPS]?.let {
                gson.fromJson<Set<String>>(it, object : TypeToken<Set<String>>() {}.type)?.size
            } ?: ServiceStore.DEFAULT_RUSSIAN_BYPASS_PACKAGES.size
            prefs[KEY_BYPASSED_APPS] = gson.toJson(clean)
            AppLogger.settingChange("bypassed_apps_count", oldCount, clean.size, source)
        }
        runCatching {
            ServiceStore(context).russianBypassPackages = clean
        }.onFailure { e ->
            AppLogger.system("Ошибка синхронизации ServiceStore.russianBypassPackages: ${e.message}")
        }
    }
}
