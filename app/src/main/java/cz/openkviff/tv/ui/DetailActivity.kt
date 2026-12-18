package cz.openkviff.tv.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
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
import cz.openkviff.tv.api.formatRentals
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class DetailActivity : ComponentActivity() {
    private lateinit var tile: Tile
    private var ageRating: String? = null
    private var detail: Tivio.Detail? = null
    private var similar: List<Tile> = emptyList()
    private var bonus: List<Tile> = emptyList()
    private var tagPaths: List<String> = emptyList()
    /** Loaded when the "Herci" tab is first opened. */
    private var actors: List<Tile>? = null
    private var actorsJob: Job? = null
    /** After a film plays to the end, the tabs below get focus, so the next film is one step away. */
    private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.data?.getBooleanExtra("ended", false) != true) return@registerForActivityResult
        // After the window takes focus back, which would otherwise return it to the play button.
        window.decorView.postDelayed({
            listOf(R.id.tabSimilar, R.id.tabActors, R.id.tabBonus).map { findViewById<View>(it) }
                .firstOrNull { it.isShown }?.requestFocus()
        }, 150)
    }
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
            tagPaths = extra?.tagPaths.orEmpty()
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
        val access = d?.access
        findViewById<TextView>(R.id.rental).apply {
            visibility = if (access?.rentalOnly == true) View.VISIBLE else View.GONE
            if (access?.rentalOnly == true) text = "Není v předplatném, jen k půjčení na kviff.tv: ${formatRentals(access.rentals)}"
        }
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

    /** "Podobné", "Herci" and "Bonusy" (trailer and extras); moving onto a tab shows what it holds. */
    private fun showTabs() {
        val tabSimilar = findViewById<TextView>(R.id.tabSimilar)
        val tabActors = findViewById<TextView>(R.id.tabActors)
        val tabBonus = findViewById<TextView>(R.id.tabBonus)
        fun vis(on: Boolean) = if (on) View.VISIBLE else View.GONE
        tabSimilar.visibility = vis(similar.isNotEmpty())
        tabActors.visibility = vis(detail?.isFilm == true && tagPaths.isNotEmpty())
        tabBonus.visibility = vis(bonus.isNotEmpty())
        val tabs = listOf(tabSimilar, tabActors, tabBonus)
        val shown = tabs.filter { it.visibility == View.VISIBLE }
        if (shown.isEmpty()) return
        // Sideways moves stay on the tabs instead of dropping into the cards below.
        shown.first().nextFocusLeftId = shown.first().id
        shown.last().nextFocusRightId = shown.last().id
        // Down from the buttons lands on the first tab, not whichever tab is nearest.
        listOf(play, restart, want).forEach { it.nextFocusDownId = shown.first().id }
        fun choose(tab: TextView) {
            if (tab.isSelected) return
            tabs.forEach { it.isSelected = it === tab }
            when (tab) {
                tabSimilar -> showCards(similar)
                tabBonus -> showCards(bonus)
                else -> showActors()
            }
        }
        tabs.forEach { t ->
            t.setOnFocusChangeListener { _, has -> if (has) choose(t) }
            t.setOnClickListener { choose(t) }
        }
        choose(shown.first())
        findViewById<View>(R.id.tabs).visibility = View.VISIBLE
    }

    private fun showActors() {
        actors?.let { return showPeople(it) }
        findViewById<LinearLayout>(R.id.similar).removeAllViews()
        if (actorsJob?.isActive == true) return
        actorsJob = lifecycleScope.launch {
            val list = runCatching { Tivio.actors(tagPaths) }.getOrNull()
            if (list != null) actors = list
            if (findViewById<View>(R.id.tabActors).isSelected) showPeople(list.orEmpty(), failed = list == null)
        }
    }

    /** Actors as buttons, wrapped into lines that fit the panel; each opens the actor's films. */
    private fun showPeople(list: List<Tile>, failed: Boolean = false) {
        val box = findViewById<LinearLayout>(R.id.similar)
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(TextView(this).apply {
                setTextColor(ContextCompat.getColor(this@DetailActivity, R.color.text_dim))
                textSize = 10f
                text = if (failed) "Herce se teď nepodařilo načíst." else "U tohoto filmu nejsou herci uvedení."
                setPadding(dp(6), 0, 0, 0)
            })
            return
        }
        val maxW = (box.width - box.paddingStart - box.paddingEnd).takeIf { it > 0 } ?: dp(600)
        var line: LinearLayout? = null
        var used = 0
        for (t in list.take(16)) {
            val b = TextView(this, null, 0, R.style.TvButton).apply {
                text = t.title
                setOnClickListener { openTile(this@DetailActivity, t) }
            }
            if (line == null) firstBelow(b)
            b.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = b.measuredWidth + dp(8)
            if (line == null || used + w > maxW) {
                line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(8) })
                used = 0
            }
            if (box.childCount == 1) b.nextFocusUpId = selectedTabId()
            line.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
            used += w
        }
    }

    /** Down from any tab goes to the first item below, not the one nearest to that tab. */
    private fun firstBelow(v: View) {
        if (v.id == View.NO_ID) v.id = View.generateViewId()
        listOf(R.id.tabSimilar, R.id.tabActors, R.id.tabBonus).forEach { findViewById<View>(it).nextFocusDownId = v.id }
    }

    /** Up from the first line returns to the open tab rather than the nearest one. */
    private fun selectedTabId() =
        listOf(R.id.tabSimilar, R.id.tabActors, R.id.tabBonus).firstOrNull { findViewById<View>(it).isSelected } ?: View.NO_ID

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
                if (box.childCount == 0 && row.childCount == 0) firstBelow(h.root)
                if (box.childCount == 0) h.root.nextFocusUpId = selectedTabId()
                row.addView(h.root, LinearLayout.LayoutParams(h.root.layoutParams as ViewGroup.MarginLayoutParams))
            }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(16) })
        }
    }

    private fun play(resume: Boolean) {
        val i = tile.putInto(android.content.Intent(this, PlayerActivity::class.java)).putExtra("resume", resume)
        player.launch(i)
    }
}
