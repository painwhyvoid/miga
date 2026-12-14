package com.github.kr328.clash.warp

/**
 * Builds the unified Mihomo YAML configuration combining:
 * - Auto-WARP (from warpscout)
 * - Imported .conf WireGuard/AmneziaWG profiles (patched via WgToMihomoConverter)
 * - Standalone URI proxies and Happ-style subscriptions (Stage 2)
 * - ByeByeDPI local SOCKS5 proxy (127.0.0.1:1080)
 * - Two-contour DNS (Russian domains -> Yandex DoT/77.88.8.8, foreign -> DoH via VPN/ByeDPI)
 * - Auto-blocking QUIC (UDP 443) for YouTube routed via ByeByeDPI (without blocking UDP for AI or VPN)
 * - Auto-updating roscomvpn-geosite / meta-rules-dat rule-providers (12h interval = 43200s)
 */
object MihomoConfigBuilder {

    const val PROXY_AUTO_WARP = "Auto-WARP"
    const val PROXY_BYEDPI = "ByeByeDPI (без VPN)"
    const val PROXY_DIRECT = "DIRECT"
    const val GROUP_ACTIVE_VPN = "ActiveVPN"
    const val RULE_PROVIDER_INTERVAL_SEC = 43200 // 12 часов

    data class ServiceCategory(
        val groupName: String,
        val displayName: String,
        val subtitle: String,
        val defaultChannel: String = PROXY_AUTO_WARP,
    )

    val categories: List<ServiceCategory> = listOf(
        ServiceCategory("YouTube", "YouTube", "Видео, Shorts, API", PROXY_BYEDPI),
        ServiceCategory("Telegram", "Telegram", "Сообщения и звонки", PROXY_AUTO_WARP),
        ServiceCategory("Discord", "Discord", "Голос, чат, медиа", PROXY_BYEDPI),
        ServiceCategory("AI", "AI (Gemini, ChatGPT, OpenAI)", "Нейросети и API", PROXY_AUTO_WARP),
        ServiceCategory("Meta", "Instagram / Facebook / Meta", "Соцсети Meta", PROXY_AUTO_WARP),
        ServiceCategory("SoundCloud", "SoundCloud", "Музыка и стриминг", PROXY_AUTO_WARP),
        ServiceCategory("TikTok", "TikTok", "Видео и CDN", PROXY_AUTO_WARP),
        ServiceCategory("Twitch", "Twitch", "Стримы, чат и CDN", PROXY_AUTO_WARP),
        ServiceCategory("Spotify", "Spotify", "Музыка и подкасты", PROXY_AUTO_WARP),
        ServiceCategory("X (Twitter)", "X (Twitter)", "Лента, медиа и t.co", PROXY_AUTO_WARP),
        ServiceCategory("GitHub", "GitHub", "Репозитории и релизы", PROXY_DIRECT),
        ServiceCategory("GooglePlay", "Google Play", "Магазин приложений", PROXY_AUTO_WARP),
        ServiceCategory("ByeDPIList", "Свой список 1 (byedpi.list)", "Пользовательские домены для ByeByeDPI", PROXY_BYEDPI),
        ServiceCategory("VpnCustomList", "Свой список 2 (vpn-custom.list)", "Пользовательские домены для VPN", PROXY_AUTO_WARP),
        ServiceCategory("Speedtest", "Speedtest", "speedtest.net, fast.com, speed.cloudflare.com", PROXY_AUTO_WARP),
        ServiceCategory("Games", "Игры", "Steam, Epic, Riot, Origin, EFT", PROXY_DIRECT),
        ServiceCategory("World", "Остальной зарубежный мир", "Правило по умолчанию (MATCH)", PROXY_DIRECT),
    )

    private data class Catalog(
        val proxyYamlBlocks: List<String>,
        val subscriptionGroups: List<Pair<String, List<String>>>,
        val channels: List<String>,
        val activeVpnPool: List<String>,
    )

