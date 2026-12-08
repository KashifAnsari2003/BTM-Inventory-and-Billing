package com.btm.app.util

import java.security.MessageDigest

/** Stable identity of an immutable catalog row: sha256(name|company|unit) prefix. */
object CatalogId {
    const val LENGTH = 16

    fun forTriple(name: String, company: String, unit: String): String {
        val raw = "$name|$company|$unit"
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it) }
            .take(LENGTH)
    }
}
