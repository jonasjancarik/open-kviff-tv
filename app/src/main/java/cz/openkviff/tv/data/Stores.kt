package cz.openkviff.tv.data

import android.content.Context
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.TileType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Entries saved before "clip" was stored: the search index gave clips the subtitle "Video".
private fun isClip(e: JSONObject) = e.optBoolean("clip", e.optString("subtitle") == "Video")

/** Local "continue watching" list with resume positions. Kept small on purpose. */
class WatchStore(context: Context) {
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
    private var cache: MutableList<JSONObject>? = null

    // Videos taken off the list on this TV. The account keeps its history (it has no way to
    // remove an entry), so they are filtered out here until the video is played again.
    private val hidden: MutableList<String> by lazy {
        runCatching { JSONArray(prefs.getString("hidden", "[]")) }.getOrElse { JSONArray() }
            .let { a -> MutableList(a.length()) { a.optString(it) } }
    }

    private fun saveHidden() {
        while (hidden.size > 100) hidden.removeAt(0)
        prefs.edit().putString("hidden", JSONArray(hidden).toString()).apply()
    }

    /** Takes a video off "Rozkoukané" on this TV. */
    fun hide(id: String) {
        val list = load()
        list.removeAll { it.optString("id") == id }
        save(list)
        if (id !in hidden) { hidden.add(id); saveHidden() }
    }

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
        if (hidden.remove(tile.id)) saveHidden()
        val list = load()
        list.removeAll { it.optString("id") == tile.id }
        val finished = durationMs > 0 && positionMs > durationMs * 0.95
        if (positionMs > 30_000 && !finished) {
            list.add(0, JSONObject()
                .put("id", tile.id).put("title", tile.title).put("subtitle", tile.subtitle ?: "")
                .put("image", tile.image ?: "").put("backdrop", tile.backdrop ?: "")
                .put("description", tile.description ?: "").put("clip", tile.clip)
                .put("pos", positionMs).put("dur", durationMs))
        }
        while (list.size > 20) list.removeAt(list.size - 1)
        save(list)
    }

    /** The list as (card, position, duration) in milliseconds, newest first. */
    fun entries(): List<Triple<Tile, Long, Long>> = tiles().zip(load()) { t, e -> Triple(t, e.optLong("pos"), e.optLong("dur")) }

    fun clear() { cache = mutableListOf(); save(emptyList()) }

    /** Replaces the whole list, newest first: (card, position, duration) in milliseconds. */
    fun replace(items: List<Triple<Tile, Long, Long>>) {
        val list = items.filter { it.first.id !in hidden }.take(20).map { (t, pos, dur) ->
            JSONObject()
                .put("id", t.id).put("title", t.title).put("subtitle", t.subtitle ?: "")
                .put("image", t.image ?: "").put("backdrop", t.backdrop ?: "")
                .put("description", t.description ?: "").put("clip", t.clip)
                .put("pos", pos).put("dur", dur)
        }.toMutableList()
        cache = list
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
            clip = isClip(it),
        )
    }
}

/** Local "Chci vidět" list: films saved for later, newest first. */
class WantStore(context: Context) {
    private val prefs = context.getSharedPreferences("want", Context.MODE_PRIVATE)
    private var cache: MutableList<JSONObject>? = null

    private fun load(): MutableList<JSONObject> {
        cache?.let { return it }
        val arr = runCatching { JSONArray(prefs.getString("items", "[]")) }.getOrElse { JSONArray() }
        return MutableList(arr.length()) { arr.getJSONObject(it) }.also { cache = it }
    }

    fun contains(id: String) = load().any { it.optString("id") == id }

    fun clear() = replace(emptyList())

    /** Replaces the whole list, newest first. */
    fun replace(tiles: List<Tile>) {
        val list = tiles.take(60).map(::entry).toMutableList()
        cache = list
        prefs.edit().putString("items", JSONArray(list).toString()).apply()
    }

    private fun entry(tile: Tile) = JSONObject()
        .put("id", tile.id).put("title", tile.title).put("subtitle", tile.subtitle ?: "")
        .put("image", tile.image ?: "").put("backdrop", tile.backdrop ?: "")
        .put("description", tile.description ?: "").put("dur", tile.durationMs)
        .put("clip", tile.clip)

    /** Adds or removes the film; returns whether it is now on the list. */
    fun toggle(tile: Tile): Boolean {
        val list = load()
        val had = list.removeAll { it.optString("id") == tile.id }
        if (!had) list.add(0, entry(tile))
        while (list.size > 60) list.removeAt(list.size - 1)
        prefs.edit().putString("items", JSONArray(list).toString()).apply()
        return !had
    }

    fun tiles(): List<Tile> = load().map {
        Tile(
            id = it.optString("id"),
            type = TileType.VIDEO,
            title = it.optString("title"),
            subtitle = it.optString("subtitle").ifBlank { null },
            description = it.optString("description").ifBlank { null },
            image = it.optString("image").ifBlank { null },
            backdrop = it.optString("backdrop").ifBlank { null },
            durationMs = it.optLong("dur"),
            clip = isClip(it),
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
