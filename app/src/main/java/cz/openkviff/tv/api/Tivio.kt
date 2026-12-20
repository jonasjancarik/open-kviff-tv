package cz.openkviff.tv.api

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * KVIFF.TV runs on the Tivio platform. This talks to the same public endpoints
 * the kviff.tv website and the official TV apps use:
 *  - Tivio cloud functions for screens, rows and playback URLs,
 *  - Algolia for search and collection contents.
 */
object Tivio {
    const val ORG_ID = "t9MsEI24hFFMzEjOSrNB"
    const val ORG_PATH = "organizations/$ORG_ID"
    const val TENANT_ID = "X9MsEI24hFFMzEjOSrNB-oehrc"
    const val API_KEY = "AIzaSyB02udgMkNLADkLJ_w5YNBMR2VR1WHfusI"
    private const val FUNCTIONS = "https://europe-west3-tivio-production.cloudfunctions.net"
    private const val LANGUAGE = "cs"

    private const val ALGOLIA_APP = "OL4UZ1QNHS"
    private const val ALGOLIA_HOST = "https://ol4uz1qnhs-dsn.algolia.net/1/indexes"
    // Public, search-only key used by kviff.tv itself.
    private const val ALGOLIA_KEY =
        "NTdiZTE4MWI4NGYzYWU0ZGE1ZDVlNWVmZWM2MGFkYWE4NWI2ODNhMTVmMTkxMTg2YWIwMzQwNmQzYzEzMDE2MHJlc3RyaWN0SW5kaWNlcz0lNUIlMjJ2aWRlb3MlMjIlMkMlMjJ2aWRlb3NfY3JlYXRlZF9kZXNjJTIyJTJDJTIydGFncyUyMiUyQyUyMnR2Q2hhbm5lbHMlMjIlNUQ="
    /** The tag type kviff.tv uses for actors (globalTagTypes, tagTypeId "actor"). */
    private const val ACTOR_TAG_TYPE = "globalTagTypes/o3bkScX5GkTONI4AOC3J"
    private const val VISIBLE = "isDraft:false AND isDuplicate:false AND hide:false"

    /** Calls a Firebase "callable" function and returns its `result`. */
    suspend fun call(name: String, data: JSONObject, idToken: String? = null): Any? {
        val headers = buildMap { if (idToken != null) put("Authorization", "Bearer $idToken") }
        val resp = Http.request("$FUNCTIONS/$name", "POST", JSONObject().put("data", data), headers = headers)
        val json = runCatching { resp.json() }.getOrElse { JSONObject() }
        json.optJSONObject("error")?.let { err ->
            val status = err.optString("status", "UNKNOWN")
            Log.w(TAG, "$name failed: $status ${err.optString("message")}")
            throw ApiException(status, err.optString("message", "Chyba služby ($status)"), resp.code)
        }
        if (!resp.ok) throw ApiException("HTTP_${resp.code}", "Služba vrátila chybu ${resp.code}.", resp.code)
        return json.opt("result")
    }

    // ---- Catalog -------------------------------------------------------------------------

    suspend fun rowsRaw(screenId: String, tilesPerRow: Int = 12): JSONObject {
        val data = JSONObject()
            .put("organizationId", ORG_ID)
            .put("screenId", screenId)
            .put("offset", 0)
            .put("limit", 30)
            .put("initialTilesCount", tilesPerRow)
            .put("organizationLanguage", LANGUAGE)
        return call("getRowsInScreen3", data) as? JSONObject ?: JSONObject()
    }

    fun parseRows(result: JSONObject): List<Row> {
        val items = result.optJSONArray("items") ?: return emptyList()
        val rows = ArrayList<Row>(items.length())
        for (i in 0 until items.length()) {
            val r = items.optJSONObject(i) ?: continue
            val tilesObj = r.optJSONObject("tiles") ?: continue
            val tiles = parseTiles(tilesObj.optJSONArray("items"))
            if (tiles.isEmpty()) continue
            var title = r.opt("name").localized().orEmpty()
            if (title.isBlank() || title.equals("Banner", ignoreCase = true)) title = "Doporučujeme"
            val kind = when {
                r.optString("rowComponent") == "BANNER" -> RowKind.HERO
                r.optString("itemComponent") == "HERO_BANNER" -> RowKind.BANNERS
                else -> RowKind.ROW
            }
            rows += Row(
                id = r.optString("rowId").ifBlank { r.optString("path") },
                title = title,
                tiles = tiles.toMutableList(),
                next = tilesObj.optJSONObject("nextPageParams"),
                kind = kind,
            )
        }
        return rows
    }

