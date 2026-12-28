package com.example.overbolt.network

import java.net.URI
import java.util.Locale

/**
 * =========================================================================================
 * OVERBOLT OS - APPLICATION-LAYER TRANSPORT SECURITY GUARD
 * =========================================================================================
 *
 * [L3 Basic] Keeps online traffic encrypted with HTTPS while still allowing local Wi-Fi
 * connections to your in-car dash cam, ESP32 bridge, and watch.
 *
 * [L2 Intermediate] Inspects URL schemes and parses hostnames cleanly so public internet calls
 * must use `https://`, while RFC1918 private LAN and loopback addresses may use `http://`.
 *
 * [L1 Advanced] Validates `URI` hosts deterministically without DNS side effects, gating
 * `.local` / `.lan` / `.home.arpa`, `127.0.0.0/8`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`,
 * and link-local `169.254.0.0/16` against cleartext leaks.
 */
object OverBoltNetworkSecurity {

    fun requireHttpsForPublicInternet(rawUrl: String, label: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            "$label URL must start with https:// (or http:// for local LAN hardware)."
        }
        val parsed = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("Invalid $label URL.")
        val host = parsed.host?.trim()?.lowercase(Locale.US).orEmpty()
        require(host.isNotBlank()) { "Invalid $label URL (missing hostname)." }

        if (trimmed.startsWith("http://", ignoreCase = true) && !isPrivateLanOrLoopbackHost(host)) {
            throw IllegalArgumentException(
                "$label over the public internet must use https:// (plain http:// is allowed only for local LAN hardware)."
            )
        }
        return trimmed
    }

    fun isPrivateLanOrLoopbackHost(rawHost: String): Boolean {
        val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase(Locale.US)
        if (host.isBlank()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0:0:0:0:0:0:0:1") {
            return true
        }
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) {
            return true
        }
        val ipv4Parts = host.split(".")
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            return when {
                a == 127 -> true
                a == 10 -> true
                a == 192 && b == 168 -> true
                a == 172 && b in 16..31 -> true
                a == 169 && b == 254 -> true
                else -> false
            }
        }
        return false
    }
}