    private fun buildCatalog(state: WarpAppState): Catalog {
        val usedProxyNames = mutableSetOf(PROXY_BYEDPI, PROXY_DIRECT, GROUP_ACTIVE_VPN)
        val proxyBlocks = mutableListOf<String>()
        val selectable = mutableListOf<String>()
        val subGroups = mutableListOf<Pair<String, List<String>>>()
        val activeVpnPool = mutableListOf<String>()

        val autoWarpAvailable = !state.autoWarpConf.isNullOrBlank()
        if (autoWarpAvailable) {
            runCatching { WgToMihomoConverter.toMihomoProxyYaml(PROXY_AUTO_WARP, state.autoWarpConf!!) }
                .onSuccess { yaml ->
                    usedProxyNames.add(PROXY_AUTO_WARP)
                    proxyBlocks.add(yaml)
                    selectable.add(PROXY_AUTO_WARP)
                    activeVpnPool.add(PROXY_AUTO_WARP)
                }
        }

        for (profile in state.importedProfiles) {
            val safeName = uniqueName(profile.name, usedProxyNames)
            runCatching {
                WgToMihomoConverter.toMihomoProxyYaml(
                    name = safeName,
                    confText = profile.confContent,
                    cascadeViaWarp = profile.cascadeViaWarp,
                    autoWarpAvailable = autoWarpAvailable,
                )
            }
                .onSuccess { yaml ->
                    usedProxyNames.add(safeName)
                    proxyBlocks.add(yaml)
                    selectable.add(safeName)
                    activeVpnPool.add(safeName)
                }
        }

        for (uriProfile in state.uriProfiles) {
            val safeName = uniqueName(uriProfile.name, usedProxyNames)
            val yaml = if (safeName != uriProfile.name) {
                ProxyUriParser.renameYamlBlock(uriProfile.yamlBlock, safeName)
            } else {
                uriProfile.yamlBlock
            }
            usedProxyNames.add(safeName)
            proxyBlocks.add(yaml)
            selectable.add(safeName)
            activeVpnPool.add(safeName)
        }

        for (sub in state.subscriptions) {
            if (sub.nodes.isEmpty()) continue
            val groupName = uniqueName(sub.autoGroupName, usedProxyNames)
            usedProxyNames.add(groupName)

            val subNodeNames = mutableListOf<String>()
            for (node in sub.nodes) {
                val safeNodeName = uniqueName(node.name, usedProxyNames)
                val yaml = if (safeNodeName != node.name) {
                    ProxyUriParser.renameYamlBlock(node.yamlBlock, safeNodeName)
                } else {
                    node.yamlBlock
                }
                usedProxyNames.add(safeNodeName)
                proxyBlocks.add(yaml)
                subNodeNames.add(safeNodeName)
            }
            subGroups.add(groupName to subNodeNames)
            selectable.add(groupName)
            selectable.addAll(subNodeNames)
            activeVpnPool.add(groupName)
        }

        selectable.add(PROXY_BYEDPI)
        selectable.add(PROXY_DIRECT)

        val resolvedActiveVpnPool = activeVpnPool.ifEmpty { listOf(PROXY_BYEDPI, PROXY_DIRECT) }
        return Catalog(proxyBlocks, subGroups, selectable, resolvedActiveVpnPool)
    }

    private fun uniqueName(desired: String, used: Set<String>): String {
        val base = ProxyUriParser.sanitizeProxyName(desired)
        if (base !in used) return base
        var idx = 2
        while (true) {
            val candidate = "$base ($idx)"
            if (candidate !in used) return candidate
            idx++
        }
    }

    fun availableChannels(state: WarpAppState): List<String> = buildCatalog(state).channels

    fun effectiveChannel(
        cat: ServiceCategory,
        selections: Map<String, String>,
        channels: List<String>,
    ): String {
        val saved = selections[cat.groupName]
        if (saved != null && saved in channels) return saved
        if (cat.defaultChannel in channels) return cat.defaultChannel
        if (cat.groupName == "Speedtest") {
            return channels.firstOrNull { it != PROXY_BYEDPI && it != PROXY_DIRECT }
                ?: channels.firstOrNull { it == PROXY_DIRECT }
                ?: channels.first()
        }
        return channels.first()
    }

    private fun effectiveChannel(cat: ServiceCategory, state: WarpAppState, channels: List<String>): String =
        effectiveChannel(cat, state.serviceSelections, channels)