    suspend fun moreTiles(next: JSONObject): Page<Tile> {
        val res = call("getTilesInRow", next) as? JSONObject ?: return Page(emptyList(), null)
        return Page(parseTiles(res.optJSONArray("items")), res.optJSONObject("nextPageParams"))
    }

    fun parseTiles(arr: JSONArray?): List<Tile> {
        if (arr == null) return emptyList()
        val out = ArrayList<Tile>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::parseTile)?.let(out::add)
        return out
    }

    private fun parseTile(o: JSONObject): Tile? {
        val type = when (o.optString("itemType")) {
            "VIDEO" -> TileType.VIDEO
            "TAG" -> TileType.TAG
            else -> return null
        }
        val id = o.optString("id").ifBlank { return null }
        val data = o.optJSONObject("itemSpecificData") ?: JSONObject()
        val assets = data.optJSONObject("assets")
        val image = asset(assets, "cover") ?: asset(assets, "tag_landscape_cover")
            ?: asset(assets, "video_detail") ?: data.optString("cover").takeIf { it.startsWith("http") }
        val backdrop = asset(assets, "video_detail") ?: asset(assets, "tag_detail") ?: image
        val payments = with(Firestore) { data.optJSONArray("monetizations").objects() }
        return Tile(
            id = id,
            type = type,
            title = o.opt("name").localized() ?: "Bez názvu",
            subtitle = o.opt("sublabel").localized(),
            description = data.opt("description").localized()?.let(::stripHtml),
            image = image,
            backdrop = backdrop,
            durationMs = data.optLong("duration"),
            rentable = payments.any { it.optString("type") == "transaction" },
            subscriptionIds = payments.filter { it.optString("type") == "subscription" }
                .map { it.optString("id") }.filter { it.isNotBlank() },
            tagPath = if (type == TileType.TAG) {
                o.optString("path").trim('/').ifBlank { "$ORG_PATH/tags/$id" }
            } else null,
        )
    }

    private fun asset(assets: JSONObject?, name: String): String? {
        val a = assets?.optJSONObject(name) ?: return null
        val scale = a.optJSONObject("@1") ?: a.optJSONObject("@2") ?: return null
        return scale.optString("background").takeIf { it.startsWith("http") }
    }

    private fun stripHtml(s: String): String =
        if ('<' !in s) s else s.replace(Regex("<br\\s*/?>|</p>"), "\n").replace(Regex("<[^>]+>"), "").trim()

    /** If a hardcoded screen id stops working, read the current one from the website. */
    suspend fun screenIdFromWebsite(route: String): String? {
        val url = if (route.isEmpty()) "https://kviff.tv/" else "https://kviff.tv/screens/$route"
        val html = Http.request(url).takeIf { it.ok }?.body ?: return null
        return Regex("\"screenId\":\"(screen-[A-Za-z0-9_-]+)\"").find(html)?.groupValues?.get(1)
    }

    // ---- Search and collections (Algolia) --------------------------------------------------

    private suspend fun algolia(index: String, body: JSONObject): JSONObject {
        val resp = Http.request(
            "$ALGOLIA_HOST/$index/query", "POST", body,
            headers = mapOf("x-algolia-application-id" to ALGOLIA_APP, "x-algolia-api-key" to ALGOLIA_KEY),
        )
        if (!resp.ok) throw ApiException("SEARCH", "Vyhledávání teď nefunguje (${resp.code}).", resp.code)
        return resp.json()
    }

    suspend fun search(query: String, page: Int = 0): Page<Tile> {
        val body = JSONObject()
            .put("query", query)
            .put("filters", "organizationPath:$ORG_PATH AND $VISIBLE")
            .put("page", page)
            .put("hitsPerPage", 40)
        return hitsPage(algolia("videos", body), page)
    }

    suspend fun tagVideos(tagPath: String, page: Int = 0): Page<Tile> {
        val body = JSONObject()
            .put("query", "")
            .put("filters", "tagPaths:\"$tagPath\" AND $VISIBLE")
            .put("page", page)
            .put("hitsPerPage", 40)
        return hitsPage(algolia("videos_created_desc", body), page)
    }

    /**
     * Films come first, as on kviff.tv. A film and its festival clip or trailer often share a title,
     * so without this the short clip can be the first result.
     */
    private fun hitsPage(res: JSONObject, page: Int): Page<Tile> {
        val hits = res.optJSONArray("hits") ?: JSONArray()
        val tiles = (0 until hits.length()).mapNotNull { hits.optJSONObject(it) }
            .sortedBy { !isFilm(it) }
            .mapNotNull(::hitToTile)
        val more = page + 1 < res.optInt("nbPages", 1)
        return Page(tiles, if (more) JSONObject().put("page", page + 1) else null)
    }

    private fun hitToTile(h: JSONObject): Tile? {
        val id = h.optString("objectID").ifBlank { return null }
        val assets = h.optJSONObject("assets")
        val ext = h.optJSONObject("externals")
        val durationMs = ext?.optDouble("durationSeconds", 0.0)?.takeIf { !it.isNaN() }?.times(1000)?.toLong() ?: 0L
        val image = asset(assets, "cover") ?: asset(assets, "video_detail")
        return Tile(
            id = id,
            type = TileType.VIDEO,
            title = h.opt("name").localized() ?: h.optString("defaultName").ifBlank { "Bez názvu" },
            description = h.opt("description").localized()?.let(::stripHtml),
            image = image,
            backdrop = asset(assets, "video_detail") ?: image,
            durationMs = durationMs,
            subtitle = if (isFilm(h)) null else "Video",
            clip = !isFilm(h),
        )
    }

    /** Films carry a ČSFD id; festival clips, trailers, talks and ceremonies don't. */
    private fun isFilm(h: JSONObject): Boolean =
        h.optJSONObject("externals")?.let { !it.isNull("csfdId") && it.optString("csfdId").isNotBlank() } == true

    /** Cards for the given video ids, in the same order; ids no longer in the catalog are left out. */
    suspend fun videos(ids: List<String>): List<Tile> {
        if (ids.isEmpty()) return emptyList()
        val requests = JSONArray()
        ids.forEach { requests.put(JSONObject().put("indexName", "videos").put("objectID", it)) }
        val resp = Http.request(
            "$ALGOLIA_HOST/*/objects", "POST", JSONObject().put("requests", requests),
            headers = mapOf("x-algolia-application-id" to ALGOLIA_APP, "x-algolia-api-key" to ALGOLIA_KEY),
        )
        if (!resp.ok) throw ApiException("SEARCH", "Seznam se nepodařilo načíst (${resp.code}).", resp.code)
        val results = resp.json().optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .filter { !it.optBoolean("isDraft") && !it.optBoolean("hide") }
            .mapNotNull(::hitToTile)
    }

    /**
     * The actors among a film's tags, in the catalog's order, as collections of their films.
     * Tags are only references, so this is one batch lookup, made when the "Herci" tab opens.
     */
    suspend fun actors(tagPaths: List<String>): List<Tile> {
        val ids = tagPaths.filter { it.startsWith("$ORG_PATH/tags/") }.map { it.substringAfterLast('/') }.take(40)
        if (ids.isEmpty()) return emptyList()
        val requests = JSONArray()
        ids.forEach {
            requests.put(JSONObject().put("indexName", "tags").put("objectID", it)
                .put("attributesToRetrieve", JSONArray(listOf("name", "path", "tagTypePath"))))
        }
        val resp = Http.request(
            "$ALGOLIA_HOST/*/objects", "POST", JSONObject().put("requests", requests),
            headers = mapOf("x-algolia-application-id" to ALGOLIA_APP, "x-algolia-api-key" to ALGOLIA_KEY),
        )
        if (!resp.ok) throw ApiException("SEARCH", "Herce se nepodařilo načíst (${resp.code}).", resp.code)
        val results = resp.json().optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .filter { it.optString("tagTypePath") == ACTOR_TAG_TYPE }
            .mapNotNull { t ->
                val name = t.opt("name").localized() ?: return@mapNotNull null
                val path = t.optString("path").ifBlank { return@mapNotNull null }
                Tile(id = path, type = TileType.TAG, title = name, tagPath = path)
            }
    }

    /** What the catalog record adds to the detail screen; read the way kviff.tv reads it. */
    class Detail(
        val year: Int?,
        val genre: String?,
        val durationMs: Long,
        val ageRating: String?,
        /** Films the catalog team picked as similar, in their order. */
        val recommended: List<String>,
        /** Trailer and bonus videos. */
        val bonus: List<String>,
        /** Films carry a ČSFD id; clips and talks don't, and have no cast. */
        val isFilm: Boolean,
        val access: Access,
    )

    /** One way to rent or buy a film on kviff.tv; [days] is null for "keep it". */
    class Rental(val priceCzk: Long, val days: Int?)

    /**
     * How a film can be watched. Some films are only for rent: besides the rental prices they
     * carry just a hidden partner subscription, not the monthly or yearly one viewers buy.
     */
    class Access(val inSubscription: Boolean, val rentals: List<Rental>) {
        val rentalOnly get() = !inSubscription && rentals.isNotEmpty()
    }

    private class Monetization(val type: String, val hidden: Boolean, val days: Int?)
    private val monetizations = ConcurrentHashMap<String, Monetization>()
    private val monetizationsLoading = ConcurrentHashMap<String, CompletableDeferred<Monetization?>>()

    /** A payment record, read once per session; cards asking for the same one share a request. */
    private suspend fun monetization(id: String): Monetization? {
        monetizations[id]?.let { return it }
        val mine = CompletableDeferred<Monetization?>()
        val other = monetizationsLoading.putIfAbsent(id, mine)
        if (other != null) return other.await()
        try {
            return readMonetization(id).also { mine.complete(it) }
        } catch (e: Throwable) {
            mine.complete(null)
            throw e
        } finally {
            monetizationsLoading.remove(id)
        }
    }

    private suspend fun readMonetization(id: String): Monetization? {
        val resp = Http.request(
            "https://firestore.googleapis.com/v1/projects/tivio-production/databases/(default)/documents/monetizations/" +
                URLEncoder.encode(id, "UTF-8") + "?key=$API_KEY"
        )
        // A record that doesn't exist won't appear later: remember it as an ordinary subscription,
        // like any record that can't be read.
        if (resp.code == 404) return Monetization("subscription", hidden = false, days = null).also { monetizations[id] = it }
        if (!resp.ok) return null
        val f = Firestore.decodeFields(resp.json().optJSONObject("fields"))
        return Monetization(
            type = f.optString("type"),
            hidden = f.optBoolean("subscriptionIsHidden"),
            days = f.optLong("durationDays").toInt().takeIf { it > 0 },
        ).also { monetizations[id] = it }
    }

    private suspend fun access(video: JSONObject): Access = coroutineScope {
        val entries = with(Firestore) { video.optJSONArray("monetizations").objects() }
        val loaded = entries.map { e ->
            async { e to runCatching { monetization(e.optString("monetizationRef").substringAfterLast('/')) }.getOrNull() }
        }.awaitAll()
        val subscriptions = loaded.filter { it.first.optString("type") == "subscription" }
        // A record that could not be read counts as a subscription viewers can buy, so a film is
        // never called rental-only by mistake.
        val inSubscription = subscriptions.any { (_, m) -> m == null || !m.hidden }
        val rentals = loaded.filter { it.first.optString("type") == "transaction" }.mapNotNull { (e, m) ->
            val price = e.optJSONObject("prices")?.optLong("CZK") ?: 0L
            if (price > 0) Rental(price, m?.days) else null
        }.sortedBy { it.priceCzk }
        Access(inSubscription, rentals)
    }

    /**
     * Whether a film from the screen rows is only for rent, judged from the payments its tile
     * lists: it can be rented and is in no subscription viewers can buy. Null until the
     * subscription records it needs have been read, see [loadRentalOnly].
     */
    fun rentalOnlyNow(t: Tile): Boolean? {
        if (!t.rentable) return false
        var unknown = false
        for (id in t.subscriptionIds) {
            val m = monetizations[id]
            if (m == null) unknown = true else if (!m.hidden) return false
        }
        return if (unknown) null else true
    }

    /** Reads what [rentalOnlyNow] needs, then answers; false when a record can't be read. */
    suspend fun loadRentalOnly(t: Tile): Boolean {
        rentalOnlyNow(t)?.let { return it }
        coroutineScope { t.subscriptionIds.map { async { runCatching { monetization(it) } } }.awaitAll() }
        return rentalOnlyNow(t) ?: false
    }

    private val accessById = ConcurrentHashMap<String, Access>()

    /** How this film can be watched, remembered for the session; null when its record can't be read. */
    suspend fun access(id: String): Access? {
        accessById[id]?.let { return it }
        val resp = Http.request(
            "https://firestore.googleapis.com/v1/projects/tivio-production/databases/(default)/documents/videos/" +
                URLEncoder.encode(id, "UTF-8") + "?key=$API_KEY"
        )
        if (!resp.ok) return null
        return access(Firestore.decodeFields(resp.json().optJSONObject("fields"))).also { accessById[id] = it }
    }

    suspend fun videoDetail(id: String): Detail? {
        val resp = Http.request(
            "https://firestore.googleapis.com/v1/projects/tivio-production/databases/(default)/documents/videos/" +
                URLEncoder.encode(id, "UTF-8") + "?key=$API_KEY"
        )
        if (!resp.ok) return null
        val f = Firestore.decodeFields(resp.json().optJSONObject("fields"))
        val linked = with(Firestore) { f.optJSONArray("linkedVideos").objects() }.mapNotNull { l ->
            val ref = l.optString("videoRef").substringAfter("/documents/videos/", "")
            if (ref.isBlank() || ref.contains('/')) null else l.optString("type") to ref
        }
        val profiles = f.optJSONObject("profiles")
        val duration = profiles?.keys()?.asSequence()
            ?.maxOfOrNull { profiles.optJSONObject(it)?.optLong("duration") ?: 0L } ?: 0L
        return Detail(
            year = f.optLong("year").toInt().takeIf { it > 1800 },
            genre = f.opt("sublabel").localized(),
            durationMs = duration,
            ageRating = f.optString("pgRating").takeIf { it.isNotBlank() && it != "null" },
            recommended = linked.filter { it.first == "RECOMMENDED" }.map { it.second },
            bonus = linked.filter { it.first == "TRAILER" }.map { it.second } +
                linked.filter { it.first == "BONUS" }.map { it.second },
            isFilm = f.optJSONObject("externals")?.opt("csfdId")?.toString().orEmpty().let { it.isNotBlank() && it != "null" },
            access = access(f),
        )
    }

    class Extra(val description: String?, val ageRating: String?, val backdrop: String?, val tagPaths: List<String>)

    /** Extra details for the detail screen. */
    suspend fun videoExtra(id: String): Extra? {
        val resp = Http.request(
            "$ALGOLIA_HOST/videos/${URLEncoder.encode(id, "UTF-8")}",
            headers = mapOf("x-algolia-application-id" to ALGOLIA_APP, "x-algolia-api-key" to ALGOLIA_KEY),
        )
        if (!resp.ok) return null
        val h = resp.json()
        return Extra(
            description = h.opt("description").localized()?.let(::stripHtml),
            ageRating = h.optString("pgRating").takeIf { it.isNotBlank() && it != "null" },
            backdrop = asset(h.optJSONObject("assets"), "video_detail"),
            tagPaths = h.optJSONArray("tagPaths")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),
        )
    }

    /** Films that share the most tags (genre, country, director, collections) with this one. */
    suspend fun similar(id: String, tagPaths: List<String>, count: Int = 8): List<Tile> {
        val tags = tagPaths.filter { it.startsWith(ORG_PATH) }.take(25)
        if (tags.isEmpty()) return emptyList()
        val anyTag = tags.joinToString(" OR ") { "tagPaths:\"$it\"<score=1>" }
        val body = JSONObject()
            .put("query", "")
            .put("filters", "($anyTag) AND $VISIBLE")
            .put("sumOrFiltersScores", true)
            .put("hitsPerPage", count + 1)
        return hitsPage(algolia("videos", body), 0).items.filter { it.id != id }.take(count)
    }

    // ---- Playback --------------------------------------------------------------------------

    suspend fun source(videoId: String, deviceId: String, idToken: String?): Source {
        fun cap(enc: String) = JSONObject().put("codec", "h264").put("protocol", "dash").put("encryption", enc)
        val data = JSONObject()
            .put("id", videoId)
            .put("documentType", "video")
            .put("capabilities", JSONArray().put(cap("widevine")).put(cap("none")))
            .put("platform", "TV")
            .put("deviceId", deviceId)
        val res = call("getSourceUrl", data, idToken) as? JSONObject
            ?: throw ApiException("EMPTY", "Služba nevrátila adresu videa.")
        val url = res.optString("url").ifBlank { throw ApiException("EMPTY", "Služba nevrátila adresu videa.") }
        val drm = findDrm(res)
        if (drm != null) Log.i(TAG, "Stream uses DRM: ${drm.optString("encryption")} keys=${drm.keys().asSequence().toList()}")
        val headers = HashMap<String, String>()
        drm?.optJSONObject("licenseRequestHeaders")?.let { h -> h.keys().forEach { headers[it] = h.optString(it) } }
        return Source(
            url = url,
            drmScheme = drm?.optString("encryption")?.ifBlank { "widevine" },
            licenseUrl = drm?.optString("licenseUrl")?.takeIf { it.startsWith("http") },
            licenseHeaders = headers,
        )
    }

    /** The DRM block's exact location isn't documented, so look for any object with a licence URL. */
    private fun findDrm(o: JSONObject, depth: Int = 0): JSONObject? {
        if (o.has("licenseUrl")) return o
        if (depth > 3) return null
        for (k in o.keys()) {
            val v = o.opt(k)
            if (v is JSONObject) findDrm(v, depth + 1)?.let { return it }
        }
        return null
    }
}
