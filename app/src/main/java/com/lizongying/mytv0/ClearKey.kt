package com.lizongying.mytv0

import java.util.Base64

/** Pure-JVM ClearKey keyset builder (unit-testable).
 *  license_key form: "kidHex:keyHex" (multiple pairs comma-separated). */
object ClearKey {
    fun keysetJson(license: String): ByteArray? {
        val pairs = license.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (pairs.isEmpty()) return null
        val keys = mutableListOf<String>()
        for (p in pairs) {
            val parts = p.split(":")
            if (parts.size != 2) return null
            val kid = hexToBytes(parts[0].trim()) ?: return null
            val key = hexToBytes(parts[1].trim()) ?: return null
            if (kid.isEmpty() || key.isEmpty()) return null
            keys.add("{\"kty\":\"oct\",\"kid\":\"${b64(kid)}\",\"k\":\"${b64(key)}\"}")
        }
        return "{\"keys\":[${keys.joinToString(",")}],\"type\":\"temporary\"}"
            .toByteArray(Charsets.UTF_8)
    }
    private fun b64(b: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun hexToBytes(hex: String): ByteArray? {
        val h = hex.removePrefix("0x")
        if (h.length % 2 != 0 || h.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
