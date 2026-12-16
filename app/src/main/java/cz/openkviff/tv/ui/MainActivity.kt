package cz.openkviff.tv.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.ApiException
import cz.openkviff.tv.api.Row
import cz.openkviff.tv.api.TAG
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import kotlinx.coroutines.Job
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
    private class Section(val label: String, val screenId: String? = null, val route: String = "",
                          val grid: Boolean = false, val action: Class<*>? = null)

    private val sections = listOf(
        Section("Domů", "screen-Zjt9N7yR66e7E5cqrIHY5", ""),
        Section("Filmy", "screen-FKxwnPKaqYPa8Yj8jK5vY", "filmy", grid = true),
        Section("Kolekce", "screen-EjNvDsplHUQua-U2oceQ4", "kolekce"),
        Section("Děti", "screen-L7LHeUZdJFm2hLV08AwSA", "deti"),
        Section("Videa zdarma", "screen-lIOmTCNdPn2hhmbfrNaHR", "videa"),
        Section("Hledat", action = SearchActivity::class.java),
        Section("Účet", action = AccountActivity::class.java),
    )

    private val app get() = application as App
    private lateinit var rowsView: RecyclerView
    private lateinit var gridView: RecyclerView
    private lateinit var loading: ProgressBar
    private lateinit var status: TextView
    private lateinit var rowsAdapter: RowsAdapter
    private lateinit var gridAdapter: CardAdapter
    private val tabViews = ArrayList<TextView>()
    private val loaded = HashMap<String, List<Row>>()
    private var current: Section? = null
    private var gridRow: Row? = null
    private var loadJob: Job? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private var pendingSelect: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        rowsView = findViewById(R.id.rows)
        gridView = findViewById(R.id.grid)
        loading = findViewById(R.id.loading)
        status = findViewById(R.id.status)

        val pool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 40) }
        rowsAdapter = RowsAdapter(pool, { row, done -> loadMoreTiles(row, done) }) { openTile(this, it) }
        rowsView.layoutManager = AlignedLayoutManager(this, 0).apply { initialPrefetchItemCount = 2 }
        rowsView.adapter = rowsAdapter
        rowsView.setHasFixedSize(true)
        rowsView.itemAnimator = null
        rowsView.setItemViewCacheSize(4)

        gridAdapter = CardAdapter(onNearEnd = {
            gridRow?.let { r -> loadMoreTiles(r) { old, added -> if (gridRow === r) gridAdapter.appended(old, added) } }
        }) { openTile(this, it) }
        gridView.layoutManager = AlignedGridLayoutManager(this, 4, 0)
        gridView.adapter = gridAdapter
        gridView.setHasFixedSize(true)
        gridView.itemAnimator = null
        gridView.setRecycledViewPool(pool)

        buildTabs()
        select(sections[0])
        tabViews[0].requestFocus()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val focus = currentFocus
                if (focus != null && tabViews.none { it === focus }) {
                    // From the catalog, Back returns to the menu first, then leaves.
                    rowsView.scrollToPosition(0)
                    gridView.scrollToPosition(0)
                    tabViews[sections.indexOf(current).coerceAtLeast(0)].requestFocus()
                } else {
                    finish()
                }
            }
        })
    }

    private val keyLimiter = KeyRepeatLimiter()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyLimiter.drop(event) || super.dispatchKeyEvent(event)

    private fun buildTabs() {
        val bar = findViewById<LinearLayout>(R.id.tabs)
        for (s in sections) {
            val tv = TextView(this).apply {
                text = s.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(ContextCompat.getColorStateList(this@MainActivity, R.drawable.tab_text))
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.tab_bg)
                setPadding(dp(16), dp(7), dp(16), dp(7))
                isFocusable = true
                isClickable = true
                setOnFocusChangeListener { _, has ->
                    if (has && s.action == null) {
                        // Wait until the D-pad settles so passing over a tab doesn't load it.
                        pendingSelect?.let(uiHandler::removeCallbacks)
                        pendingSelect = Runnable { select(s) }.also { uiHandler.postDelayed(it, 250) }
                    }
                }
                setOnClickListener {
                    if (s.action != null) startActivity(Intent(this@MainActivity, s.action))
                    else {
                        select(s)
                        (if (s.grid) gridView else rowsView).let { v -> v.post { v.requestFocus() } }
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(6)
            bar.addView(tv, lp)
            tabViews += tv
        }
        // Keep focus inside the bar at its ends instead of wrapping into the catalog.
        tabViews.first().nextFocusLeftId = View.NO_ID
        tabViews.forEach { it.id = View.generateViewId() }
        tabViews.first().nextFocusLeftId = tabViews.first().id
        tabViews.last().nextFocusRightId = tabViews.last().id
    }

    override fun onResume() {
        super.onResume()
        if (current == sections[0]) loaded[sections[0].screenId]?.let { showRows(sections[0], it, keepFocus = true) }
    }

    private fun select(s: Section) {
        if (current === s) return
        current = s
        tabViews.forEachIndexed { i, tv -> tv.isSelected = sections[i] === s }
        loadJob?.cancel()
        val id = s.screenId ?: return
        loaded[id]?.let { showRows(s, it); return }
        rowsView.visibility = View.INVISIBLE
        gridView.visibility = View.GONE
        status.visibility = View.GONE
        loading.visibility = View.VISIBLE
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

    private fun showRows(s: Section, rows: List<Row>, keepFocus: Boolean = false) {
        loading.visibility = View.GONE
        if (rows.isEmpty()) { showError("Tady zatím nic není."); return }
        status.visibility = View.GONE
        if (s.grid) {
            rowsView.visibility = View.GONE
            gridView.visibility = View.VISIBLE
            val row = rows.maxBy { it.tiles.size }
            gridRow = row
            gridAdapter.submit(row.tiles.toList())
            gridView.scrollToPosition(0)
        } else {
            gridView.visibility = View.GONE
            rowsView.visibility = View.VISIBLE
            val list = if (s === sections[0]) withContinueRow(rows) else rows
            if (keepFocus) {
                if (rowsAdapter.rows.firstOrNull()?.id == "continue" || list.firstOrNull()?.id == "continue") {
                    val hadFocus = rowsView.hasFocus()
                    rowsAdapter.submit(list)
                    if (hadFocus) rowsView.post { rowsView.scrollToPosition(0); rowsView.post { rowsView.requestFocus() } }
                }
                return
            }
            rowsAdapter.submit(list)
            rowsView.scrollToPosition(0)
        }
    }

    private fun withContinueRow(rows: List<Row>): List<Row> {
        val watching = app.watch.tiles()
        val base = rows.filter { it.id != "continue" }
        return if (watching.isEmpty()) base
        else listOf(Row("continue", "Pokračovat ve sledování", watching.toMutableList(), null)) + base
    }

    private fun showError(msg: String) {
        loading.visibility = View.GONE
        rowsView.visibility = View.INVISIBLE
        gridView.visibility = View.GONE
        status.text = msg
        status.visibility = View.VISIBLE
    }
}
