package cz.openkviff.tv.data

import android.util.Log
import cz.openkviff.tv.App
import cz.openkviff.tv.api.Http
import cz.openkviff.tv.api.TAG
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Chci vidět" and "Rozkoukané" of a signed-in viewer, kept in their KVIFF.TV account the same
 * way kviff.tv keeps them: read from the user's record, changed through the same functions the
 * website calls. The on-device lists stay the source for drawing, so the home screen never
 * waits for the network; [pull] refreshes them from the account.
 */
class AccountLists(private val app: App) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutex = Mutex()
    private val prefs = app.getSharedPreferences("account_lists", 0)

    class Profile(val id: String, val name: String)

    // Changes made on this TV in the last few minutes. The account may not have them yet when
    // the home screen reads it right after the player closes, so they win over what it says.
    private val recentWant = HashMap<String, Pair<Boolean, Long>>()
    private val recentPosition = HashMap<String, Pair<Triple<Tile, Long, Long>, Long>>()
    private fun fresh(at: Long) = android.os.SystemClock.elapsedRealtime() - at < 5 * 60_000

    /** Profiles of the account, as of the last [pull]. */
    var profiles: List<Profile> = emptyList()
        private set

    /** Reads both lists from the account into the on-device lists. Returns true if anything changed. */
    suspend fun pull(): Boolean = mutex.withLock {
        val token = app.auth.idToken() ?: return false
        val uid = app.auth.uid ?: return false
        // The record's id is not the sign-in id: the token carries it, as kviff.tv reads it.
        val userId = app.auth.tivioUserId ?: run { Log.w(TAG, "Account lists: no user id in token"); return false }
        val resp = Http.request(
            "https://firestore.googleapis.com/v1/projects/tivio-production/databases/(default)/documents/users/$userId",
            headers = mapOf("Authorization" to "Bearer $token"),
        )
        if (!resp.ok) {
            Log.w(TAG, "Account lists: user record ${resp.code} ${resp.body.take(200)}")
            return false
        }
        val doc = decodeFields(resp.json().optJSONObject("fields"))

        profiles = doc.optJSONArray("profiles").objects().mapNotNull { p ->
            val id = p.optString("id").ifBlank { return@mapNotNull null }
            Profile(id, p.optString("name").ifBlank { "Profil" })
        }
        val profile = app.auth.profileId?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.singleOrNull()?.id
        app.auth.profileId = profile
        fun mine(e: JSONObject) = profile == null || e.optString("profileId").ifBlank { null } == profile

        val favorites = doc.optJSONArray("favorites").objects().filter(::mine)
            .mapNotNull { e -> videoId(e.optString("contentRef")) }.distinct()
        val history = doc.optJSONArray("watchHistory").objects().filter(::mine)
            .mapNotNull { e -> videoId(e.optString("videoRef"))?.let { it to e } }
            .distinctBy { it.first }

        // The first time on this account, lists made on the TV before signing in go up to it.
        val uploadKey = "uploaded:$uid:${profile.orEmpty()}"
        val upload = !prefs.getBoolean(uploadKey, false)
        val localWant = if (upload) app.want.tiles().filter { it.id !in favorites } else emptyList()
        val historyIds = history.map { it.first }.toSet()
        val localWatch = if (upload) app.watch.entries().filter { it.first.id !in historyIds } else emptyList()
        if (upload) {
            localWant.forEach { pushWant(it.id, true, token) }
            localWatch.forEach { (t, pos, dur) -> pushPosition(t.id, pos, dur, token) }
            prefs.edit().putBoolean(uploadKey, true).apply()
        }

        val ids = (favorites + history.map { it.first }).distinct()
        val cards = runCatching { Tivio.videos(ids) }.getOrElse {
            Log.w(TAG, "Account lists: cards failed: $it"); return false
        }.associateBy { it.id }

        val local = app.want.tiles().associateBy { it.id }
        var want = localWant + favorites.mapNotNull { cards[it] }
        recentWant.filterValues { fresh(it.second) }.forEach { (id, v) ->
            want = want.filter { it.id != id }
            if (v.first) (cards[id] ?: local[id])?.let { want = listOf(it) + want }
        }
        val known = app.watch.entries().associateBy { it.first.id }
        val watch = localWatch + history.mapNotNull { (id, e) ->
            val card = cards[id] ?: return@mapNotNull null
            val pos = e.optLong("position")
            val dur = e.optLong("videoDuration").takeIf { it > 0 }
                ?: e.optLong("duration").takeIf { it > 0 }
                ?: card.durationMs.takeIf { it > 0 }
                ?: known[id]?.third ?: 0L
            Triple(card, pos, dur)
        }.let { list ->
            val recent = recentPosition.values.filter { fresh(it.second) }.map { it.first }
            recent + list.filter { e -> recent.none { it.first.id == e.first.id } }
        }.filter { (_, pos, dur) -> pos > 30_000 && (dur <= 0 || pos < dur * 0.95) }

        Log.i(TAG, "Account lists: want=${want.size} watch=${watch.size} profiles=${profiles.size} chosen=${profile != null}")
        val before = signature()
        app.want.replace(want)
        app.watch.replace(watch)
        before != signature()
    }

    /** Adds or removes a film on the account's list; the on-device list is already updated. */
    fun setWant(tile: Tile, on: Boolean) {
        if (!app.auth.signedIn) return
        recentWant[tile.id] = on to android.os.SystemClock.elapsedRealtime()
        scope.launch {
            val token = app.auth.idToken() ?: return@launch
            pushWant(tile.id, on, token)
        }
    }

    /** Saves where the viewer stopped, so kviff.tv and the official apps can continue from there. */
    fun savePosition(tile: Tile, positionMs: Long, durationMs: Long) {
        if (!app.auth.signedIn) return
        recentPosition[tile.id] = Triple(tile, positionMs, durationMs) to android.os.SystemClock.elapsedRealtime()
        scope.launch {
            val token = app.auth.idToken() ?: return@launch
            pushPosition(tile.id, positionMs, durationMs, token)
        }
    }

    private suspend fun pushWant(id: String, on: Boolean, token: String) {
        val data = JSONObject()
            .put("action", if (on) "add" else "remove")
            .put("contentDocumentPath", "videos/$id")
        app.auth.profileId?.let { data.put("profileId", it) }
        runCatching { Tivio.call("updateFavorites", data, token) }
            .onFailure { Log.w(TAG, "updateFavorites failed: $it") }
    }

    private suspend fun pushPosition(id: String, positionMs: Long, durationMs: Long, token: String) {
        val data = JSONObject()
            .put("position", positionMs)
            .put("videoPath", "videos/$id")
        if (durationMs > 0) data.put("videoDuration", durationMs)
        app.auth.profileId?.let { data.put("profileId", it) }
        runCatching { Tivio.call("addWatchPosition", data, token) }
            .onFailure { Log.w(TAG, "addWatchPosition failed: $it") }
    }

    private fun signature() =
        app.want.tiles().joinToString { it.id } + "|" + app.watch.entries().joinToString { "${it.first.id}/${it.second}" }

    private fun videoId(ref: String): String? =
        ref.substringAfter("/documents/", ref).split('/').takeIf { it.size == 2 && it[0] == "videos" }?.get(1)

    companion object {
        /** Firestore REST values to plain JSON: references become their document path. */
        fun decodeFields(fields: JSONObject?): JSONObject {
            val out = JSONObject()
            fields?.keys()?.forEach { k -> out.put(k, decode(fields.optJSONObject(k))) }
            return out
        }

        private fun decode(v: JSONObject?): Any? = when {
            v == null -> JSONObject.NULL
            v.has("mapValue") -> decodeFields(v.optJSONObject("mapValue")?.optJSONObject("fields"))
            v.has("arrayValue") -> JSONArray().apply {
                val values = v.optJSONObject("arrayValue")?.optJSONArray("values") ?: JSONArray()
                for (i in 0 until values.length()) put(decode(values.optJSONObject(i)))
            }
            v.has("integerValue") -> v.optString("integerValue").toLongOrNull() ?: 0L
            v.has("doubleValue") -> v.optDouble("doubleValue")
            v.has("booleanValue") -> v.optBoolean("booleanValue")
            v.has("stringValue") -> v.optString("stringValue")
            v.has("timestampValue") -> v.optString("timestampValue")
            v.has("referenceValue") -> v.optString("referenceValue")
            else -> JSONObject.NULL
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
