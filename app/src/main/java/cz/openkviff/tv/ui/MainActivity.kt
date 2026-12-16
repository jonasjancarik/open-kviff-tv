package cz.openkviff.tv.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import coil3.load
import coil3.request.crossfade
import coil3.request.transformations
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.ApiException
import cz.openkviff.tv.api.Row
import cz.openkviff.tv.api.RowKind
import cz.openkviff.tv.api.TAG
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Keeps a focused grid line at a fixed height, like the rows list. */
class AlignedGridLayoutManager(ctx: Context, span: Int, private val offsetPx: Int) : GridLayoutManager(ctx, span) {
    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: android.graphics.Rect, immediate: Boolean, focusedChildVisible: Boolean,
    ): Boolean {
        val dy = getDecoratedTop(child) - parent.paddingTop - offsetPx
        if (dy == 0) return false
        if (immediate || parent.scrollState != RecyclerView.SCROLL_STATE_IDLE) parent.scrollBy(0, dy)
        else parent.smoothScrollBy(0, dy)
        return true
    }
}

/** Shared paging for a row of tiles (horizontal rows and grids). */
fun ComponentActivity.loadMoreTiles(row: Row, done: (oldSize: Int, added: List<Tile>) -> Unit) {
    val next = row.next ?: return
    if (row.loading) return
    row.loading = true
    lifecycleScope.launch {
        try {
            val page = Tivio.moreTiles(next)
            val old = row.tiles.size
            row.tiles.addAll(page.items)
            row.next = page.next
            if (page.items.isNotEmpty()) done(old, page.items)
        } catch (e: Exception) {
            Log.w(TAG, "More tiles failed: $e")
        } finally {
            row.loading = false
        }
    }
}

class MainActivity : ComponentActivity() {
    private class Section(val label: String, val icon: Int, val screenId: String? = null, val route: String = "",
                          val grid: Boolean = false, val action: Class<*>? = null, val atBottom: Boolean = false)

    private val home = Section("Domů", R.drawable.ic_home, "screen-Zjt9N7yR66e7E5cqrIHY5", "")
    private val sections = listOf(
        Section("Hledat", R.drawable.ic_search, action = SearchActivity::class.java),
        home,
        Section("Filmy", R.drawable.ic_film, "screen-FKxwnPKaqYPa8Yj8jK5vY", "filmy", grid = true),
        Section("Kolekce", R.drawable.ic_collection, "screen-EjNvDsplHUQua-U2oceQ4", "kolekce"),
        Section("Děti", R.drawable.ic_users, "screen-L7LHeUZdJFm2hLV08AwSA", "deti"),
        Section("Videa", R.drawable.ic_play_circle, "screen-lIOmTCNdPn2hhmbfrNaHR", "videa"),
        Section("Účet", R.drawable.ic_user, action = AccountActivity::class.java, atBottom = true),
    )

    private val app get() = application as App
    private lateinit var rowsView: RecyclerView
    private lateinit var gridView: RecyclerView
    private lateinit var loading: ProgressBar
    private lateinit var status: TextView
    private lateinit var backdrop: ImageView
    private lateinit var sidebar: Sidebar
    private lateinit var rowsAdapter: RowsAdapter
    private lateinit var gridAdapter: CardAdapter
    private val loaded = HashMap<String, List<Row>>()
    private var current: Section? = null
    private var gridRow: Row? = null
    private var loadJob: Job? = null
    private var heroUrl: String? = null
    private var heroReady = false
    private val page = PageBackground()
    /** The backdrop covers this share of the screen; below it the fade has reached the page colour. */
    private val heroShare = 0.74f
    /** The last focused view in the catalog, so Right from the menu returns to it. */
    private var lastContent: View? = null
    /** Until the first catalog is shown, focus goes to it rather than staying in the menu. */
    private var firstShow = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        rowsView = findViewById(R.id.rows)
        gridView = findViewById(R.id.grid)
        loading = findViewById(R.id.loading)
        status = findViewById(R.id.status)
        backdrop = findViewById(R.id.heroBackdrop)
        sidebar = findViewById(R.id.sidebar)
        // The page colour is painted by the root view, and only where the backdrop isn't.
        page.color = ContextCompat.getColor(this, R.color.bg)
        findViewById<View>(R.id.root).background = page
        window.setBackgroundDrawable(null)
        backdrop.layoutParams.height = (resources.displayMetrics.heightPixels * heroShare).toInt()

