package com.github.kr328.clash.warp

import java.security.SecureRandom

enum class AwgPatchMode(
    val id: String,
    val title: String,
    val shortLabel: String,
) {
    QUIC_31("quic_31", "AmneziaWG 3.1 — QUIC (Рекомендуемый)", "QUIC 3.1"),
    DNS_31("dns_31", "AmneziaWG 3.1 — DNS маска", "DNS 3.1"),
    SIP_31("sip_31", "AmneziaWG 3.1 — SIP маска", "SIP 3.1"),
    NTC_CLASSIC("ntc_classic", "Классический NTC (без I1–I5)", "Классический NTC"),
    NTC_HEAVY("ntc_heavy", "Классический NTC (Jc=10, усиленный)", "NTC Усиленный"),
    CUSTOM_HEX("custom_hex", "Свой Hex-дамп (как --from-hex)", "Свой Hex");

    companion object {
        fun fromId(id: String?): AwgPatchMode =
            values().firstOrNull { it.id == id } ?: QUIC_31
    }
}

/**
 * Unified AmneziaWG 3.1 / NTC obfuscation patcher for BOTH Cloudflare WARP (warpscout)
 * and Proton VPN WireGuard .conf files.
 *
 * Preserves PrivateKey, Address, DNS, PublicKey, PresharedKey, AllowedIPs, Endpoint,
 * and ensures PersistentKeepalive = 25 while replacing obfuscation parameters cleanly.
 */
object Amnezia31Patcher {

    val WARP_PORTS = listOf(2408, 500, 1701, 4500)

    private const val QUIC_I1_TEMPLATE =
        "<b 0xcd0000000101f0000040574206835d53568deebc1943ec7c8f753b0f68e65fbf20e305cf9f78893c3fdf8434fd><r 53>"
    private const val DNS_I1_TEMPLATE =
        "<r 2><b 0x0100000100000000000006676f6f676c6503636f6d0000010001>"
    private const val SIP_I1_TEMPLATE =
        "<b 0x5349502f322e3020323030204f4b0d0a><r 64>"

    private val secureRandom = SecureRandom()

    private val strippedInterfaceKeys = setOf(
        "mtu",
        "jc", "jmin", "jmax",
        "s1", "s2", "s3", "s4",
        "h1", "h2", "h3", "h4",
        "i1", "i2", "i3", "i4", "i5",
        "j1", "j2", "j3", "itime",
        "contentpaddingaddition", "rekeyaftertime", "rekeytimeout",
        "rejectaftertime", "keepalivetimeout", "maxhandshakeattempts",
        "randomtrailers", "disablecookies",
    )

    private val strippedPeerKeys = setOf(
        "persistentkeepalive",
    )

    fun sanitizeHexInput(rawHex: String): String {
        return rawHex
            .replace("0x", "", ignoreCase = true)
            .replace(Regex("[\\s:.-]+"), "")
            .lowercase()
    }

    fun validateCustomHex(rawHex: String): Result<String> {
        val clean = sanitizeHexInput(rawHex)
        if (clean.length < 64) {
            return Result.failure(
                IllegalArgumentException("Минимум 64 hex-символа (32 байта), сейчас: ${clean.length}")
            )
        }
        if (clean.length % 2 != 0) {
            return Result.failure(
                IllegalArgumentException("Длина hex-строки должна быть чётной")
            )
        }
        if (!clean.all { it in '0'..'9' || it in 'a'..'f' }) {
            return Result.failure(
                IllegalArgumentException("Hex-дамп должен содержать только символы 0-9 и a-f")
            )
        }
        return Result.success(clean)
    }

    fun extractEndpointPort(confText: String): Int? {
        val parsed = runCatching { WgToMihomoConverter.parse(confText) }.getOrNull()
        return parsed?.endpointPort
    }

