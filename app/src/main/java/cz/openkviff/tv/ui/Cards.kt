package cz.openkviff.tv.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import coil3.asImage
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.size.Precision
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Row
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.TileType

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

const val CARD_W = 200
const val CARD_IMG_H = 113
const val CARD_MARGIN = 8

fun openTile(ctx: Context, tile: Tile) {
    val cls = if (tile.type == TileType.TAG) GridActivity::class.java else DetailActivity::class.java
    ctx.startActivity(tile.putInto(Intent(ctx, cls)))
}

/** A poster card built in code (cheaper than inflating XML hundreds of times). */
class CardHolder(val root: LinearLayout, val image: ImageView, val title: TextView, val progress: View) :
    RecyclerView.ViewHolder(root) {
    var tile: Tile? = null

    companion object {
        fun create(ctx: Context): CardHolder {
            val w = ctx.dp(CARD_W)
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isClickable = true
                layoutParams = RecyclerView.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    val m = ctx.dp(CARD_MARGIN)
                    setMargins(m, 0, m, m)
                }
            }
            val box = FrameLayout(ctx).apply {
                isDuplicateParentStateEnabled = true
                // No rounded clipping and no background under the poster: on this TV's GPU,
                // clipping each card to a rounded outline was the main cause of dropped frames.
                foreground = ContextCompat.getDrawable(ctx, R.drawable.card_focus)
            }
            val image = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            box.addView(image, FrameLayout.LayoutParams(w, ctx.dp(CARD_IMG_H)))
            val progress = View(ctx).apply {
                setBackgroundColor(ContextCompat.getColor(ctx, R.color.accent))
                visibility = View.GONE
            }
            box.addView(progress, FrameLayout.LayoutParams(0, ctx.dp(4), Gravity.BOTTOM or Gravity.START))
            root.addView(box, LinearLayout.LayoutParams(w, ctx.dp(CARD_IMG_H)))
            val title = TextView(ctx).apply {
                isDuplicateParentStateEnabled = true
                setTextColor(ContextCompat.getColorStateList(ctx, R.drawable.card_title))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(ctx.dp(2), ctx.dp(5), ctx.dp(2), 0)
            }
            root.addView(title, LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
            return CardHolder(root, image, title, progress)
        }
    }

    fun bind(t: Tile) {
        tile = t
        title.text = t.title
        root.contentDescription = t.title
        if (t.progress > 0f) {
            progress.visibility = View.VISIBLE
            progress.layoutParams.width = (root.context.dp(CARD_W) * t.progress).toInt().coerceAtLeast(1)
            progress.requestLayout()
        } else {
            progress.visibility = View.GONE
        }
        val ctx = root.context
        if (t.image != null) {
            image.load(t.image) {
                placeholder(surface(ctx).asImage())
                error(surface(ctx).asImage())
                size(ctx.dp(CARD_W), ctx.dp(CARD_IMG_H))
                precision(Precision.INEXACT)
                crossfade(false)
            }
        } else {
            image.dispose()
            image.setImageDrawable(surface(ctx))
        }
    }
}

private fun surface(ctx: Context) = ColorDrawable(ContextCompat.getColor(ctx, R.color.surface))

class CardAdapter(
    private val onNearEnd: (() -> Unit)? = null,
    private val onClick: (Tile) -> Unit,
) : RecyclerView.Adapter<CardHolder>() {
    var items: List<Tile> = emptyList()
        private set

    init { setHasStableIds(false) }

    fun submit(list: List<Tile>) {
        items = list
        notifyDataSetChanged()
    }

    fun appended(oldSize: Int, newItems: List<Tile>) {
        items = items + newItems
        notifyItemRangeInserted(oldSize, newItems.size)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder =
        CardHolder.create(parent.context).also { h ->
            h.root.setOnClickListener { h.tile?.let(onClick) }
        }

    override fun onBindViewHolder(holder: CardHolder, position: Int) {
        holder.bind(items[position])
        if (onNearEnd != null && position >= items.size - 6) holder.root.post { onNearEnd.invoke() }
    }

    override fun onViewRecycled(holder: CardHolder) {
        holder.image.dispose()
        holder.image.setImageDrawable(null)
    }
}

/** Keeps the focused row at a fixed height on screen instead of creeping along the edge. */
class AlignedLayoutManager(ctx: Context, private val offsetPx: Int) :
    LinearLayoutManager(ctx, VERTICAL, false) {
    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: android.graphics.Rect, immediate: Boolean, focusedChildVisible: Boolean,
    ): Boolean {
        val dy = getDecoratedTop(child) - parent.paddingTop - offsetPx
        if (dy == 0) return false
        // Holding the D-pad queues many moves; jump instead of stacking smooth scrolls.
        if (immediate || parent.scrollState != RecyclerView.SCROLL_STATE_IDLE) parent.scrollBy(0, dy)
        else parent.smoothScrollBy(0, dy)
        return true
    }
}

/** One catalog row: a title and a horizontal list of cards. */
class RowHolder(val root: LinearLayout, val title: TextView, val list: RecyclerView) : RecyclerView.ViewHolder(root) {
    var row: Row? = null
    lateinit var adapter: CardAdapter
}

class RowsAdapter(
    private val pool: RecyclerView.RecycledViewPool,
    private val loadMore: (Row, (oldSize: Int, added: List<Tile>) -> Unit) -> Unit,
    private val onClick: (Tile) -> Unit,
) : RecyclerView.Adapter<RowHolder>() {
    var rows: List<Row> = emptyList()
        private set
    private val scrollState = HashMap<String, Pair<Int, Int>>()

    fun submit(list: List<Row>) {
        rows = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
        val ctx = parent.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, ctx.dp(6), 0, ctx.dp(4))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val title = TextView(ctx).apply {
            setTextColor(ContextCompat.getColor(ctx, R.color.text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(ctx.dp(48), 0, 0, ctx.dp(8))
            maxLines = 1
        }
        root.addView(title)
        val list = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 5
                recycleChildrenOnDetach = true
            }
            setRecycledViewPool(pool)
            setHasFixedSize(true)
            itemAnimator = null
            clipToPadding = false
            setPadding(ctx.dp(40), 0, ctx.dp(40), 0)
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val holder = RowHolder(root, title, list)
        holder.adapter = CardAdapter(onNearEnd = {
            val r = holder.row ?: return@CardAdapter
            loadMore(r) { old, added -> if (holder.row === r) holder.adapter.appended(old, added) }
        }, onClick = onClick)
        list.adapter = holder.adapter
        return holder
    }

    override fun onBindViewHolder(holder: RowHolder, position: Int) {
        val row = rows[position]
        holder.row = row
        holder.title.text = row.title
        holder.adapter.submit(row.tiles.toList())
        val lm = holder.list.layoutManager as LinearLayoutManager
        val saved = scrollState[row.id]
        if (saved != null) lm.scrollToPositionWithOffset(saved.first, saved.second) else lm.scrollToPosition(0)
    }

    override fun onViewRecycled(holder: RowHolder) {
        val row = holder.row ?: return
        val lm = holder.list.layoutManager as LinearLayoutManager
        val first = lm.findFirstVisibleItemPosition()
        if (first >= 0) {
            val left = lm.findViewByPosition(first)?.left ?: 0
            scrollState[row.id] = first to (left - holder.list.paddingLeft)
        }
    }
}
