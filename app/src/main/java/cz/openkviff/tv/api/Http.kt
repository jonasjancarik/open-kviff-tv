package cz.openkviff.tv.api

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

const val TAG = "OpenKviff"

/** A failed call to one of the services, with a message meant for the viewer. */
class ApiException(val status: String, message: String, val httpCode: Int = 0) : IOException(message)

object Http {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    const val USER_AGENT = "OpenKviff/0.1 (Android TV)"

    @Volatile private var _client: OkHttpClient? = null

    fun init(cacheDir: File) {
        if (_client != null) return
        _client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .cache(Cache(File(cacheDir, "http"), 16L * 1024 * 1024))
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            .build()
    }

    val client: OkHttpClient
        get() = _client ?: error("Http.init was not called")

    class Response(val code: Int, val body: String) {
        val ok get() = code in 200..299
        fun json(): JSONObject = if (body.isBlank()) JSONObject() else JSONObject(body)
        fun jsonArray(): JSONArray = JSONArray(body)
    }

    suspend fun request(
        url: String,
        method: String = "GET",
        json: Any? = null,
        form: Map<String, String>? = null,
        headers: Map<String, String> = emptyMap(),
    ): Response = withContext(Dispatchers.IO) {
        val body: RequestBody? = when {
            json != null -> json.toString().toRequestBody(JSON)
            form != null -> FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            method == "GET" -> null
            else -> ByteArray(0).toRequestBody(null)
        }
        val req = Request.Builder().url(url).method(method, body).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        val started = System.nanoTime()
        try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                Log.d(TAG, "$method ${url.substringBefore('?').takeLast(80)} -> ${resp.code} in ${(System.nanoTime() - started) / 1_000_000} ms")
                Response(resp.code, text)
            }
        } catch (e: IOException) {
            Log.w(TAG, "$method $url failed: $e")
            throw ApiException("NETWORK", "Nepodařilo se spojit se serverem. Zkontrolujte připojení k internetu.")
        }
    }
}