    /**
     * Updates the port inside [Peer] Endpoint while preserving the exact IP/hostname and all AWG params.
     */
    fun updateEndpointPort(confText: String, newPort: Int): String {
        val parsed = WgToMihomoConverter.parse(confText)
        val host = parsed.endpointHost
        val newEndpoint = if (':' in host && !host.startsWith("[")) "[$host]:$newPort" else "$host:$newPort"

        val lines = confText.replace("\r\n", "\n").lines()
        var inPeer = false
        val out = lines.map { line ->
            val trimmed = line.substringBefore('#').trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                inPeer = trimmed.equals("[Peer]", ignoreCase = true)
                line
            } else if (inPeer) {
                val eq = trimmed.indexOf('=')
                if (eq > 0 && trimmed.substring(0, eq).trim().equals("endpoint", ignoreCase = true)) {
                    "Endpoint = $newEndpoint"
                } else {
                    line
                }
            } else {
                line
            }
        }
        return out.joinToString("\n").trimEnd() + "\n"
    }

    fun patch(
        confText: String,
        mode: AwgPatchMode = AwgPatchMode.QUIC_31,
        mtuOverride: Int? = null,
        customHex: String? = null,
    ): String {
        // Validate required WireGuard sections & keys first
        WgToMihomoConverter.parse(confText)

        val extraInterfaceLines = buildModeLines(mode, mtuOverride, customHex)
        val lines = confText.replace("\r\n", "\n").lines()

        val interfaceBody = mutableListOf<String>()
        val peerBody = mutableListOf<String>()
        var currentSection = ""

        for (rawLine in lines) {
            val trimmed = rawLine.substringBefore('#').trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                currentSection = trimmed.substring(1, trimmed.length - 1).trim().lowercase()
                continue
            }
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 0) continue
            val key = trimmed.substring(0, eqIdx).trim().lowercase()
            when (currentSection) {
                "interface" -> {
                    if (key !in strippedInterfaceKeys) {
                        interfaceBody.add(trimmed)
                    }
                }
                "peer" -> {
                    if (key !in strippedPeerKeys) {
                        peerBody.add(trimmed)
                    }
                }
            }
        }

        return buildString {
            appendLine("[Interface]")
            for (line in interfaceBody) {
                appendLine(line)
            }
            for (line in extraInterfaceLines) {
                appendLine(line)
            }
            appendLine()
            appendLine("[Peer]")
            for (line in peerBody) {
                appendLine(line)
            }
            appendLine("PersistentKeepalive = 25")
        }
    }

    private fun buildModeLines(
        mode: AwgPatchMode,
        mtuOverride: Int?,
        customHex: String?,
    ): List<String> = when (mode) {
        AwgPatchMode.QUIC_31 -> {
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 4",
                "Jmin = 50",
                "Jmax = 200",
                "S1 = 0",
                "S2 = 0",
                "S3 = 0",
                "S4 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
                "I1 = $QUIC_I1_TEMPLATE",
                "I2 = <b 0x${randomHex(48)}>",
                "I3 = <b 0x${randomHex(64)}>",
                "I4 = <b 0x${randomHex(32)}>",
                "I5 = <b 0x${randomHex(96)}>",
                "ContentPaddingAddition = 10-100",
                "RekeyAfterTime = 100-120",
                "RekeyTimeout = 3-7",
                "RejectAfterTime = 150-180",
                "KeepaliveTimeout = 5-15",
                "MaxHandshakeAttempts = 15-20",
                "RandomTrailers = off",
                "DisableCookies = off",
            )
        }
        AwgPatchMode.DNS_31 -> {
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 4",
                "Jmin = 50",
                "Jmax = 200",
                "S1 = 0",
                "S2 = 0",
                "S3 = 0",
                "S4 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
                "I1 = $DNS_I1_TEMPLATE",
                "I2 = <b 0x${randomHex(16)}>",
                "I3 = <b 0x${randomHex(24)}>",
                "I4 = <b 0x${randomHex(16)}>",
                "I5 = <b 0x${randomHex(32)}>",
            )
        }
        AwgPatchMode.SIP_31 -> {
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 4",
                "Jmin = 50",
                "Jmax = 200",
                "S1 = 0",
                "S2 = 0",
                "S3 = 0",
                "S4 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
                "I1 = $SIP_I1_TEMPLATE",
                "I2 = <b 0x${randomHex(24)}>",
                "I3 = <b 0x${randomHex(32)}>",
                "I4 = <b 0x${randomHex(16)}>",
                "I5 = <b 0x${randomHex(48)}>",
            )
        }
        AwgPatchMode.NTC_CLASSIC -> {
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 4",
                "Jmin = 40",
                "Jmax = 70",
                "S1 = 0",
                "S2 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
            )
        }
        AwgPatchMode.NTC_HEAVY -> {
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 10",
                "Jmin = 50",
                "Jmax = 1000",
                "S1 = 0",
                "S2 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
            )
        }
        AwgPatchMode.CUSTOM_HEX -> {
            val validHex = validateCustomHex(customHex.orEmpty()).getOrThrow()
            val mtu = mtuOverride ?: 1280
            listOf(
                "MTU = $mtu",
                "Jc = 4",
                "Jmin = 50",
                "Jmax = 200",
                "S1 = 0",
                "S2 = 0",
                "S3 = 0",
                "S4 = 0",
                "H1 = 1",
                "H2 = 2",
                "H3 = 3",
                "H4 = 4",
                "I1 = <b 0x$validHex><r 16>",
                "I2 = <b 0x${randomHex(32)}>",
                "I3 = <b 0x${randomHex(48)}>",
                "I4 = <b 0x${randomHex(24)}>",
                "I5 = <b 0x${randomHex(64)}>",
            )
        }
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        val hexChars = CharArray(byteCount * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }
}
