package com.github.kr328.clash.warp

/**
 * Parses WireGuard / AmneziaWG (v1.5 / v3.1) .conf files and converts them into Mihomo YAML proxy entries.
 * Automatically patches one-sided AmneziaWG obfuscation when absent (e.g. Proton VPN configs via ProtonAwgPatcher),
 * while preserving existing AmneziaWG parameters (e.g. from warpscout or custom .conf files).
 */
object WgToMihomoConverter {

    data class ParsedWgConfig(
        val privateKey: String,
        val addressV4: String?,
        val addressV6: String?,
        val dns: List<String>,
        val mtu: Int?,
        val publicKey: String,
        val presharedKey: String?,
        val endpointHost: String,
        val endpointPort: Int,
        val allowedIps: List<String>,
        val persistentKeepalive: Int,
        val jc: Int,
        val jmin: Int,
        val jmax: Int,
        val s1: Int,
        val s2: Int,
        val s3: Int?,
        val s4: Int?,
        val h1: Long,
        val h2: Long,
        val h3: Long,
        val h4: Long,
        val i1: String?,
        val i2: String?,
        val i3: String?,
        val i4: String?,
        val i5: String?,
        val contentPaddingAddition: String?,
        val rekeyAfterTime: String?,
        val rekeyTimeout: String?,
        val rejectAfterTime: String?,
        val keepaliveTimeout: String?,
        val maxHandshakeAttempts: String?,
        val randomTrailers: Boolean?,
        val disableCookies: Boolean?,
        val hasAwgParams: Boolean,
    )

    fun parse(confText: String): ParsedWgConfig {
        var section = ""
        val iface = mutableMapOf<String, String>()
        val peer = mutableMapOf<String, String>()

        for (rawLine in confText.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase()
                continue
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim().lowercase()
            val value = line.substring(eqIdx + 1).trim()
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> peer[key] = value
            }
        }

        val privateKey = iface["privatekey"]
            ?: throw IllegalArgumentException("Missing PrivateKey in [Interface]")
        val publicKey = peer["publickey"]
            ?: throw IllegalArgumentException("Missing PublicKey in [Peer]")
        val endpoint = peer["endpoint"]
            ?: throw IllegalArgumentException("Missing Endpoint in [Peer]")

        val (host, port) = splitEndpoint(endpoint)

        var addrV4: String? = null
        var addrV6: String? = null
        val rawAddrs = iface["address"]?.split(",")?.map { it.trim() } ?: emptyList()
        for (addr in rawAddrs) {
            val ipOnly = addr.substringBefore("/").trim()
            if (ipOnly.contains(":")) {
                if (addrV6 == null) addrV6 = ipOnly
            } else if (ipOnly.isNotEmpty()) {
                if (addrV4 == null) addrV4 = ipOnly
            }
        }
        if (addrV4 == null && addrV6 == null) {
            addrV4 = "172.16.0.2"
        }

        val dnsList = iface["dns"]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: listOf("1.1.1.1", "1.0.0.1")

        val mtu = iface["mtu"]?.toIntOrNull()
        val allowedIps = peer["allowedips"]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: listOf("0.0.0.0/0")
        val keepalive = peer["persistentkeepalive"]?.toIntOrNull() ?: 25
        val presharedKey = peer["presharedkey"]?.takeIf { it.isNotEmpty() }

        val jcRaw = iface["jc"]?.toIntOrNull()
        val jminRaw = iface["jmin"]?.toIntOrNull()
        val jmaxRaw = iface["jmax"]?.toIntOrNull()
        val hasAwg = jcRaw != null && jminRaw != null && jmaxRaw != null

        val jc = jcRaw ?: 4
        val jmin = jminRaw ?: 40
        val jmax = jmaxRaw ?: 70
        val s1 = iface["s1"]?.toIntOrNull() ?: 0
        val s2 = iface["s2"]?.toIntOrNull() ?: 0
        val s3 = iface["s3"]?.toIntOrNull()
        val s4 = iface["s4"]?.toIntOrNull()
        val h1 = iface["h1"]?.toLongOrNull() ?: 1L
        val h2 = iface["h2"]?.toLongOrNull() ?: 2L
        val h3 = iface["h3"]?.toLongOrNull() ?: 3L
        val h4 = iface["h4"]?.toLongOrNull() ?: 4L
        val i1 = iface["i1"]?.takeIf { it.isNotEmpty() }
        val i2 = iface["i2"]?.takeIf { it.isNotEmpty() }
        val i3 = iface["i3"]?.takeIf { it.isNotEmpty() }
        val i4 = iface["i4"]?.takeIf { it.isNotEmpty() }
        val i5 = iface["i5"]?.takeIf { it.isNotEmpty() }