    fun buildHeadlessPingYaml(state: WarpAppState): String {
        val catalog = buildCatalog(state)
        return buildString {
            appendLine("mixed-port: 0")
            appendLine("allow-lan: false")
            appendLine("mode: rule")
            appendLine("log-level: info")
            appendLine("ipv6: ${state.enableIpv6}")
            appendLine("unified-delay: true")
            appendLine("tcp-concurrent: true")
            appendLine()
            appendLine("dns:")
            appendLine("  enable: true")
            appendLine("  ipv6: ${state.enableIpv6}")
            appendLine("  enhanced-mode: fake-ip")
            appendLine("  fake-ip-range: 198.18.0.1/16")
            appendLine("  proxy-server-nameserver:")
            appendLine("    - https://common.dot.dns.yandex.net/dns-query")
            appendLine("    - 77.88.8.8")
            appendLine("  default-nameserver:")
            appendLine("    - 77.88.8.8")
            appendLine("    - 1.1.1.1")
            appendLine("  nameserver:")
            appendLine("    - https://1.1.1.1/dns-query")
            appendLine("    - https://dns.google/dns-query")
            appendLine()
            appendLine("tun:")
            appendLine("  enable: false")
            appendLine()
            appendLine("proxies:")
            for (proxyYaml in catalog.proxyYamlBlocks) {
                append(proxyYaml)
                if (!proxyYaml.endsWith("\n")) appendLine()
            }
            appendLine("  - name: ${WgToMihomoConverter.yamlQuote(PROXY_BYEDPI)}")
            appendLine("    type: socks5")
            appendLine("    server: 127.0.0.1")
            appendLine("    port: 1080")
            appendLine("    udp: true")
            appendLine()
            appendLine("proxy-groups:")
            appendLine("  - name: ${WgToMihomoConverter.yamlQuote(GROUP_ACTIVE_VPN)}")
            appendLine("    type: url-test")
            appendLine("    hidden: true")
            appendLine("    url: ${state.pingTestUrl}")
            appendLine("    interval: 300")
            appendLine("    tolerance: 50")
            appendLine("    proxies:")
            for (vpnTarget in catalog.activeVpnPool) {
                appendLine("      - ${WgToMihomoConverter.yamlQuote(vpnTarget)}")
            }
            for ((groupName, subNodes) in catalog.subscriptionGroups) {
                appendLine("  - name: ${WgToMihomoConverter.yamlQuote(groupName)}")
                appendLine("    type: url-test")
                appendLine("    url: ${state.pingTestUrl}")
                appendLine("    interval: 300")
                appendLine("    tolerance: 50")
                appendLine("    proxies:")
                for (nodeName in subNodes) {
                    appendLine("      - ${WgToMihomoConverter.yamlQuote(nodeName)}")
                }
            }
            appendLine()
            appendLine("rules:")
            appendLine("  - MATCH,DIRECT")
        }
    }

