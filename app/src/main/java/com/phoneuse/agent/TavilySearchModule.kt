package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Web search with an automatic fallback chain (our fork): Tavily keyless first, then Bing's RSS endpoint,
 * Google News RSS, Google's HTML results, and finally Wikipedia's search API. Tavily's keyless tier is
 * rate-limited per IP (HTTP 429 on shared VPN addresses), so every failure records its reason and the next
 * engine gets the query; the result header names the engine that answered. No keys anywhere.
 */
internal class TavilySearchModule(shared: OkHttpClient? = null) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "web_search",
            "Search the internet for current information: news, prices, facts, versions, anything recent or " +
                "you are unsure about. Tries several engines automatically (Tavily, Bing, Google News, " +
                "Google, Wikipedia) and returns result titles, URLs and snippets. Prefer this over guessing " +
                "when a question needs live data.",
            schema(listOf("query"), mapOf("query" to prop("string", "What to search for"))),
        ),
    )

    private val http: OkHttpClient = (shared?.newBuilder() ?: OkHttpClient.Builder())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != "web_search") return ToolResult("ERROR: unknown tool $name", null, null, null)
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) return ToolResult("ERROR: missing query", null, null, null)
        return withContext(Dispatchers.IO) { search(query) }
    }

    private fun search(query: String): ToolResult {
        val failures = mutableListOf<String>()
        val engines: List<Pair<String, (String) -> String?>> = listOf(
            "Tavily" to { q -> tavily(q) },
            "Bing" to { q -> rss("https://www.bing.com/search?q=${enc(q)}&format=rss") },
            "Google News" to { q -> rss("https://news.google.com/rss/search?q=${enc(q)}&hl=en-US&gl=US&ceid=US:en") },
            "Google" to { q -> googleHtml(q) },
            "Wikipedia" to { q -> wikipedia(q) },
        )
        for ((engine, fetch) in engines) {
            try {
                val text = fetch(query)
                if (!text.isNullOrBlank()) {
                    return ToolResult("Web search results for: $query (via $engine)\n\n$text", null, null, null)
                }
                failures += "$engine: no results"
            } catch (e: Exception) {
                failures += "$engine: ${e.message}"
            }
        }
        return ToolResult(
            "ERROR: every search engine failed — ${failures.joinToString("; ")}. " +
                "Answer honestly with what you know or ask the user.",
            null, null, null,
        )
    }

    // ---- engines ---------------------------------------------------------------------------

    private fun tavily(query: String): String? {
        val payload = buildJsonObject {
            put("query", query)
            put("max_results", 8)
        }.toString()
        val request = Request.Builder()
            .url("https://api.tavily.com/search")
            .header("X-Tavily-Access-Mode", "keyless")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val body = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            response.body?.string() ?: throw Exception("empty response")
        }
        val root = Json.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) {
            val err = root["error"]?.jsonObject
            throw Exception(err?.get("code")?.jsonPrimitive?.contentOrNull ?: "error")
        }
        val results = root["results"] as? JsonArray ?: return null
        if (results.isEmpty()) return null
        return buildString {
            for (item in results) {
                val obj = item as? JsonObject ?: continue
                val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: continue
                val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: continue
                val snippet = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                append(title).append(" - ").append(url).append('\n')
                if (snippet.isNotEmpty()) append("  ").append(snippet.take(300)).append('\n')
            }
        }
    }

    /** Bing RSS and Google News RSS share this parser (both are standard RSS with title/link/description). */
    private fun rss(url: String): String? {
        val body = get(url)
        val out = StringBuilder()
        for (m in ITEM.findAll(body)) {
            val block = m.groupValues[1]
            val title = unescape(stripTags(extract(block, "title"))).trim()
            val link = extract(block, "link").trim()
            val desc = unescape(stripTags(extract(block, "description"))).trim()
            if (title.isEmpty() || link.isEmpty() || !link.startsWith("http")) continue
            out.append(title).append(" - ").append(link).append('\n')
            if (desc.isNotEmpty()) out.append("  ").append(desc.take(300)).append('\n')
            if (out.length > 6000) break
        }
        return if (out.isEmpty()) null else out.toString()
    }

    private fun googleHtml(query: String): String? {
        val body = get("https://www.google.com/search?q=${enc(query)}&num=10&hl=en")
        if (body.contains("detected unusual traffic") || body.contains("/sorry/")) throw Exception("captcha")
        val out = StringBuilder()
        for (m in GOOGLE_URL.findAll(body)) {
            val url = m.groupValues[1]
            if (url.contains("google.")) continue
            val title = unescape(stripTags(m.groupValues[2])).replace(Regex("\\s+"), " ").trim()
            if (title.length < 8 || title.length > 200) continue
            out.append(title).append(" - ").append(url).append('\n')
            if (out.length > 4000) break
        }
        return if (out.isEmpty()) null else out.toString()
    }

    private fun wikipedia(query: String): String? {
        val body = get(
            "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${enc(query)}" +
                "&format=json&srlimit=5",
        )
        val arr = JSONObject(body).optJSONObject("query")?.optJSONArray("search") ?: return null
        if (arr.length() == 0) return null
        val out = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val title = o.optString("title")
            if (title.isEmpty()) continue
            val snippet = unescape(stripTags(o.optString("snippet"))).trim()
            val url = "https://en.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
            out.append(title).append(" - ").append(url).append('\n')
            if (snippet.isNotEmpty()) out.append("  ").append(snippet.take(300)).append('\n')
        }
        return out.toString()
    }

    // ---- helpers ---------------------------------------------------------------------------

    private fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept-Language", "en")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            return response.body?.string() ?: throw Exception("empty response")
        }
    }

    private fun extract(block: String, tag: String): String {
        val m = Regex("<$tag>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</$tag>", RegexOption.DOT_MATCHES_ALL)
            .find(block)
        return m?.groupValues?.get(1) ?: ""
    }

    private fun stripTags(s: String): String = Regex("<[^>]+>").replace(s, " ")

    private fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&#x27;", "'").replace("&nbsp;", " ")
        .replace("&#x2F;", "/").replace("&amp;", "&")

    private fun enc(q: String): String = URLEncoder.encode(q, "UTF-8")

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
        private val ITEM = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
        private val GOOGLE_URL =
            Regex("<a href=\"/url\\?q=(https?://[^&\"]+)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
    }
}