        val contentPaddingAddition = iface["contentpaddingaddition"]?.takeIf { it.isNotEmpty() }
        val rekeyAfterTime = iface["rekeyaftertime"]?.takeIf { it.isNotEmpty() }
        val rekeyTimeout = iface["rekeytimeout"]?.takeIf { it.isNotEmpty() }
        val rejectAfterTime = iface["rejectaftertime"]?.takeIf { it.isNotEmpty() }
        val keepaliveTimeout = iface["keepalivetimeout"]?.takeIf { it.isNotEmpty() }
        val maxHandshakeAttempts = iface["maxhandshakeattempts"]?.takeIf { it.isNotEmpty() }
        val randomTrailers = iface["randomtrailers"]?.let(::parseToggleBool)
        val disableCookies = iface["disablecookies"]?.let(::parseToggleBool)

        return ParsedWgConfig(
            privateKey = privateKey,
            addressV4 = addrV4,
            addressV6 = addrV6,
            dns = dnsList,
            mtu = mtu,
            publicKey = publicKey,
            presharedKey = presharedKey,
            endpointHost = host,
            endpointPort = port,
            allowedIps = allowedIps,
            persistentKeepalive = keepalive,
            jc = jc,
            jmin = jmin,
            jmax = jmax,
            s1 = s1,
            s2 = s2,
            s3 = s3,
            s4 = s4,
            h1 = h1,
            h2 = h2,
            h3 = h3,
            h4 = h4,
            i1 = i1,
            i2 = i2,
            i3 = i3,
            i4 = i4,
            i5 = i5,
            contentPaddingAddition = contentPaddingAddition,
            rekeyAfterTime = rekeyAfterTime,
            rekeyTimeout = rekeyTimeout,
            rejectAfterTime = rejectAfterTime,
            keepaliveTimeout = keepaliveTimeout,
            maxHandshakeAttempts = maxHandshakeAttempts,
            randomTrailers = randomTrailers,
            disableCookies = disableCookies,
            hasAwgParams = hasAwg,
        )
    }

    fun toMihomoProxyYaml(
        name: String,
        confText: String,
        cascadeViaWarp: Boolean = false,
        autoWarpAvailable: Boolean = false,
    ): String {
        val cfg = parse(confText)
        val isAwgV3 = cfg.contentPaddingAddition != null ||
            cfg.rekeyAfterTime != null ||
            cfg.rekeyTimeout != null ||
            cfg.rejectAfterTime != null ||
            cfg.keepaliveTimeout != null ||
            cfg.maxHandshakeAttempts != null ||
            cfg.randomTrailers != null ||
            cfg.disableCookies != null
        val useCascade = cascadeViaWarp && autoWarpAvailable && name != MihomoConfigBuilder.PROXY_AUTO_WARP
        val effectiveMtu = if (useCascade) 1200 else (cfg.mtu ?: 1280)

        AppLogger.core(
            "WgToMihomo [$name]: endpoint=${cfg.endpointHost}:${cfg.endpointPort}, " +
                "mtu=$effectiveMtu, cascade=$useCascade, version=${if (isAwgV3) 3 else 1}, " +
                "i1=${if (cfg.i1 != null) "да(${cfg.i1.length})" else "нет"}"
        )

        return buildString {
            appendLine("  - name: ${yamlQuote(name)}")
            appendLine("    type: wireguard")
            if (useCascade) {
                appendLine("    dialer-proxy: ${yamlQuote(MihomoConfigBuilder.PROXY_AUTO_WARP)}")
            }
            appendLine("    private-key: ${yamlQuote(cfg.privateKey)}")
            if (cfg.addressV4 != null) {
                appendLine("    ip: ${cfg.addressV4}")
            }
            if (cfg.addressV6 != null) {
                appendLine("    ipv6: ${yamlQuote(cfg.addressV6)}")
            }
            appendLine("    peers:")
            appendLine("      - server: ${yamlQuote(cfg.endpointHost)}")
            appendLine("        port: ${cfg.endpointPort}")
            appendLine("        public-key: ${yamlQuote(cfg.publicKey)}")
            if (cfg.presharedKey != null) {
                appendLine("        pre-shared-key: ${yamlQuote(cfg.presharedKey)}")
            }
            val allowedFormatted = cfg.allowedIps.joinToString(", ") { "'$it'" }
            appendLine("        allowed-ips: [$allowedFormatted]")
            appendLine("        persistent-keepalive: ${cfg.persistentKeepalive}")
            appendLine("    amnezia-wg-option:")
            if (isAwgV3) {
                appendLine("      version: 3")
            }
            appendLine("      jc: ${cfg.jc}")
            appendLine("      jmin: ${cfg.jmin}")
            appendLine("      jmax: ${cfg.jmax}")
            appendLine("      s1: ${cfg.s1}")
            appendLine("      s2: ${cfg.s2}")
            if (cfg.s3 != null) appendLine("      s3: ${cfg.s3}")
            if (cfg.s4 != null) appendLine("      s4: ${cfg.s4}")
            appendLine("      h1: ${cfg.h1}")
            appendLine("      h2: ${cfg.h2}")
            appendLine("      h3: ${cfg.h3}")
            appendLine("      h4: ${cfg.h4}")
            if (cfg.i1 != null) appendLine("      i1: ${yamlQuote(cfg.i1)}")
            if (cfg.i2 != null) appendLine("      i2: ${yamlQuote(cfg.i2)}")
            if (cfg.i3 != null) appendLine("      i3: ${yamlQuote(cfg.i3)}")
            if (cfg.i4 != null) appendLine("      i4: ${yamlQuote(cfg.i4)}")
            if (cfg.i5 != null) appendLine("      i5: ${yamlQuote(cfg.i5)}")
            if (cfg.contentPaddingAddition != null) {
                appendLine("      content-padding-addition: ${yamlQuote(cfg.contentPaddingAddition)}")
            }
            if (cfg.rekeyAfterTime != null) {
                appendLine("      rekey-after-time: ${yamlQuote(cfg.rekeyAfterTime)}")
            }
            if (cfg.rekeyTimeout != null) {
                appendLine("      rekey-timeout: ${yamlQuote(cfg.rekeyTimeout)}")
            }
            if (cfg.rejectAfterTime != null) {
                appendLine("      reject-after-time: ${yamlQuote(cfg.rejectAfterTime)}")
            }
            if (cfg.keepaliveTimeout != null) {
                appendLine("      keepalive-timeout: ${yamlQuote(cfg.keepaliveTimeout)}")
            }
            if (cfg.maxHandshakeAttempts != null) {
                appendLine("      max-handshake-attempts: ${yamlQuote(cfg.maxHandshakeAttempts)}")
            }
            if (cfg.randomTrailers != null) {
                appendLine("      random-trailers: ${cfg.randomTrailers}")
            }
            if (cfg.disableCookies != null) {
                appendLine("      disable-cookies: ${cfg.disableCookies}")
            }
            appendLine("    mtu: $effectiveMtu")
            appendLine("    udp: true")
            appendLine("    remote-dns-resolve: true")
        }
    }

    private fun parseToggleBool(raw: String): Boolean {
        val v = raw.trim().lowercase()
        return v == "on" || v == "true" || v == "1" || v == "yes"
    }

    private fun splitEndpoint(endpoint: String): Pair<String, Int> {
        val trimmed = endpoint.trim()
        return if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            require(closeBracket > 0) { "Invalid IPv6 endpoint: $endpoint" }
            val host = trimmed.substring(1, closeBracket)
            val portStr = trimmed.substring(closeBracket + 1).removePrefix(":")
            val port = portStr.toIntOrNull() ?: throw IllegalArgumentException("Invalid port in endpoint: $endpoint")
            host to port
        } else {
            val lastColon = trimmed.lastIndexOf(':')
            require(lastColon > 0) { "Invalid endpoint (expected host:port): $endpoint" }
            val host = trimmed.substring(0, lastColon)
            val port = trimmed.substring(lastColon + 1).toIntOrNull()
                ?: throw IllegalArgumentException("Invalid port in endpoint: $endpoint")
            host to port
        }
    }

    fun patchProtonConf(
        confText: String,
        mode: AwgPatchMode = AwgPatchMode.QUIC_31,
        mtuOverride: Int? = null,
        customHex: String? = null,
    ): String = Amnezia31Patcher.patch(confText, mode, mtuOverride, customHex)

    internal fun yamlQuote(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
