package com.cleo.cleos.ai

import com.cleo.cleos.data.MemoryContext
import com.cleo.cleos.data.MemoryEmbeddingSettings
import com.cleo.cleos.data.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.math.sqrt

/** Opt-in semantic ranking of saved topic summaries. Raw history and memory details stay out. */
class MemoryEmbeddings(http: OkHttpClient, private val secrets: SecretStore) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
    private data class CacheKey(val owner: Long, val endpoint: String, val model: String, val hash: String)
    private val cache = LinkedHashMap<CacheKey, FloatArray>(128, 0.75f, true)

    suspend fun scores(config: MemoryEmbeddingSettings, owner: Long, query: String, documents: List<String>): List<Double>? {
        if (!config.enabled || documents.isEmpty()) return null
        val endpoint = config.endpoint() ?: return null
        val secretName = config.secretName() ?: return null
        return withTimeoutOrNull(3_000) {
            try {
                val key = secrets.secret(secretName).first()?.takeIf(String::isNotBlank) ?: return@withTimeoutOrNull null
                val model = config.model.trim()
                val indexed = documents.map { CacheKey(owner, endpoint.toString(), model, MemoryContext.hash(it)) to it }
                val saved = synchronized(cache) { indexed.map { cache[it.first] } }
                val missing = saved.indices.filter { saved[it] == null }
                val computed = request(endpoint.toString(), key, model, listOf(query) + missing.map { indexed[it].second })
                val queryVector = computed.first()
                val newVectors = missing.zip(computed.drop(1)).toMap()
                val vectors = saved.mapIndexed { i, prior -> prior ?: newVectors.getValue(i) }
                require(vectors.all { it.size == queryVector.size })
                synchronized(cache) {
                    for ((i, vector) in newVectors) cache[indexed[i].first] = vector
                    while (cache.size > 320) cache.remove(cache.keys.first())
                }
                vectors.map { cosine(queryVector, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun request(url: String, key: String, model: String, inputs: List<String>): List<FloatArray> {
        val body = buildJsonObject {
            put("model", model)
            put("input", JsonArray(inputs.map(::JsonPrimitive)))
        }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").post(body).build()
        return client.fetch(request) { response ->
            require(response.isSuccessful)
            val source = response.body.source()
            require(!source.request(6L * 1024 * 1024 + 1))
            decode(source.readUtf8(), inputs.size)
        }
    }

    companion object {
        internal fun decode(raw: String, count: Int): List<FloatArray> {
            val root = Json.parseToJsonElement(raw) as JsonObject
            val rows = root["data"] as JsonArray
            require(rows.size == count)
            val result = arrayOfNulls<FloatArray>(count)
            for (row in rows) {
                val entry = row as JsonObject
                val index = (entry["index"] as? JsonPrimitive)?.intOrNull ?: error("Embedding index missing")
                require(index in result.indices && result[index] == null)
                val values = entry["embedding"] as JsonArray
                require(values.size in 1..4_096)
                val vector = FloatArray(values.size) { i ->
                    (values[i] as? JsonPrimitive)?.floatOrNull?.takeIf(Float::isFinite) ?: error("Invalid embedding value")
                }
                result[index] = vector
            }
            val vectors = result.filterNotNull()
            require(vectors.size == count && vectors.all { it.size == vectors.first().size })
            return vectors
        }

        internal fun cosine(query: FloatArray, document: FloatArray): Double {
            require(query.size == document.size)
            var dot = 0.0
            var a = 0.0
            var b = 0.0
            for (i in query.indices) {
                val left = query[i].toDouble()
                val right = document[i].toDouble()
                dot += left * right
                a += left * left
                b += right * right
            }
            return if (a > 0 && b > 0) (dot / sqrt(a * b)).coerceIn(-1.0, 1.0) else 0.0
        }
    }
}
