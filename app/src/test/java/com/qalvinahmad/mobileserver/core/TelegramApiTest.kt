package com.qalvinahmad.mobileserver.core

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TelegramApiTest {
    private val server = MockWebServer()
    private lateinit var api: TelegramApi

    @Before
    fun start() {
        server.start()
        api = TelegramApi(server.url("").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.shutdown()

    private fun answer(code: Int, body: String) =
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun `sends plain text to the chat`() {
        answer(200, """{"ok":true,"result":{}}""")
        assertEquals(TelegramApi.Result.Ok(Unit), api.send("1:x", "-42", "a_b *c* <d>"))
        val request = server.takeRequest()
        assertEquals("/bot1:x/sendMessage", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("-42", body.getString("chat_id"))
        assertEquals("a_b *c* <d>", body.getString("text"))
        assertFalse(body.has("parse_mode"))
    }

    @Test
    fun `waits as long as a rate limit asks`() {
        answer(429, """{"ok":false,"description":"Too Many Requests","parameters":{"retry_after":7}}""")
        assertEquals(TelegramApi.Result.Retry("Too Many Requests", 7_000), api.send("1:x", "1", "t"))
    }

    @Test
    fun `retries server errors and a dead connection`() {
        answer(502, "bad gateway")
        assertTrue(api.send("1:x", "1", "t") is TelegramApi.Result.Retry)
        server.shutdown()
        assertTrue(api.send("1:x", "1", "t") is TelegramApi.Result.Retry)
    }

    @Test
    fun `gives up on a wrong token or chat and never repeats the token`() {
        answer(401, """{"ok":false,"description":"Unauthorized"}""")
        val token = api.send("1:secret", "1", "t") as TelegramApi.Result.Failed
        assertFalse(token.message.contains("secret"))
        answer(400, """{"ok":false,"description":"Bad Request: chat not found"}""")
        assertEquals(
            TelegramApi.Result.Failed("Bad Request: chat not found"),
            api.send("1:x", "1", "t"),
        )
    }

    @Test
    fun `finds the latest chat`() {
        answer(
            200,
            """{"ok":true,"result":[
                {"update_id":1,"message":{"chat":{"id":5,"first_name":"Ana"}}},
                {"update_id":2,"message":{"chat":{"id":-1001234567890,"title":"Ops"}}},
                {"update_id":3,"poll":{}}]}""",
        )
        assertEquals(
            TelegramApi.Result.Ok(TelegramApi.Chat("-1001234567890", "Ops")),
            api.latestChat("1:x"),
        )
        answer(200, """{"ok":true,"result":[]}""")
        assertEquals(TelegramApi.Result.Ok(null), api.latestChat("1:x"))
    }
}
