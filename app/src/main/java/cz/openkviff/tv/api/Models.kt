package cz.openkviff.tv.api

import android.content.Intent
import org.json.JSONObject

enum class TileType { VIDEO, TAG }

/** One card in a row or grid: a film/video, or a collection (a Tivio "tag"). */
data class Tile(
    val id: String,
    val type: TileType,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    val image: String? = null,
    val backdrop: String? = null,
    val durationMs: Long = 0,
    /** For collections: "organizations/<org>/tags/<id>", used to list its videos. */
    val tagPath: String? = null,
    /** Set on the "continue watching" row. */
    val progress: Float = 0f,
    /**
     * The film can be rented (it lists a one-off payment). Known only for tiles from the
     * screen rows; it may still be in the subscription, see [Tivio.access].
     */
    val rentable: Boolean = false,
    /** The subscriptions the film is in, from the same list; see [Tivio.rentalOnlyNow]. */
    val subscriptionIds: List<String> = emptyList(),
    /**
     * A festival clip, trailer, talk or ceremony rather than a film. Known only for tiles from
     * the search index, which marks films with a ČSFD id; screen-row tiles stay false.
     */
    val clip: Boolean = false,
) {
    fun putInto(i: Intent): Intent = i
        .putExtra("id", id).putExtra("type", type.name).putExtra("title", title)
        .putExtra("subtitle", subtitle).putExtra("description", description)
        .putExtra("image", image).putExtra("backdrop", backdrop)
        .putExtra("durationMs", durationMs).putExtra("tagPath", tagPath).putExtra("clip", clip)

    companion object {
        fun from(i: Intent): Tile = Tile(
            id = i.getStringExtra("id").orEmpty(),
            type = runCatching { TileType.valueOf(i.getStringExtra("type").orEmpty()) }.getOrDefault(TileType.VIDEO),
            title = i.getStringExtra("title").orEmpty(),
            subtitle = i.getStringExtra("subtitle"),
            description = i.getStringExtra("description"),
            image = i.getStringExtra("image"),
            backdrop = i.getStringExtra("backdrop"),
            durationMs = i.getLongExtra("durationMs", 0),
            tagPath = i.getStringExtra("tagPath"),
            clip = i.getBooleanExtra("clip", false),
        )
    }
}

/** How a catalog row is drawn: a row of cards, the large picture at the top, or wide banners. */
enum class RowKind { ROW, HERO, BANNERS }

class Row(
    val id: String,
    val title: String,
    val tiles: MutableList<Tile>,
    /** Parameters for the next page of tiles, or null when the row is complete. */
    var next: JSONObject?,
    val kind: RowKind = RowKind.ROW,
) {
    @Volatile var loading = false
}

class Page<T>(val items: List<T>, val next: JSONObject?)

class Source(
    val url: String,
    val drmScheme: String?,
    val licenseUrl: String?,
    val licenseHeaders: Map<String, String>,
)

/** Picks the Czech text from a Tivio translation map, falling back to English or any value. */
fun Any?.localized(): String? = when (this) {
    is String -> this.takeIf { it.isNotBlank() }
    is JSONObject -> optString("cs").ifBlank { optString("en") }.ifBlank {
        keys().asSequence().map { optString(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
    }.takeIf { it.isNotBlank() }
    else -> null
}

fun formatDuration(ms: Long): String? {
    if (ms <= 0) return null
    val totalMin = (ms / 60_000).toInt()
    if (totalMin < 1) return "${ms / 1000} s"
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}min" else "${m}min"
}

/** "129 Kč na 3 dny nebo 229 Kč natrvalo" */
fun formatRentals(rentals: List<Tivio.Rental>): String = rentals.joinToString(" nebo ") { r ->
    val d = r.days
    val term = when {
        d == null -> "natrvalo"
        d == 1 -> "na 1 den"
        d in 2..4 -> "na $d dny"
        else -> "na $d dní"
    }
    "${r.priceCzk} Kč $term"
}

fun formatClock(ms: Long): String {
    val s = (ms / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
