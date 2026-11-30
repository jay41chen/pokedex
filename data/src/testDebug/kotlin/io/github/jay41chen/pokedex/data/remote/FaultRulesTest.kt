package io.github.jay41chen.pokedex.data.remote

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FaultRulesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val u = "https://pokeapi.co/api/v2/pokemon/25"

    @Test
    fun `FR1 URL-only line goes to corrupt set`() {
        val r = FaultRules.parse(listOf("  $u  "))
        assertEquals(setOf(u), r.corruptUrls)
        assertTrue(r.statusFaults.isEmpty())
    }

    @Test
    fun `FR2 status line is not in corrupt set`() {
        val r = FaultRules.parse(listOf("$u 503"))
        assertEquals(StatusFault(503, null), r.statusFaults[u])
        assertTrue(r.corruptUrls.isEmpty())
    }

    @Test
    fun `FR3 code with retry-after`() {
        val r = FaultRules.parse(listOf("$u\t429:3"))
        assertEquals(StatusFault(429, 3), r.statusFaults[u])
    }

    @Test
    fun `FR4 retry-after allowed with any code`() {
        assertEquals(StatusFault(503, 7), FaultRules.parse(listOf("$u 503:7")).statusFaults[u])
    }

    @Test
    fun `FR5 malformed lines are skipped`() {
        val lines = listOf(
            "$u abc", "$u 99", "$u 600", "$u 429:x", "$u 429:", "$u 429:-1", "$u 429:1:2",
            "$u 503 extra", "$u +503", "$u 503:99999999999999999999",
        )
        val r = FaultRules.parse(lines)
        assertTrue(r.corruptUrls.isEmpty())
        assertTrue(r.statusFaults.isEmpty())
    }

    @Test
    fun `FR6 blank lines ignored and boundaries accepted`() {
        val r = FaultRules.parse(listOf("", "   ", "$u 100", "$u/2 599"))
        assertEquals(StatusFault(100, null), r.statusFaults[u])
        assertEquals(StatusFault(599, null), r.statusFaults["$u/2"])
        assertTrue(r.corruptUrls.isEmpty())
    }

    @Test
    fun `FR7 missing or unreadable file means no faults`() {
        assertEquals(FaultRules.EMPTY, FaultRules.read(File(tmp.root, "missing.txt")))
        assertEquals(FaultRules.EMPTY, FaultRules.read(tmp.root))
    }
}
