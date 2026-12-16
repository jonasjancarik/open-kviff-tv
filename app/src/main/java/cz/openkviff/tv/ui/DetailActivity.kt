package cz.openkviff.tv.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil3.load
import coil3.request.crossfade
import coil3.request.transformations
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import cz.openkviff.tv.api.formatDuration
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class DetailActivity : ComponentActivity() {
    private lateinit var tile: Tile
    private var ageRating: String? = null
    private var detail: Tivio.Detail? = null
    private var similar: List<Tile> = emptyList()
    private var bonus: List<Tile> = emptyList()
    private val app get() = application as App
    private lateinit var play: TextView
    private lateinit var restart: TextView
    private lateinit var want: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        window.setBackgroundDrawable(PanelBackground(
            ContextCompat.getColor(this, R.color.outside), ContextCompat.getColor(this, R.color.bg), dp(640)))
        tile = Tile.from(intent)

        findViewById<TextView>(R.id.title).text = tile.title
        showDescription(tile.description)
        updateMeta()
        loadBackdrop(tile.backdrop ?: tile.image)

        play = findViewById(R.id.play)
        restart = findViewById(R.id.restart)
        want = findViewById(R.id.want)
        findViewById<TextView>(R.id.back).apply {
            startIcon(R.drawable.ic_back, 11f)
            setOnClickListener { finish() }
        }
        play.startIcon(R.drawable.ic_play, 11f)
        restart.startIcon(R.drawable.ic_restart, 11f)
        play.setOnClickListener { play(resume = true) }
        restart.setOnClickListener { play(resume = false) }
        want.setOnClickListener { app.accountLists.setWant(tile, app.want.toggle(tile)); showWant() }
        showWant()

        lifecycleScope.launch {
            val detailJob = async { runCatching { Tivio.videoDetail(tile.id) }.getOrNull() }
            val extra = runCatching { Tivio.videoExtra(tile.id) }.getOrNull()
            detail = detailJob.await()
            ageRating = extra?.ageRating
            updateMeta()
            if (tile.description.isNullOrBlank()) showDescription(extra?.description)
            if (tile.backdrop == null && extra?.backdrop != null) loadBackdrop(extra.backdrop)
            val d = detail
            // The catalog team's own picks first, as in the official app; otherwise films
            // that share the most tags.
            similar = runCatching {
                if (d != null && d.recommended.isNotEmpty()) Tivio.videos(d.recommended.take(8))
                else Tivio.similar(tile.id, extra?.tagPaths.orEmpty())
            }.getOrNull().orEmpty().filter { it.id != tile.id }
            bonus = runCatching { Tivio.videos(d?.bonus.orEmpty().take(8)) }.getOrNull().orEmpty()
            showTabs()
        }
    }

    override fun onResume() {
        super.onResume()
        val pos = app.watch.position(tile.id)
        play.text = if (pos > 0) "Pokračovat ve sledování" else "Přehrát"
        restart.visibility = if (pos > 0) View.VISIBLE else View.GONE
        if (currentFocus == null || currentFocus?.isShown != true) play.requestFocus()
    }

    private fun showWant() {
        val on = app.want.contains(tile.id)
        want.startIcon(if (on) R.drawable.ic_star_filled else R.drawable.ic_star, 11f)
        want.contentDescription = if (on) "Odebrat ze seznamu Chci vidět" else "Přidat do seznamu Chci vidět"
    }

    private fun showDescription(text: String?) {
        findViewById<TextView>(R.id.description).text = text.orEmpty()
    }

    private fun updateMeta() {
        val d = detail
        val parts = listOfNotNull(
            d?.genre ?: tile.subtitle,
            d?.year?.toString(),
            formatDuration(tile.durationMs.takeIf { it > 0 } ?: d?.durationMs ?: 0),
            d?.ageRating ?: ageRating,
        )
        findViewById<TextView>(R.id.meta).text = parts.joinToString("  ·  ")
    }

    private fun loadBackdrop(url: String?) {
        if (url == null) return
        // Three quarters of the panel resolution, with the fade to the page colour painted in
        // while decoding, so the panel draws one plain bitmap.
        val w = dp(640) * 3 / 4
        val h = dp(384) * 3 / 4
        findViewById<ImageView>(R.id.backdrop).load(url) {
            size(w, h)
            transformations(Shade(w, h, Shade.Kind.DETAIL, ContextCompat.getColor(this@DetailActivity, R.color.bg)))
            crossfade(false)
        }
    }

    /** "Podobné" and "Bonusy" (trailer and extras); moving onto a tab shows its films. */
    private fun showTabs() {
        if (similar.isEmpty() && bonus.isEmpty()) return
        val tabSimilar = findViewById<TextView>(R.id.tabSimilar)
        val tabBonus = findViewById<TextView>(R.id.tabBonus)
        tabSimilar.visibility = if (similar.isEmpty()) View.GONE else View.VISIBLE
        tabBonus.visibility = if (bonus.isEmpty()) View.GONE else View.VISIBLE
        // Sideways moves stay on the tabs instead of dropping into the cards below.
        val shown = listOf(tabSimilar, tabBonus).filter { it.visibility == View.VISIBLE }
        shown.first().nextFocusLeftId = shown.first().id
        shown.last().nextFocusRightId = shown.last().id
        // Down from the buttons lands on the first tab, not whichever tab is nearest.
        listOf(play, restart, want).forEach { it.nextFocusDownId = shown.first().id }
        fun choose(tab: TextView, list: List<Tile>) {
            if (tab.isSelected) return
            tabSimilar.isSelected = tab === tabSimilar
            tabBonus.isSelected = tab === tabBonus
            showCards(list)
        }
        tabSimilar.setOnFocusChangeListener { _, has -> if (has) choose(tabSimilar, similar) }
        tabBonus.setOnFocusChangeListener { _, has -> if (has) choose(tabBonus, bonus) }
        tabSimilar.setOnClickListener { choose(tabSimilar, similar) }
        tabBonus.setOnClickListener { choose(tabBonus, bonus) }
        if (similar.isNotEmpty()) choose(tabSimilar, similar) else choose(tabBonus, bonus)
        findViewById<View>(R.id.tabs).visibility = View.VISIBLE
    }

    /** Up to eight cards in two lines of four, built once per tab (no list recycling needed). */
    private fun showCards(list: List<Tile>) {
        val box = findViewById<LinearLayout>(R.id.similar)
        box.removeAllViews()
        list.chunked(4).forEach { line ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { t ->
                val h = CardHolder.create(this, 146, 82, 10)
                h.bind(t)
                h.root.setOnClickListener { openTile(this, t) }
                row.addView(h.root, LinearLayout.LayoutParams(h.root.layoutParams as ViewGroup.MarginLayoutParams))
            }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(16) })
        }
    }

    private fun play(resume: Boolean) {
        val i = tile.putInto(android.content.Intent(this, PlayerActivity::class.java)).putExtra("resume", resume)
        startActivity(i)
    }
}
