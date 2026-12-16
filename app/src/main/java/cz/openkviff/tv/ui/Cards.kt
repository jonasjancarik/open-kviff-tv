package cz.openkviff.tv.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.asImage
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.size.Precision
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Row
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.TileType

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

const val CARD_RADIUS = 6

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
                // Rounded corners come from a mask painted over the poster, not from clipping:
                // the mask is four tiny shared bitmaps and costs nothing measurable per frame.
                foreground = LayerDrawable(arrayOf(
                    CornerMask(ctx, ctx.dp(CARD_RADIUS)),
                    ContextCompat.getDrawable(ctx, R.drawable.card_focus),
                ))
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
                // Decode straight to the card size: about half the pixels of the source,
                // so less to decode and upload while the list is moving.
                size(ctx.dp(CARD_W), ctx.dp(CARD_IMG_H))
                precision(Precision.EXACT)
                crossfade(false)
            }
        } else {
            image.dispose()
            image.setImageDrawable(surface(ctx))
        }
    }
}

/** Paints the four corners in the page colour, so a square poster looks rounded.
 *  Four tiny bitmaps shared by every card: drawing them costs almost nothing. */
class CornerMask(ctx: Context, private val r: Int) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val corners = cornerBitmaps(r, ContextCompat.getColor(ctx, R.color.bg))
    override fun draw(c: Canvas) {
        val b = bounds
        c.drawBitmap(corners[0], b.left.toFloat(), b.top.toFloat(), paint)
        c.drawBitmap(corners[1], (b.right - r).toFloat(), b.top.toFloat(), paint)
        c.drawBitmap(corners[2], b.left.toFloat(), (b.bottom - r).toFloat(), paint)
        c.drawBitmap(corners[3], (b.right - r).toFloat(), (b.bottom - r).toFloat(), paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private var cache: Pair<Int, Array<Bitmap>>? = null
        fun cornerBitmaps(r: Int, color: Int): Array<Bitmap> {
            cache?.let { if (it.first == r) return it.second }
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            val out = Array(4) { i ->
                Bitmap.createBitmap(r, r, Bitmap.Config.ARGB_8888).also { bmp ->
                    val c = Canvas(bmp)
                    // Corner i: 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right.
                    val cx = if (i % 2 == 0) r.toFloat() else 0f
                    val cy = if (i < 2) r.toFloat() else 0f
                    val path = Path().apply {
                        addRect(0f, 0f, r.toFloat(), r.toFloat(), Path.Direction.CW)
                        val hole = Path().apply { addCircle(cx, cy, r.toFloat(), Path.Direction.CW) }
                        op(hole, Path.Op.DIFFERENCE)
                    }
                    c.drawPath(path, p)
                }
            }
            cache = r to out
            return out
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

/** A horizontal row of cards. */
class RowLayoutManager(ctx: Context) : LinearLayoutManager(ctx, HORIZONTAL, false) {
    // Left/right always moves to the neighbouring card. If that card isn't laid out yet
    // (a held key outruns the scroll), stay put until the next repeat instead of letting
    // Android pick the "nearest" view elsewhere, such as a menu tab.
    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val step = when (direction) {
            View.FOCUS_RIGHT -> 1
            View.FOCUS_LEFT -> -1
            else -> return null
        }
        val item = findContainingItemView(focused) ?: return null
        val target = getPosition(item) + step
        if (target !in 0 until itemCount) return focused
        return findViewByPosition(target) ?: focused
    }
}

/**
 * A held D-pad key repeats about 20 times a second. Moving that often makes the TV
 * bind rows and decode posters faster than it can draw them, so repeats closer than
 * [gapMs] are dropped. Single presses are never affected.
 */
class KeyRepeatLimiter(private val gapMs: Long = 80) {
    private var last = 0L
    fun drop(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> Unit
            else -> return false
        }
        val now = SystemClock.uptimeMillis()
        if (event.repeatCount > 0 && now - last < gapMs) return true
        last = now
        return false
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
            layoutManager = RowLayoutManager(ctx).apply {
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
