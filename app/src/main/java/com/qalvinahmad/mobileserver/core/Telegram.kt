package com.qalvinahmad.mobileserver.core

import android.content.SharedPreferences
import com.qalvinahmad.mobileserver.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TelegramState(
    val tokenSet: Boolean = false,
    val chatId: String = "",
    /** Alerts waiting for a connection. */
    val queued: Int = 0,
    val message: String? = null,
    val failed: Boolean = false,
) {
    val configured: Boolean get() = tokenSet && chatId.isNotBlank()
}

/** The two Bot API calls the app needs. Holds no state, so it can be tested without Android. */
class TelegramApi(
    private val base: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .build(),
) {
    data class Chat(val id: String, val name: String)

    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>

        /** Worth trying again: no network, rate limit, or trouble on Telegram's side. */
        data class Retry(val message: String, val afterMs: Long?) : Result<Nothing>

        /** Wrong token, unknown chat, blocked bot. Repeating it cannot help. */
        data class Failed(val message: String) : Result<Nothing>
    }

    fun send(token: String, chatId: String, text: String): Result<Unit> =
        call(
            token,
            "sendMessage",
            JSONObject().put("chat_id", chatId).put("text", text.take(MAX_TEXT)),
        ) { }

    /** The chat that most recently wrote to the bot, or null when nobody has yet. */
    fun latestChat(token: String): Result<Chat?> =
        call(token, "getUpdates", JSONObject().put("timeout", 0)) { body ->
            val updates = body.optJSONArray("result")
            (0 until (updates?.length() ?: 0)).reversed().firstNotNullOfOrNull { index ->
                val update = updates?.optJSONObject(index)
                val chat = listOf("message", "channel_post", "my_chat_member")
                    .firstNotNullOfOrNull { update?.optJSONObject(it) }
                    ?.optJSONObject("chat")
                chat?.let {
                    Chat(
                        id = it.getLong("id").toString(),
                        name = it.optString("title").ifBlank { it.optString("first_name") }
                            .ifBlank { it.optString("username") },
                    )
                }
            }
        }

    private fun <T> call(
        token: String,
        method: String,
        payload: JSONObject,
        read: (JSONObject) -> T,
    ): Result<T> = try {
        val request = Request.Builder()
            .url("$base/bot$token/$method")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val body = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
            val reason = body?.optString("description").orEmpty().ifBlank { "HTTP ${response.code}" }
            when {
                response.isSuccessful && body != null -> Result.Ok(read(body))
                response.code == 429 -> {
                    val seconds = body?.optJSONObject("parameters")?.optLong("retry_after") ?: 0
                    Result.Retry(reason, seconds.coerceAtLeast(1) * 1000)
                }
                response.code >= 500 -> Result.Retry(reason, null)
                // Telegram answers 404 when the token does not have the right shape at all.
                response.code == 401 || response.code == 404 ->
                    Result.Failed("Telegram does not accept this bot token.")
                else -> Result.Failed(reason)
            }
        }
    } catch (e: IOException) {
        Result.Retry("No connection to Telegram.", null)
    } catch (e: IllegalArgumentException) {
        // The URL carries the token, so the exception text must not reach the screen or a log.
        Result.Failed("Telegram does not accept this bot token.")
    }

    private companion object {
        const val MAX_TEXT = 4000
    }
}

/**
 * Delivers alerts to one Telegram chat. Alerts wait in memory while the phone is offline and
 * keep their original time, so an outage still shows up once the connection returns.
 */
