package cz.openkviff.tv.data

import android.content.Context
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.TileType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Local "continue watching" list with resume positions. Kept small on purpose. */
class WatchStore(context: Context) {
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
    private var cache: MutableList<JSONObject>? = null

    private fun load(): MutableList<JSONObject> {
        cache?.let { return it }
        val arr = runCatching { JSONArray(prefs.getString("items", "[]")) }.getOrElse { JSONArray() }
        return MutableList(arr.length()) { arr.getJSONObject(it) }.also { cache = it }
    }

    private fun save(list: List<JSONObject>) {
        prefs.edit().putString("items", JSONArray(list).toString()).apply()
    }

    fun position(id: String): Long = load().firstOrNull { it.optString("id") == id }?.optLong("pos") ?: 0L

    fun update(tile: Tile, positionMs: Long, durationMs: Long) {
        val list = load()
        list.removeAll { it.optString("id") == tile.id }
        val finished = durationMs > 0 && positionMs > durationMs * 0.95
        if (positionMs > 30_000 && !finished) {
            list.add(0, JSONObject()
                .put("id", tile.id).put("title", tile.title).put("subtitle", tile.subtitle ?: "")
                .put("image", tile.image ?: "").put("backdrop", tile.backdrop ?: "")
                .put("description", tile.description ?: "")
                .put("pos", positionMs).put("dur", durationMs))
        }
        while (list.size > 20) list.removeAt(list.size - 1)
        save(list)
    }

    fun tiles(): List<Tile> = load().map {
        val dur = it.optLong("dur")
        Tile(
            id = it.optString("id"),
            type = TileType.VIDEO,
            title = it.optString("title"),
            subtitle = it.optString("subtitle").ifBlank { null },
            description = it.optString("description").ifBlank { null },
            image = it.optString("image").ifBlank { null },
            backdrop = it.optString("backdrop").ifBlank { null },
            durationMs = dur,
            progress = if (dur > 0) (it.optLong("pos").toFloat() / dur).coerceIn(0f, 1f) else 0f,
        )
    }
}

/** Raw screen responses on disk, so the app can draw the last catalog instantly at start. */
class ScreenCache(context: Context) {
    private val dir = File(context.cacheDir, "screens").apply { mkdirs() }

    class Entry(val json: JSONObject, val ageMs: Long)

    suspend fun read(screenId: String): Entry? = withContext(Dispatchers.IO) {
        val f = File(dir, "$screenId.json")
        if (!f.exists()) return@withContext null
        runCatching { Entry(JSONObject(f.readText()), System.currentTimeMillis() - f.lastModified()) }.getOrNull()
    }

    suspend fun write(screenId: String, json: JSONObject) = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(dir, "$screenId.tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(File(dir, "$screenId.json"))
        }
    }
}
