package app.tvremote.core.search

import app.tvremote.core.net.LanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Finds the real app icon for a streaming service using Apple's public iTunes Search API
 * (no key needed): first by bundle id, then by app name.
 */
class AppIcons(private val http: OkHttpClient = LanHttp.client) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun iconUrl(service: StreamingService): String? = withContext(Dispatchers.IO) {
        for (bundle in service.bundleIds + service.iconBundleIds) {
            query("https://itunes.apple.com/lookup", "bundleId" to bundle)?.let { return@withContext it }
        }
        query(
            "https://itunes.apple.com/search",
            "term" to service.displayName, "entity" to "software", "limit" to "1",
        )
    }

    private fun query(base: String, vararg params: Pair<String, String>): String? = runCatching {
        val url = base.toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("country", "us")
        }.build()
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val results = json.parseToJsonElement(resp.body!!.string()).jsonObject["results"]?.jsonArray
            val first = results?.firstOrNull()?.jsonObject ?: return null
            first["artworkUrl512"]?.jsonPrimitive?.content ?: first["artworkUrl100"]?.jsonPrimitive?.content
        }
    }.getOrNull()
}