class Telegram(
    private val secrets: SharedPreferences?,
    private val api: TelegramApi = TelegramApi(BuildConfig.TELEGRAM_API),
    private val device: String = android.os.Build.MODEL,
) {
    private val _state = MutableStateFlow(
        TelegramState(tokenSet = token().isNotBlank(), chatId = chatId()),
    )
    val state: StateFlow<TelegramState> = _state.asStateFlow()

    private val queue = ArrayDeque<Alert>()

    private fun token(): String = read(KEY_TOKEN)
    private fun chatId(): String = read(KEY_CHAT)
    private fun read(key: String) =
        runCatching { secrets?.getString(key, "") }.getOrNull().orEmpty()

    /** A blank [token] keeps the saved one, because the app never shows it again. */
    fun save(token: String, chatId: String) {
        val edited = runCatching {
            checkNotNull(secrets).edit().apply {
                if (token.isNotBlank()) putString(KEY_TOKEN, token.trim())
                putString(KEY_CHAT, chatId.trim())
            }.commit()
        }.getOrDefault(false)
        _state.update {
            it.copy(
                tokenSet = token().isNotBlank(),
                chatId = chatId(),
                message = if (edited) null else "Could not save to the encrypted store.",
                failed = !edited,
            )
        }
    }

    fun disconnect() {
        runCatching { secrets?.edit()?.remove(KEY_TOKEN)?.remove(KEY_CHAT)?.commit() }
        clearQueue()
        _state.value = TelegramState()
    }

    suspend fun findChat(typedToken: String): TelegramApi.Chat? = withContext(Dispatchers.IO) {
        when (val result = api.latestChat(typedToken.trim().ifBlank { token() })) {
            is TelegramApi.Result.Ok -> result.value.also { chat ->
                if (chat == null) {
                    report("No messages yet. Open your bot in Telegram, send it /start, then try again.", true)
                } else {
                    report("Found ${chat.name.ifBlank { "chat ${chat.id}" }}. Save to use it.", false)
                }
            }
            is TelegramApi.Result.Retry -> null.also { report(result.message, true) }
            is TelegramApi.Result.Failed -> null.also { report(result.message, true) }
        }
    }

    /** Sends right away and reports the outcome, unlike [enqueue]. */
    suspend fun sendTest() = withContext(Dispatchers.IO) {
        val alert = Alert(AlertLevel.INFO, "Test message", "Alerts from this phone will arrive here.")
        when (val result = api.send(token(), chatId(), alert.render(device))) {
            is TelegramApi.Result.Ok -> report("Test message sent.", false)
            is TelegramApi.Result.Retry -> report(result.message, true)
            is TelegramApi.Result.Failed -> report(result.message, true)
        }
    }

    fun enqueue(alert: Alert) {
        if (!_state.value.configured) return
        synchronized(queue) {
            queue.addLast(alert)
            while (queue.size > MAX_QUEUE) queue.removeFirst()
            publishQueue()
        }
    }

    fun clearQueue() = synchronized(queue) {
        queue.clear()
        publishQueue()
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            var backoff = MIN_BACKOFF_MS
            while (true) {
                _state.first { it.queued > 0 }
                val alert = synchronized(queue) { queue.firstOrNull() } ?: continue
                when (val result = api.send(token(), chatId(), alert.render(device))) {
                    is TelegramApi.Result.Ok -> {
                        remove(alert)
                        backoff = MIN_BACKOFF_MS
                        report("Last alert delivered.", false)
                    }
                    is TelegramApi.Result.Retry -> {
                        report("${result.message} Trying again soon.", true)
                        delay(result.afterMs ?: backoff)
                        if (result.afterMs == null) backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                    }
                    is TelegramApi.Result.Failed -> {
                        remove(alert)
                        report(result.message, true)
                    }
                }
            }
        }
    }

    private fun remove(alert: Alert) = synchronized(queue) {
        queue.remove(alert)
        publishQueue()
    }

    private fun publishQueue() {
        _state.update { it.copy(queued = queue.size) }
    }

    private fun report(message: String, failed: Boolean) {
        _state.update { it.copy(message = message, failed = failed) }
    }

    private companion object {
        const val KEY_TOKEN = "telegram_token"
        const val KEY_CHAT = "telegram_chat"
        const val MAX_QUEUE = 50
        const val MIN_BACKOFF_MS = 5_000L
        const val MAX_BACKOFF_MS = 120_000L
    }
}
