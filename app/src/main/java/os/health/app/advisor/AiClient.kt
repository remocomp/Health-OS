package os.health.app.advisor

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import os.health.app.vault.ProviderConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal clients for the AI providers the user can connect with their own key. Plain HTTPS, no SDKs.
 * The key is sent only to the provider's own host, in a header.
 */
class AiClient(private val cfg: ProviderConfig, private val timeoutMs: Int = 180_000) {
    companion object {
        val PROVIDERS = listOf("gemini", "anthropic", "openai")
        fun defaultBase(provider: String) = when (provider) {
            "gemini" -> "https://generativelanguage.googleapis.com/v1beta"
            "anthropic" -> "https://api.anthropic.com/v1"
            else -> "https://api.openai.com/v1"
        }
        private val json = Json { ignoreUnknownKeys = true }
    }

    class AiException(message: String, val code: Int = 0) : IOException(message) {
        /** Busy, rate limited or a passing server error: worth a retry or another model. */
        val transient get() = code == 429 || code == 500 || code == 502 || code == 503 || code == 504 || code == 529
    }

    private fun base() = cfg.baseUrl.ifBlank { defaultBase(cfg.name) }.trimEnd('/')

    private fun headers(): Map<String, String> = when (cfg.name) {
        "gemini" -> mapOf("x-goog-api-key" to cfg.apiKey)
        "anthropic" -> mapOf("x-api-key" to cfg.apiKey, "anthropic-version" to "2023-06-01")
        else -> mapOf("Authorization" to "Bearer ${cfg.apiKey}")
    }