    fun buildYaml(
        state: WarpAppState,
        disabledRuleProviders: Set<String> = emptySet(),
    ): String {
        val catalog = buildCatalog(state)
        val channels = catalog.channels
        val selectedChannels = categories.associate { it.groupName to effectiveChannel(it, state, channels) }
        val activeProviders = state.ruleProviderUrls.filterKeys { it !in disabledRuleProviders }
        val activeProviderNames = activeProviders.keys

        return buildString {
            appendLine("mixed-port: 7890")
            appendLine("allow-lan: false")
            appendLine("mode: rule")
            appendLine("log-level: info")
            appendLine("ipv6: ${state.enableIpv6}")
            appendLine("external-controller: 127.0.0.1:9090")
            appendLine("unified-delay: true")
            appendLine("tcp-concurrent: true")
            appendLine()
            appendLine("dns:")
            appendLine("  enable: true")
            appendLine("  listen: 0.0.0.0:1053")
            appendLine("  ipv6: ${state.enableIpv6}")
            appendLine("  respect-rules: true")
            appendLine("  enhanced-mode: fake-ip")
            appendLine("  fake-ip-range: 198.18.0.1/16")
            appendLine("  proxy-server-nameserver:")
            appendLine("    - https://common.dot.dns.yandex.net/dns-query")
            appendLine("    - 77.88.8.8")
            appendLine("  default-nameserver:")
            appendLine("    - 77.88.8.8")
            appendLine("    - 1.1.1.1")
            appendLine("  nameserver:")
            if (state.useDohDns) {
                appendLine("    - https://1.1.1.1/dns-query")
                appendLine("    - https://dns.google/dns-query")
            } else {
                appendLine("    - system://")
                appendLine("    - 1.1.1.1")
            }
            appendLine("  nameserver-policy:")
            val policySets = listOf("ru-domains", "private-domains", "whitelist-domains")
                .filter { it in activeProviderNames }
            if (policySets.isNotEmpty()) {
                appendLine("    'rule-set:${policySets.joinToString(",")}':")
                appendLine("      - https://common.dot.dns.yandex.net/dns-query")
                appendLine("      - 77.88.8.8")
            }
            appendLine("    '+.ru':")
            appendLine("      - https://common.dot.dns.yandex.net/dns-query")
            appendLine("      - 77.88.8.8")
            appendLine("    '+.su':")
            appendLine("      - https://common.dot.dns.yandex.net/dns-query")
            appendLine("      - 77.88.8.8")
            appendLine("    '+.xn--p1ai':")
            appendLine("      - https://common.dot.dns.yandex.net/dns-query")
            appendLine("      - 77.88.8.8")
            appendLine("  fallback:")
            appendLine("    - https://1.1.1.1/dns-query")
            appendLine("    - https://dns.google/dns-query")
            appendLine()
            appendLine("tun:")
            appendLine("  enable: true")
            appendLine("  stack: system")
            appendLine("  auto-route: true")
            appendLine("  auto-detect-interface: true")
            appendLine("  dns-hijack:")
            appendLine("    - any:53")
            appendLine()
            appendLine("proxies:")
            for (proxyYaml in catalog.proxyYamlBlocks) {
                append(proxyYaml)
                if (!proxyYaml.endsWith("\n")) appendLine()
            }
            appendLine("  - name: ${WgToMihomoConverter.yamlQuote(PROXY_BYEDPI)}")
            appendLine("    type: socks5")
            appendLine("    server: 127.0.0.1")
            appendLine("    port: 1080")
            appendLine("    udp: true")
            appendLine()

            appendLine("proxy-groups:")
            appendLine("  - name: ${WgToMihomoConverter.yamlQuote(GROUP_ACTIVE_VPN)}")
            appendLine("    type: url-test")
            appendLine("    hidden: true")
            appendLine("    url: http://www.gstatic.com/generate_204")
            appendLine("    interval: 300")
            appendLine("    tolerance: 50")
            appendLine("    proxies:")
            for (vpnTarget in catalog.activeVpnPool) {
                appendLine("      - ${WgToMihomoConverter.yamlQuote(vpnTarget)}")
            }
            for ((groupName, subNodes) in catalog.subscriptionGroups) {
                appendLine("  - name: ${WgToMihomoConverter.yamlQuote(groupName)}")
                appendLine("    type: url-test")
                appendLine("    url: http://www.gstatic.com/generate_204")
                appendLine("    interval: 300")
                appendLine("    tolerance: 50")
                appendLine("    proxies:")
                for (nodeName in subNodes) {
                    appendLine("      - ${WgToMihomoConverter.yamlQuote(nodeName)}")
                }
            }
            for (cat in categories) {
                val preferred = selectedChannels[cat.groupName] ?: channels.first()
                val ordered = listOf(preferred) + channels.filter { it != preferred }
                appendLine("  - name: ${WgToMihomoConverter.yamlQuote(cat.groupName)}")
                appendLine("    type: select")
                appendLine("    proxies:")
                for (ch in ordered) {
                    appendLine("      - ${WgToMihomoConverter.yamlQuote(ch)}")
                }
            }
            appendLine()

            appendLine("rule-providers:")
            for ((name, url) in activeProviders) {
                val isIp = name.endsWith("-ip")
                val behavior = if (isIp) "ipcidr" else "domain"
                appendLine("  $name:")
                appendLine("    type: http")
                appendLine("    behavior: $behavior")
                appendLine("    format: mrs")
                appendLine("    url: $url")
                appendLine("    path: ./ruleset/$name.mrs")
                appendLine("    interval: $RULE_PROVIDER_INTERVAL_SEC")
            }
            appendLine()

            appendLine("rules:")
            // 0. Route foreign DNS & IP-check endpoints via dynamic ActiveVPN group
            appendLine("  - IP-CIDR,1.1.1.1/32,$GROUP_ACTIVE_VPN,no-resolve")
            appendLine("  - IP-CIDR,1.0.0.1/32,$GROUP_ACTIVE_VPN,no-resolve")
            appendLine("  - IP-CIDR,8.8.8.8/32,$GROUP_ACTIVE_VPN,no-resolve")
            appendLine("  - IP-CIDR,8.8.4.4/32,$GROUP_ACTIVE_VPN,no-resolve")
            appendLine("  - DOMAIN,dns.google,$GROUP_ACTIVE_VPN")
            appendLine("  - DOMAIN,api.ipify.org,$GROUP_ACTIVE_VPN")

            // 1. Custom user lists (highest priority)
            val byeDpiListDomains = state.byedpiCustomDomains.map { cleanDomain(it) }.filter { it.isNotEmpty() }
            for (domain in byeDpiListDomains) {
                appendLine("  - DOMAIN-SUFFIX,$domain,ByeDPIList")
            }
            for (domain in state.vpnCustomDomains) {
                val cleaned = cleanDomain(domain)
                if (cleaned.isNotEmpty()) {
                    appendLine("  - DOMAIN-SUFFIX,$cleaned,VpnCustomList")
                }
            }

            // 2. Service-specific rules (QUIC UDP 443 REJECT applied ONLY for YouTube when routed via ByeByeDPI)
            // YouTube
            val youtubeDomains = listOf("googlevideo.com", "ytimg.com", "youtu.be")
            if (selectedChannels["YouTube"] == PROXY_BYEDPI) {
                if ("youtube-domains" in activeProviderNames) {
                    appendLine("  - AND,((NETWORK,UDP),(DST-PORT,443),(RULE-SET,youtube-domains)),REJECT")
                }
                for (d in youtubeDomains) {
                    appendLine("  - AND,((NETWORK,UDP),(DST-PORT,443),(DOMAIN-SUFFIX,$d)),REJECT")
                }
            }
            if ("youtube-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,youtube-domains,YouTube")
            }
            for (d in youtubeDomains) {
                appendLine("  - DOMAIN-SUFFIX,$d,YouTube")
            }

            // Telegram
            if ("telegram-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,telegram-domains,Telegram")
            }
            appendLine("  - GEOIP,telegram,Telegram,no-resolve")

