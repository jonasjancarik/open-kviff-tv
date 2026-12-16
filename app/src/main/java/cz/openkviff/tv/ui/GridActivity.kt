package cz.openkviff.tv.ui

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cz.openkviff.tv.R
import cz.openkviff.tv.api.ApiException
import cz.openkviff.tv.api.Page
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A paged grid of videos: a collection's contents, or search results (see SearchActivity). */
open class GridActivity : ComponentActivity() {
    private val keyLimiter = KeyRepeatLimiter()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyLimiter.drop(event) || super.dispatchKeyEvent(event)

    protected lateinit var grid: RecyclerView
    protected lateinit var adapter: CardAdapter
    protected lateinit var loading: ProgressBar
    protected lateinit var status: TextView
    private var nextPage: Int? = null
    private var pagingJob: Job? = null
    private var generation = 0

    /** Loads one page; subclasses decide where from. */
    protected open suspend fun page(page: Int): Page<Tile> =
        Tivio.tagVideos(intent.getStringExtra("tagPath").orEmpty(), page)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_grid)
        grid = findViewById(R.id.grid)
        loading = findViewById(R.id.loading)
        status = findViewById(R.id.status)
        adapter = CardAdapter(onNearEnd = { loadNext() }, bottomDp = GRID_ROW_GAP,
            onLongClick = { showCardMenu(this, it) {} }) { openTile(this, it) }
        grid.layoutManager = AlignedGridLayoutManager(this, 4, 0)
        grid.adapter = adapter
        grid.setHasFixedSize(true)
        grid.itemAnimator = null
        setup()
    }

    protected open fun setup() {
        val tile = Tile.from(intent)
        findViewById<TextView>(R.id.title).text = tile.title
        tile.description?.takeIf { it.isNotBlank() }?.let {
            findViewById<TextView>(R.id.subtitle).apply { text = it; visibility = View.VISIBLE }
        }
        reload()
    }

    protected fun reload(emptyText: String = "V této kolekci teď nic není.") {
        val gen = ++generation
        pagingJob?.cancel()
        nextPage = null
        status.visibility = View.GONE
        loading.visibility = View.VISIBLE
        pagingJob = lifecycleScope.launch {
            try {
                val p = page(0)
                if (gen != generation) return@launch
                adapter.submit(p.items)
                grid.scrollToPosition(0)
                nextPage = p.next?.optInt("page")
                loading.visibility = View.GONE
                if (p.items.isEmpty()) showStatus(emptyText)
                else if (!hasInput()) grid.post { grid.requestFocus() }
            } catch (e: ApiException) {
                if (gen == generation) showStatus(e.message ?: "Chyba")
            }
        }
    }

    protected open fun hasInput() = false

    private fun loadNext() {
        val n = nextPage ?: return
        if (pagingJob?.isActive == true) return
        val gen = generation
        pagingJob = lifecycleScope.launch {
            runCatching { page(n) }.onSuccess { p ->
                if (gen != generation) return@onSuccess
                nextPage = p.next?.optInt("page")
                adapter.appended(adapter.itemCount, p.items)
            }
        }
    }

    protected fun showStatus(text: String) {
        loading.visibility = View.GONE
        status.text = text
        status.visibility = View.VISIBLE
    }
}

class SearchActivity : GridActivity() {
    private lateinit var query: EditText
    private var debounce: Job? = null

    override suspend fun page(page: Int): Page<Tile> = Tivio.search(query.text.toString().trim(), page)

    override fun hasInput() = true

    override fun setup() {
        findViewById<TextView>(R.id.title).text = "Hledat"
        query = findViewById(R.id.query)
        query.visibility = View.VISIBLE
        // While typing, the keyboard covers the lower half: dropping the heading lets the first
        // line of results show whole, titles included.
        val heading = findViewById<TextView>(R.id.title)
        query.setOnFocusChangeListener { _, has -> heading.visibility = if (has) View.GONE else View.VISIBLE }
        // The text field keeps the down arrow to itself, so move to the results by hand.
        query.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && adapter.itemCount > 0) {
                (grid.getChildAt(0) ?: grid).requestFocus()
                true
            } else false
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                debounce?.cancel()
                debounce = lifecycleScope.launch { delay(450); search() }
            }
        })
        query.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                debounce?.cancel(); search(); grid.post { grid.requestFocus() }; true
            } else false
        }
        showStatus("Napište, co hledáte.")
        query.requestFocus()
    }

    private fun search() {
        if (query.text.isBlank()) {
            adapter.submit(emptyList())
            showStatus("Napište, co hledáte.")
            return
        }
        reload("Nic jsme nenašli. Zkuste jiné slovo.")
    }
}