    private fun http(method: String, url: String, body: String?): JsonObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000; c.readTimeout = timeoutMs
            headers().forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val obj = try { json.parseToJsonElement(text).jsonObject } catch (e: Exception) { null }
            if (code !in 200..299) {
                val msg = obj?.get("error")?.let { e -> (e as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: e.toString() } ?: text.take(300)
                throw AiException("HTTP $code: $msg", code)
            }
            return obj ?: throw AiException("The provider returned something that is not JSON")
        } finally { c.disconnect() }
    }

    /** Model names the key can use for text generation. */
    fun listModels(): List<String> = when (cfg.name) {
        "gemini" -> http("GET", "${base()}/models?pageSize=200", null)["models"]?.jsonArray.orEmpty().mapNotNull { m ->
            val o = m.jsonObject
            val methods = o["supportedGenerationMethods"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            o["name"]?.jsonPrimitive?.content?.takeIf { "generateContent" in methods }
        }
        else -> http("GET", "${base()}/models", null)["data"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
    }

    /**
     * Like [complete], but rides out a busy model: two retries with a pause, then the next models in order of preference
     * from the key's own list. Returns the reply and the model that gave it.
     */
    fun completeResilient(system: String, user: String, jsonOut: Boolean, onStatus: (String) -> Unit = {}): Pair<String, String> =
        resilient(onStatus) { it.complete(system, user, jsonOut) }

    fun completeFileResilient(system: String, user: String, bytes: ByteArray, mime: String, onStatus: (String) -> Unit = {}): Pair<String, String> =
        resilient(onStatus) { it.completeFile(system, user, bytes, mime) }

    private fun resilient(onStatus: (String) -> Unit, call: (AiClient) -> String): Pair<String, String> {
        var last: Exception? = null
        val tried = mutableListOf<String>()
        fun attempt(model: String): String? {
            val c = AiClient(cfg.copy(model = model), timeoutMs)
            for (i in 0 until 3) {
                try { return call(c) } catch (e: AiException) {
                    last = e
                    if (!e.transient) throw e
                    if (i < 2) { onStatus(model); Thread.sleep(if (i == 0) 3_000L else 8_000L) }
                }
            }
            return null
        }
        tried += cfg.model
        attempt(cfg.model)?.let { return it to cfg.model }
        val others = try { os.health.core.advisor.ModelPicker.ranked(cfg.name, listModels()) } catch (e: Exception) { emptyList() }
        for (m in others.filter { it != cfg.model }.take(3)) {
            tried += m
            onStatus(m)
            attempt(m)?.let { return it to m }
        }
        throw AiException("All models were busy (${tried.joinToString { it.removePrefix("models/") }}). ${last?.message ?: ""}".trim(), 503)
    }

    /** One request with one attached image or PDF (a training program page). The reply is asked for as JSON. */
    fun completeFile(system: String, user: String, bytes: ByteArray, mime: String): String {
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        return when (cfg.name) {
            "gemini" -> {
                val model = cfg.model.let { if (it.startsWith("models/")) it else "models/$it" }
                val body = buildJsonObject {
                    putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", system) }) } }
                    putJsonArray("contents") { add(buildJsonObject { put("role", "user"); putJsonArray("parts") {
                        add(buildJsonObject { putJsonObject("inline_data") { put("mime_type", mime); put("data", b64) } })
                        add(buildJsonObject { put("text", user) })
                    } }) }
                    putJsonObject("generationConfig") { put("temperature", 0.1); put("maxOutputTokens", 16384); put("responseMimeType", "application/json") }
                }
                val r = http("POST", "${base()}/$model:generateContent", body.toString())
                r["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                    .filter { (it.jsonObject["thought"]?.jsonPrimitive?.content) != "true" }
                    .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("").ifBlank { throw AiException("Empty answer") }
            }
            "anthropic" -> {
                val body = buildJsonObject {
                    put("model", cfg.model); put("max_tokens", 8000); put("system", system); put("temperature", 0.1)
                    putJsonArray("messages") { add(buildJsonObject { put("role", "user"); putJsonArray("content") {
                        add(buildJsonObject {
                            put("type", if (mime == "application/pdf") "document" else "image")
                            putJsonObject("source") { put("type", "base64"); put("media_type", mime); put("data", b64) }
                        })
                        add(buildJsonObject { put("type", "text"); put("text", user) })
                    } }) }
                }
                http("POST", "${base()}/messages", body.toString())["content"]?.jsonArray.orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.content }.joinToString("").ifBlank { throw AiException("Empty answer") }
            }
            else -> {
                if (mime == "application/pdf") throw AiException("This provider cannot read PDF files. Use a photo or paste the text.")
                val body = buildJsonObject {
                    put("model", cfg.model); put("temperature", 0.1)
                    putJsonArray("messages") {
                        add(buildJsonObject { put("role", "system"); put("content", system) })
                        add(buildJsonObject { put("role", "user"); putJsonArray("content") {
                            add(buildJsonObject { put("type", "text"); put("text", user) })
                            add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:$mime;base64,$b64") } })
                        } })
                    }
                    putJsonObject("response_format") { put("type", "json_object") }
                }
                http("POST", "${base()}/chat/completions", body.toString())["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content?.ifBlank { null } ?: throw AiException("Empty answer")
            }
        }
    }

    /** One request, one reply. [jsonOut] asks the provider for a JSON-only reply where it supports that. */
    fun complete(system: String, user: String, jsonOut: Boolean): String = when (cfg.name) {
        "gemini" -> {
            val model = cfg.model.let { if (it.startsWith("models/")) it else "models/$it" }
            val body = buildJsonObject {
                putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", system) }) } }
                putJsonArray("contents") { add(buildJsonObject { put("role", "user"); putJsonArray("parts") { add(buildJsonObject { put("text", user) }) } }) }
                putJsonObject("generationConfig") {
                    put("temperature", 0.3)
                    put("maxOutputTokens", 16384)
                    if (jsonOut) put("responseMimeType", "application/json")
                }
            }
            val r = http("POST", "${base()}/$model:generateContent", body.toString())
            val cand = r["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw AiException("No answer" + (r["promptFeedback"]?.let { " ($it)" } ?: ""))
            cand["content"]?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                .filter { (it.jsonObject["thought"]?.jsonPrimitive?.content) != "true" }
                .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("")
                .ifBlank { throw AiException("Empty answer (${cand["finishReason"]?.jsonPrimitive?.content ?: "unknown reason"})") }
        }
        "anthropic" -> {
            val body = buildJsonObject {
                put("model", cfg.model); put("max_tokens", 8000); put("system", system); put("temperature", 0.3)
                putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", user) }) }
            }
            http("POST", "${base()}/messages", body.toString())["content"]?.jsonArray.orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.content }.joinToString("")
                .ifBlank { throw AiException("Empty answer") }
        }
        else -> {
            val body = buildJsonObject {
                put("model", cfg.model); put("temperature", 0.3)
                putJsonArray("messages") {
                    add(buildJsonObject { put("role", "system"); put("content", system) })
                    add(buildJsonObject { put("role", "user"); put("content", user) })
                }
                if (jsonOut) putJsonObject("response_format") { put("type", "json_object") }
            }
            http("POST", "${base()}/chat/completions", body.toString())["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                ?.ifBlank { null } ?: throw AiException("Empty answer")
        }
    }
}

