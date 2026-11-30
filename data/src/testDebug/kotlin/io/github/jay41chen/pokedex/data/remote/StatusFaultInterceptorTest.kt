package io.github.jay41chen.pokedex.data.remote

import io.github.jay41chen.pokedex.data.logging.DataLogger
import java.io.File
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StatusFaultInterceptorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val url = "http://localhost/api/v2/pokemon/25"

    /** Terminal interceptor standing in for cache + network; counts how often it is reached. */
    private class Terminal : Interceptor {
        var proceeds = 0
        override fun intercept(chain: Interceptor.Chain): Response {
            proceeds++
            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("real".toResponseBody(null))
                .build()
        }
    }

    private class RecordingSleeper : Sleeper {
        val sleeps = mutableListOf<Long>()
        override fun sleep(millis: Long) {
            sleeps += millis
        }
    }

    /** Counts attempts that reach the fault interceptor (sits between Retry and Status). */
    private var attempts = 0

    private fun faultFile(text: String): File = tmp.newFile("fault_urls.txt").apply { writeText(text) }

    private fun client(file: File, terminal: Terminal, sleeper: Sleeper? = null): OkHttpClient =
        OkHttpClient.Builder()
            .apply { if (sleeper != null) addInterceptor(RetryInterceptor(sleeper, DataLogger { _, _ -> })) }
            .addInterceptor { chain -> attempts++; chain.proceed(chain.request()) }
            .addInterceptor(StatusFaultInterceptor(file))
            .addInterceptor(terminal)
            .build()

    private fun OkHttpClient.get(u: String = url): Response =
        newCall(Request.Builder().url(u).build()).execute()

    @Test
    fun `SF1 matching URL returns code without proceeding`() {
        val t = Terminal()
        client(faultFile("$url 503\n"), t).get().use { r ->
            assertEquals(503, r.code)
            assertNull(r.header("Retry-After"))
        }
        assertEquals(0, t.proceeds)
    }

    @Test
    fun `SF2 429 with retry-after sets header`() {
        val t = Terminal()
        client(faultFile("$url 429:3\n"), t).get().use { r ->
            assertEquals(429, r.code)
            assertEquals("3", r.header("Retry-After"))
        }
        assertEquals(0, t.proceeds)
    }

    @Test
    fun `SF3 non-matching URL proceeds exactly once`() {
        val t = Terminal()
        client(faultFile("$url/other 503\n"), t).get().use { r ->
            assertEquals(200, r.code)
        }
        assertEquals(1, t.proceeds)
    }

    @Test
    fun `SF4 URL-only line proceeds`() {
        val t = Terminal()
        client(faultFile("$url\n"), t).get().use { r -> assertEquals(200, r.code) }
        assertEquals(1, t.proceeds)
    }

    @Test
    fun `SF5 missing file proceeds`() {
        val t = Terminal()
        client(File(tmp.root, "missing.txt"), t).get().use { r -> assertEquals(200, r.code) }
        assertEquals(1, t.proceeds)
    }

    @Test
    fun `SF6 through RetryInterceptor 503 is attempted four times`() {
        val t = Terminal()
        val s = RecordingSleeper()
        client(faultFile("$url 503\n"), t, s).get().use { r -> assertEquals(503, r.code) }
        assertEquals(RetryInterceptor.MAX_ATTEMPTS, attempts)
        assertEquals(RetryInterceptor.MAX_ATTEMPTS - 1, s.sleeps.size)
        assertEquals(0, t.proceeds)
    }

    @Test
    fun `SF7 through RetryInterceptor 429 retry-after 3 waits 3000 ms`() {
        val t = Terminal()
        val s = RecordingSleeper()
        client(faultFile("$url 429:3\n"), t, s).get().use { r -> assertEquals(429, r.code) }
        assertEquals(List(3) { 3000L }, s.sleeps)
        assertEquals(RetryInterceptor.MAX_ATTEMPTS, attempts)
        assertEquals(0, t.proceeds)
    }

    @Test
    fun `SF8 through RetryInterceptor 429 retry-after 10 returns immediately`() {
        val t = Terminal()
        val s = RecordingSleeper()
        client(faultFile("$url 429:10\n"), t, s).get().use { r ->
            assertEquals(429, r.code)
            assertEquals("10", r.header("Retry-After"))
        }
        assertTrue(s.sleeps.isEmpty())
        assertEquals(1, attempts)
        assertEquals(0, t.proceeds)
    }
}