        val pool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 40) }
        rowsAdapter = RowsAdapter(pool, { row, done -> loadMoreTiles(row, done) },
            onClick = { openTile(this, it) }, onPlay = { playTile(this, it) }, onHero = ::showHero,
            onLongClick = { showCardMenu(this, it) { refreshLocalRows() } })
        rowsView.layoutManager = AlignedLayoutManager(this, dp(63), dp(40)).apply { initialPrefetchItemCount = 2 }
        rowsView.adapter = rowsAdapter
        rowsView.setHasFixedSize(true)
        rowsView.itemAnimator = null
        rowsView.setItemViewCacheSize(4)
        rowsView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { syncBackdrop() }
        })

        gridAdapter = CardAdapter(onNearEnd = {
            gridRow?.let { r -> loadMoreTiles(r) { old, added -> if (gridRow === r) gridAdapter.appended(old, added) } }
        }, bottomDp = GRID_ROW_GAP, onLongClick = { showCardMenu(this, it) { refreshLocalRows() } }) { openTile(this, it) }
        gridView.layoutManager = AlignedGridLayoutManager(this, 4, 0)
        gridView.adapter = gridAdapter
        gridView.setHasFixedSize(true)
        gridView.itemAnimator = null
        gridView.setRecycledViewPool(pool)

        buildMenu()
        select(home)
        offerUpdateLater()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!sidebar.hasFocus() && currentFocus != null) {
                    // From the catalog, Back opens the menu first, then leaves.
                    sidebar.focusSelected()
                } else {
                    finish()
                }
            }
        })
    }

    /**
     * Looks for a new version well after the catalog is up (at most once a day, one small
     * request), and offers it only while the home screen is in front.
     */
    private fun offerUpdateLater() = lifecycleScope.launch {
        delay(10_000)
        val r = app.updates.check() ?: return@launch
        if (app.updates.shouldOffer(r) && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            UpdateFlow.offer(this@MainActivity, r, fromHome = true)
        }
    }

    private val keyLimiter = KeyRepeatLimiter()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyLimiter.drop(event) || super.dispatchKeyEvent(event)

    private fun buildMenu() {
        val scrim = findViewById<View>(R.id.menuScrim)
        for (s in sections) {
            sidebar.add(s.icon, s.label, s.atBottom) {
                if (s.action != null) startActivity(Intent(this, s.action))
                else {
                    val same = current === s
                    select(s)
                    if (same) { rowsView.scrollToPosition(0); gridView.scrollToPosition(0) }
                    focusContent()
                }
            }
        }
        sidebar.onExpand = { open -> scrim.visibility = if (open) View.VISIBLE else View.GONE }
        sidebar.exitRight = {
            lastContent?.takeIf { it.isAttachedToWindow && it.isShown }
                ?: (if (gridView.isShown) gridView else rowsView).let { v -> v.focusedChild ?: v.getChildAt(0) }
        }
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now != null && !sidebar.hasFocus()) lastContent = now
        }
    }

    private fun focusContent() {
        val v = if (current?.grid == true) gridView else rowsView
        v.post { if (v.isShown) v.requestFocus() }
    }

    override fun onResume() {
        super.onResume()
        UpdateFlow.resume(this)
        refreshLocalRows()
        if (app.auth.signedIn) lifecycleScope.launch {
            if (app.accountLists.pull()) refreshLocalRows()
        }
    }

    private fun select(s: Section) {
        if (current === s) return
        current = s
        sidebar.select(sections.indexOf(s))
        loadJob?.cancel()
        val id = s.screenId ?: return
        loaded[id]?.let { showRows(s, it); return }
        rowsView.visibility = View.INVISIBLE
        gridView.visibility = View.GONE
        status.visibility = View.GONE
        loading.visibility = View.VISIBLE
        syncBackdrop()
        loadJob = lifecycleScope.launch {
            try {
                val rows = loadScreen(s)
                loaded[id] = rows
                if (current === s) showRows(s, rows)
            } catch (e: ApiException) {
                if (current === s) showError(e.message ?: "Chyba")
            }
        }
    }

    private suspend fun loadScreen(s: Section): List<Row> {
        val cacheKey = s.screenId!!
        val cached = app.screens.read(cacheKey)
        if (cached != null && cached.ageMs < 6 * 3600_000L) {
            // Draw from disk right away; refresh quietly for next time.
            lifecycleScope.launch { runCatching { fetchScreen(s) } }
            return Tivio.parseRows(cached.json)
        }
        return try {
            Tivio.parseRows(fetchScreen(s))
        } catch (e: ApiException) {
            cached?.let { Tivio.parseRows(it.json) } ?: throw e
        }
    }

    private suspend fun fetchScreen(s: Section): JSONObject {
        val prefs = getSharedPreferences("screens", MODE_PRIVATE)
        val id = prefs.getString(s.route, null) ?: s.screenId!!
        val json = try {
            Tivio.rowsRaw(id, if (s.grid) 40 else 12)
        } catch (e: ApiException) {
            if (e.status == "NETWORK") throw e
            // The screen may have been replaced on the website; look up its new id.
            val fresh = Tivio.screenIdFromWebsite(s.route) ?: throw e
            if (fresh == id) throw e
            prefs.edit().putString(s.route, fresh).apply()
            Tivio.rowsRaw(fresh, if (s.grid) 40 else 12)
        }
        app.screens.write(s.screenId!!, json)
        return json
    }

    private fun showRows(s: Section, rows: List<Row>) {
        loading.visibility = View.GONE
        if (rows.isEmpty()) { showError("Tady zatím nic není."); return }
        status.visibility = View.GONE
        val hadFocus = currentFocus != null && !sidebar.hasFocus()
        if (s.grid) {
            rowsView.visibility = View.GONE
            gridView.visibility = View.VISIBLE
            val row = rows.filter { it.kind == RowKind.ROW }.maxByOrNull { it.tiles.size } ?: rows.first()
            gridRow = row
            gridAdapter.submit(row.tiles.toList())
            gridView.scrollToPosition(0)
        } else {
            gridView.visibility = View.GONE
            rowsView.visibility = View.VISIBLE
            rowsAdapter.submit(if (s === home) withLocalRows(rows) else rows)
            rowsView.scrollToPosition(0)
        }
        syncBackdrop()
        if (firstShow || currentFocus == null || hadFocus) focusContent()
        firstShow = false
    }

    /** Adds the on-device rows ("Rozkoukané", "Chci vidět") right below the large picture. */
    private fun withLocalRows(rows: List<Row>): List<Row> {
        val base = rows.filter { it.id != "continue" && it.id != "want" }
        val local = buildList {
            app.watch.tiles().takeIf { it.isNotEmpty() }?.let { add(Row("continue", "Rozkoukané", it.toMutableList(), null)) }
            app.want.tiles().takeIf { it.isNotEmpty() }?.let { add(Row("want", "Chci vidět", it.toMutableList(), null)) }
        }
        val heroCount = base.takeWhile { it.kind == RowKind.HERO }.size
        return base.take(heroCount) + local + base.drop(heroCount)
    }

    /** After returning from a film, updates the local rows without losing the user's place. */
    private fun refreshLocalRows() {
        if (current !== home) return
        val base = loaded[home.screenId] ?: return
        val list = withLocalRows(base)
        fun sig(rs: List<Row>) = rs.filter { it.id == "continue" || it.id == "want" }
            .joinToString("|") { r -> r.id + ":" + r.tiles.joinToString(",") { "${it.id}/${it.progress}" } }
        if (sig(list) == sig(rowsAdapter.rows)) return
        val lm = rowsView.layoutManager as LinearLayoutManager
        val focusedRow = rowsView.focusedChild?.let { rowsView.getChildAdapterPosition(it) }?.takeIf { it >= 0 }
        val rowId = focusedRow?.let { rowsAdapter.rows.getOrNull(it)?.id }
        val inner = (focusedRow?.let { rowsView.findViewHolderForAdapterPosition(it) } as? RowHolder)
            ?.let { h -> h.list.focusedChild?.let { h.list.getChildAdapterPosition(it) } } ?: 0
        rowsAdapter.submit(list)
        syncBackdrop()
        val target = list.indexOfFirst { it.id == rowId }
        if (rowId == null || target < 0) return
        lm.scrollToPositionWithOffset(target, if (target == 0) 0 else dp(63))
        rowsView.post {
            val h = rowsView.findViewHolderForAdapterPosition(target)
            if (h is RowHolder) {
                val n = h.adapter.itemCount
                if (n == 0) return@post
                val pos = inner.coerceIn(0, n - 1)
                h.list.scrollToPosition(pos)
                h.list.post { h.list.layoutManager?.findViewByPosition(pos)?.requestFocus() ?: h.list.requestFocus() }
            } else {
                h?.itemView?.requestFocus()
            }
        }
    }

    private fun showHero(tile: Tile) {
        val url = tile.backdrop ?: tile.image ?: return
        if (url == heroUrl) return
        heroUrl = url
        heroReady = false
        syncBackdrop()
        val dm = resources.displayMetrics
        // Half the panel resolution under heavy fades: nobody sees the difference, and it costs
        // a quarter of the memory and decode time.
        val w = dm.widthPixels / 2
        val h = dm.heightPixels / 2
        backdrop.load(url) {
            size(w, h)
            transformations(Shade(w, h, Shade.Kind.HERO, page.color, outH = (h * heroShare).toInt()))
            crossfade(false)
            listener(onSuccess = { _, _ -> if (heroUrl == url) { heroReady = true; syncBackdrop() } })
        }
    }

    /** The backdrop scrolls away with the large picture and is not drawn at all below it. */
    private fun syncBackdrop() {
        val top = (rowsView.layoutManager as LinearLayoutManager).findViewByPosition(0)
        val show = heroReady && rowsView.visibility == View.VISIBLE && top != null &&
            rowsAdapter.rows.firstOrNull()?.kind == RowKind.HERO && top.top > -dp(HERO_H) / 2
        if (show) {
            backdrop.translationY = top!!.top.toFloat()
            backdrop.visibility = View.VISIBLE
            page.from(top.top + backdrop.layoutParams.height)
        } else {
            if (backdrop.visibility != View.GONE) backdrop.visibility = View.GONE
            page.from(0)
        }
    }

    private fun showError(msg: String) {
        loading.visibility = View.GONE
        rowsView.visibility = View.INVISIBLE
        gridView.visibility = View.GONE
        syncBackdrop()
        status.text = msg
        status.visibility = View.VISIBLE
    }
}

/** The page colour, painted only below [top]; above it the backdrop already covers the screen. */
private class PageBackground : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint()
    var color: Int
        get() = paint.color
        set(v) { paint.color = v }
    private var top = 0

    fun from(y: Int) {
        val v = y.coerceAtLeast(0)
        if (v != top) { top = v; invalidateSelf() }
    }

    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        if (top < b.bottom) c.drawRect(b.left.toFloat(), top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