            // Discord (rule-provider + fallback domain suffixes)
            if ("discord-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,discord-domains,Discord")
            }
            val discordDomains = listOf(
                "discord.com", "discord.gg", "discordapp.com",
                "discordapp.net", "discord.media", "discord.co"
            )
            emitDomainCategory(this, "Discord", discordDomains, blockQuic = false)

            // AI (roscomvpn/meta rule-providers + extended AI hosts/domains; NEVER block UDP 443 for AI)
            if ("google-deepmind-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,google-deepmind-domains,AI")
            }
            if ("ai-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,ai-domains,AI")
            }
            val aiExactHosts = listOf(
                "ai.google.dev",
                "alkalicore-pa.clients6.google.com",
                "alkalimakersuite-pa.clients6.google.com",
                "webchannel-alkalimakersuite-pa.clients6.google.com",
                "geminiweb-pa.clients.google.com",
                "geminiweb-pa.clients6.google.com",
                "appsgenaiserver-pa.clients.google.com",
                "appsgenaiserver-pa.clients6.google.com",
                "appsgenaiserver-pa.googleapis.com",
                "cloudaicompanion.googleapis.com",
                "cloudcode-pa.googleapis.com",
                "daily-cloudcode-pa.googleapis.com",
                "notebooklm-pa.googleapis.com",
                "notebooklm.googleapis.com",
                "antigravity-pa.googleapis.com",
                "antigravity.googleapis.com",
                "openaiapi-site.azureedge.net",
                "openaiassets.blob.core.windows.net",
                "openaicom-api-bdcpf8c6d2e9atf6.z01.azurefd.net",
                "openaicom.imgix.net",
                "openaicomproductionae4b.blob.core.windows.net",
                "production-openaicom-storage.azureedge.net",
                "browser-intake-datadoghq.com",
                "o33249.ingest.sentry.io",
                "o33249.ingest.us.sentry.io",
                "openai.qualtrics.com",
            ).distinct()
            for (host in aiExactHosts) {
                appendLine("  - DOMAIN,$host,AI")
            }

            val aiSuffixDomains = listOf(
                "notebook.google",
                "deepmind.google",
                "gemma.ai",
                "antigravity-unleash.goog",
                "antigravity.google",
                "opal.google",
                "generativeai.google",
                "flow.google",
                "ai.studio",
                "labs.google",
                "jules.google",
                "gemini.google",
                "notebooklm.google",
                "deepmind.com",
                "notebook.google.com",
                "makersuite.google.com",
                "gemini.gstatic.com",
                "gemini.google.com",
                "notebooklm.google.com",
                "bard.google.com",
                "jules.google.com",
                "aistudio.google.com",
                "labs.google.com",
                "geller-pa.googleapis.com",
                "flow.google.com",
                "aisandbox-pa.googleapis.com",
                "aicode.googleapis.com",
                "aida.googleapis.com",
                "robinfrontend-pa.googleapis.com",
                "opal.google.com",
                "proactivebackend-pa.googleapis.com",
                "generativelanguage.googleapis.com",
                "stitch.withgoogle.com",
                "labstailwind.pa.googleapis.com",
                "oaiusercontent.com",
                "openai.com",
                "chatgpt.site",
                "crixet.com",
                "oaistatic.com",
                "oaistatsig.com",
                "openai.org",
                "chat.com",
                "chatgpt.com",
                "sora.com",
                "host.livekit.cloud",
                "chatgpt.livekit.cloud",
                "turn.livekit.cloud",
                "openai.com.cdn.cloudflare.net",
                "anthropic.com",
                "claude.ai",
                "claude.com",
                "perplexity.ai",
            ).distinct()
            emitDomainCategory(this, "AI", aiSuffixDomains, blockQuic = false)

            // Instagram / Facebook / Meta (rule-provider + fallback)
            if ("meta-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,meta-domains,Meta")
            }
            val metaDomains = listOf(
                "instagram.com", "cdninstagram.com", "facebook.com",
                "fbcdn.net", "fb.com", "meta.com", "threads.net"
            )
            emitDomainCategory(this, "Meta", metaDomains, blockQuic = false)

            // SoundCloud (rule-provider + fallback)
            if ("soundcloud-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,soundcloud-domains,SoundCloud")
            }
            emitDomainCategory(this, "SoundCloud", listOf("soundcloud.com", "sndcdn.com"), blockQuic = false)

            // TikTok (rule-provider + fallback)
            if ("tiktok-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,tiktok-domains,TikTok")
            }
            val tiktokDomains = listOf("tiktok.com", "tiktokv.com", "tiktokcdn.com", "musical.ly")
            emitDomainCategory(this, "TikTok", tiktokDomains, blockQuic = false)

            // Twitch (roscomvpn-geosite + fallback)
            if ("twitch-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,twitch-domains,Twitch")
            }
            emitDomainCategory(this, "Twitch", listOf("twitch.tv", "ttvnw.net", "jtvnw.net"), blockQuic = false)

            // Spotify (rule-provider + fallback)
            if ("spotify-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,spotify-domains,Spotify")
            }
            emitDomainCategory(this, "Spotify", listOf("spotify.com", "scdn.co", "spotifycdn.com"), blockQuic = false)

            // X (Twitter) (rule-provider + fallback)
            if ("twitter-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,twitter-domains,X (Twitter)")
            }
            emitDomainCategory(this, "X (Twitter)", listOf("x.com", "twitter.com", "twimg.com", "t.co"), blockQuic = false)

            // GitHub
            if ("github-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,github-domains,GitHub")
            }

            // Google Play
            if ("google-play-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,google-play-domains,GooglePlay")
            }

            // Speedtest
            val speedtestDomains = listOf("speedtest.net", "ooklaserver.net", "fast.com", "speed.cloudflare.com")
            emitDomainCategory(this, "Speedtest", speedtestDomains, blockQuic = false)

            // Games
            val gameRuleSets = listOf(
                "steam-domains", "epicgames-domains", "riot-domains",
                "origin-domains", "faceit-domains", "eft-domains"
            )
            for (rs in gameRuleSets) {
                if (rs in activeProviderNames) {
                    appendLine("  - RULE-SET,$rs,Games")
                }
            }

            // 3. General roscomvpn-routing rules
            if ("private-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,private-domains,DIRECT")
            }
            if ("private-ip" in activeProviderNames) {
                appendLine("  - RULE-SET,private-ip,DIRECT,no-resolve")
            }
            if ("ru-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,ru-domains,DIRECT")
            }
            if ("whitelist-domains" in activeProviderNames) {
                appendLine("  - RULE-SET,whitelist-domains,DIRECT")
            }
            if ("direct-ip" in activeProviderNames) {
                appendLine("  - RULE-SET,direct-ip,DIRECT,no-resolve")
            }

            // 4. Default catch-all
            appendLine("  - MATCH,World")
        }
    }

    private fun emitDomainCategory(
        sb: StringBuilder,
        groupName: String,
        domains: List<String>,
        blockQuic: Boolean,
    ) {
        if (blockQuic) {
            for (d in domains) {
                sb.appendLine("  - AND,((NETWORK,UDP),(DST-PORT,443),(DOMAIN-SUFFIX,$d)),REJECT")
            }
        }
        for (d in domains) {
            sb.appendLine("  - DOMAIN-SUFFIX,$d,$groupName")
        }
    }

    private fun cleanDomain(raw: String): String {
        return raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .removePrefix("*.")
            .trim()
    }
}
