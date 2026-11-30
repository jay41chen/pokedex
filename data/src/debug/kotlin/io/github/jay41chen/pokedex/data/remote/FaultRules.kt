package io.github.jay41chen.pokedex.data.remote

import java.io.File

internal data class StatusFault(val code: Int, val retryAfterSeconds: Long?)

/** [corruptUrls]: URL-only lines. [statusFaults]: lines with a status code. Disjoint by line. */
internal data class FaultRules(
    val corruptUrls: Set<String>,
    val statusFaults: Map<String, StatusFault>,
) {
    companion object {
        val EMPTY = FaultRules(emptySet(), emptyMap())

        /**
         * Line format: `<full URL> [CODE[:RETRY_AFTER_SECONDS]]`, whitespace-separated.
         * Malformed lines (bad code, code outside 100..599, non-numeric retry-after, more than
         * two tokens) are skipped.
         */
        fun parse(lines: List<String>): FaultRules {
            val corrupt = mutableSetOf<String>()
            val status = mutableMapOf<String, StatusFault>()
            for (line in lines) {
                val tokens = line.trim().split(WHITESPACE).filter { it.isNotEmpty() }
                when (tokens.size) {
                    1 -> corrupt += tokens[0]
                    2 -> parseStatus(tokens[1])?.let { status[tokens[0]] = it }
                }
            }
            return FaultRules(corrupt, status)
        }

        /** Missing file or read error means no faults. Read on every call by design. */
        fun read(file: File): FaultRules =
            try {
                if (file.exists()) parse(file.readLines()) else EMPTY
            } catch (_: Exception) {
                EMPTY
            }

        private fun parseStatus(token: String): StatusFault? {
            val parts = token.split(':')
            if (parts.size > 2) return null
            val code = parts[0].toDigitsOrNull()?.toInt()?.takeIf { it in 100..599 } ?: return null
            if (parts.size == 1) return StatusFault(code, null)
            val seconds = parts[1].toDigitsOrNull() ?: return null
            return StatusFault(code, seconds)
        }

        private fun String.toDigitsOrNull(): Long? =
            if (isNotEmpty() && all { it in '0'..'9' }) toLongOrNull() else null

        private val WHITESPACE = Regex("\\s+")
    }
}
