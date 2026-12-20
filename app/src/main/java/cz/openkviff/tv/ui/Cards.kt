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
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.asImage
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.size.Precision
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Row
import cz.openkviff.tv.api.RowKind
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.TileType
import cz.openkviff.tv.api.Tivio
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

const val CARD_W = 200
const val CARD_IMG_H = 116
const val CARD_RADIUS = 3
/** Room for the focus ring just outside the poster. */
const val CARD_RING = 2.5f
/** Space between two posters. */
const val CARD_GAP = 15

/** Space between lines of a grid, under each card's title. */
const val GRID_ROW_GAP = 22

fun openTile(ctx: Context, tile: Tile) {
    val cls = if (tile.type == TileType.TAG) GridActivity::class.java else DetailActivity::class.java
    ctx.startActivity(tile.putInto(Intent(ctx, cls)))
}

/**
 * What holding OK on a film offers: take it off "Rozkoukané" (on this TV) and add it to or
 * remove it from "Chci vidět". [changed] redraws the lists afterwards.
 */
fun showCardMenu(activity: android.app.Activity, tile: Tile, changed: () -> Unit) {
    if (tile.type == TileType.TAG) return
    val app = activity.application as cz.openkviff.tv.App
    val d = TvDialog(activity, tile.title, stacked = true)
    if (app.watch.position(tile.id) > 0) {
        d.button("Odebrat z Rozkoukaných") { app.watch.hide(tile.id); changed() }
    }
    val wanted = app.want.contains(tile.id)
    d.button(if (wanted) "Odebrat z Chci vidět" else "Přidat do Chci vidět") {
        app.accountLists.setWant(tile, app.want.toggle(tile)); changed()
    }
    d.button("Zpět")
    d.show()
}

fun playTile(ctx: Context, tile: Tile) {
    if (tile.type == TileType.TAG) return openTile(ctx, tile)
    ctx.startActivity(tile.putInto(Intent(ctx, PlayerActivity::class.java)).putExtra("resume", true))
}

/** A poster card built in code (cheaper than inflating XML hundreds of times). */
class CardHolder(val root: LinearLayout, val image: ImageView, val title: TextView, val progress: View,
                 private val badge: TextView, private val imgW: Int, private val imgH: Int) : RecyclerView.ViewHolder(root) {
    var tile: Tile? = null
    private var rentalJob: Job? = null

    companion object {
        fun create(ctx: Context, wDp: Int = CARD_W, hDp: Int = CARD_IMG_H, gapDp: Int = CARD_GAP, bottomDp: Int = 0): CardHolder {
            val ring = ctx.dp(CARD_RING)
            val imgW = ctx.dp(wDp)
            val imgH = ctx.dp(hDp)
            val boxW = imgW + 2 * ring
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isClickable = true
                layoutParams = RecyclerView.LayoutParams(boxW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ctx.dp(gapDp) - 2 * ring
                    bottomMargin = ctx.dp(bottomDp)
                }
            }
            val box = FrameLayout(ctx).apply {
                isDuplicateParentStateEnabled = true
                // Rounded corners come from a mask painted over the poster, not from clipping:
                // the mask is four tiny shared bitmaps and costs nothing measurable per frame.
                foreground = LayerDrawable(arrayOf(
                    CornerMask(ctx, ctx.dp(CARD_RADIUS)),
                    ContextCompat.getDrawable(ctx, R.drawable.card_focus),
                )).apply { setLayerInset(0, ring, ring, ring, ring) }
            }
            val image = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            box.addView(image, FrameLayout.LayoutParams(imgW, imgH).apply { setMargins(ring, ring, ring, ring) })
            val progress = View(ctx).apply {
                setBackgroundColor(ContextCompat.getColor(ctx, R.color.accent))
                visibility = View.GONE
            }
            box.addView(progress, FrameLayout.LayoutParams(0, ctx.dp(3), Gravity.BOTTOM or Gravity.START)
                .apply { setMargins(ring, 0, 0, ring) })
            // Top-left label: "Video · 6 min" on clips, so they don't pass for the film of the same
            // name, or "Jen k půjčení" on films outside the subscription. A card is never both:
            // clips are known only from the search index, rentals only from the screen rows.
            val badge = TextView(ctx).apply {
                wideText(6f)
                background = GradientDrawable().apply {
                    setColor(0xE608111F.toInt())
                    cornerRadius = ctx.dp(100).toFloat()
                }
                setPadding(ctx.dp(7), ctx.dp(4), ctx.dp(7), ctx.dp(4))
                visibility = View.GONE
            }
            box.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START).apply { setMargins(ring + ctx.dp(6), ring + ctx.dp(6), 0, 0) })
            root.addView(box, LinearLayout.LayoutParams(boxW, imgH + 2 * ring))
            val title = TextView(ctx).apply {
                wideText(8f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, ctx.dp(8), 0, 0)
            }
            root.addView(title, LinearLayout.LayoutParams(boxW, ViewGroup.LayoutParams.WRAP_CONTENT))
            return CardHolder(root, image, title, progress, badge, imgW, imgH)
        }
    }

    fun bind(t: Tile) {
        tile = t
        title.text = t.title
        root.contentDescription = t.title
        if (t.clip) {
            rentalJob?.cancel()
            badge.text = clipLabel(t.durationMs).upper()
            badge.visibility = View.VISIBLE
        } else {
            badge.text = "Jen k půjčení".upper()
            showRental(t)
        }
        if (t.progress > 0f) {
            progress.visibility = View.VISIBLE
            progress.layoutParams.width = (imgW * t.progress).toInt().coerceAtLeast(1)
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
                size(imgW, imgH)
                precision(Precision.EXACT)
                crossfade(false)
            }
        } else {
            image.dispose()
            image.setImageDrawable(surface(ctx))
        }
    }

    private fun showRental(t: Tile) {
        rentalJob?.cancel()
        val now = Tivio.rentalOnlyNow(t)
        badge.visibility = if (now == true) View.VISIBLE else View.GONE
        if (now != null) return
        // The first cards wait for a handful of payment records; later ones know at once.
        val scope = (root.context as? LifecycleOwner)?.lifecycleScope ?: return
        rentalJob = scope.launch {
            val only = Tivio.loadRentalOnly(t)
            if (tile === t) badge.visibility = if (only) View.VISIBLE else View.GONE
        }
    }
}

/** "Video · 6 min", or just "Video" when the length isn't known. */
private fun clipLabel(durationMs: Long): String =
    if (durationMs <= 0) "Video" else "Video · ${((durationMs + 30_000) / 60_000).coerceAtLeast(1)} min"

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
        private val cache = HashMap<Long, Array<Bitmap>>()
        fun cornerBitmaps(r: Int, color: Int): Array<Bitmap> {
            val key = (r.toLong() shl 32) or (color.toLong() and 0xFFFFFFFFL)
            cache[key]?.let { return it }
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
            cache[key] = out
            return out
        }
    }
}

fun surface(ctx: Context) = ColorDrawable(ContextCompat.getColor(ctx, R.color.surface))

/** Common base for lists of tiles that page in more items near their end. */
abstract class TileAdapter<VH : RecyclerView.ViewHolder>(private val onNearEnd: (() -> Unit)?) : RecyclerView.Adapter<VH>() {
    var items: List<Tile> = emptyList()
        private set

    fun submit(list: List<Tile>) {
        items = list
        notifyDataSetChanged()
    }

    fun appended(oldSize: Int, newItems: List<Tile>) {
        items = items + newItems
        notifyItemRangeInserted(oldSize, newItems.size)
    }

    override fun getItemCount() = items.size

    protected fun nearEnd(holder: VH, position: Int) {
        if (onNearEnd != null && position >= items.size - 6) holder.itemView.post { onNearEnd.invoke() }
    }
}

class CardAdapter(
    onNearEnd: (() -> Unit)? = null,
    /** Space under each card's title; grids need it, rows have their own. */
    private val bottomDp: Int = 0,
    /** Holding OK on a card; the same handler for every list, since cards move between them. */
    private val onLongClick: ((Tile) -> Unit)? = null,
    private val onClick: (Tile) -> Unit,
) : TileAdapter<CardHolder>(onNearEnd) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder =
        CardHolder.create(parent.context, bottomDp = bottomDp).also { h ->
            h.root.setOnClickListener { h.tile?.let(onClick) }
            if (onLongClick != null) h.root.setOnLongClickListener { h.tile?.let(onLongClick); true }
        }

    override fun onBindViewHolder(holder: CardHolder, position: Int) {
        // Rows and the grid share one pool of cards, so the gap is set on every bind.
        val lp = holder.root.layoutParams as ViewGroup.MarginLayoutParams
        val gap = holder.root.context.dp(bottomDp)
        if (lp.bottomMargin != gap) { lp.bottomMargin = gap; holder.root.layoutParams = lp }
        holder.bind(items[position])
        nearEnd(holder, position)
    }

    override fun onViewRecycled(holder: CardHolder) {
        holder.image.dispose()
        holder.image.setImageDrawable(null)
    }
}

/** Keeps the focused row at a fixed height on screen instead of creeping along the edge. */
class AlignedLayoutManager(ctx: Context, private val offsetPx: Int, private val bannerOffsetPx: Int = offsetPx) :
    LinearLayoutManager(ctx, VERTICAL, false) {
    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: android.graphics.Rect, immediate: Boolean, focusedChildVisible: Boolean,
    ): Boolean {
        val target = when {
            getPosition(child) == 0 -> 0
            getItemViewType(child) == RowKind.BANNERS.ordinal -> bannerOffsetPx
            else -> offsetPx
        }
        val dy = getDecoratedTop(child) - parent.paddingTop - target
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
    // Android pick the "nearest" view elsewhere. Left from the first card opens the menu.
    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val step = when (direction) {
            View.FOCUS_RIGHT -> 1
            View.FOCUS_LEFT -> -1
            else -> return null
        }
        val item = findContainingItemView(focused) ?: return null
        val target = getPosition(item) + step
        if (target < 0) return null
        if (target >= itemCount) return focused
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

/** One catalog row: a title and a horizontal list of cards or banners. */
class RowHolder(val root: LinearLayout, val title: TextView?, val list: RecyclerView) : RecyclerView.ViewHolder(root) {
    var row: Row? = null
    lateinit var adapter: TileAdapter<*>
}

class RowsAdapter(
    private val pool: RecyclerView.RecycledViewPool,
    private val loadMore: (Row, (oldSize: Int, added: List<Tile>) -> Unit) -> Unit,
    private val onClick: (Tile) -> Unit,
    private val onPlay: (Tile) -> Unit,
    /** Called with the large picture's film whenever it is shown, so the screen can draw its backdrop. */
    private val onHero: (Tile) -> Unit,
    private val onLongClick: ((Tile) -> Unit)? = null,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var rows: List<Row> = emptyList()
        private set
    private val scrollState = HashMap<String, Pair<Int, Int>>()
    private val bannerPool = RecyclerView.RecycledViewPool()

    fun submit(list: List<Row>) {
        rows = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = rows[position].kind.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        if (viewType == RowKind.HERO.ordinal) return HeroHolder.create(ctx, onPlay)
        val banners = viewType == RowKind.BANNERS.ordinal
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, 0, 0, ctx.dp(if (banners) 30 else 34))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val title = if (banners) null else TextView(ctx).apply {
            wideText(8f, R.color.text_dim)
            letterSpacing = 0.03f
            setPadding(ctx.dp(CONTENT_START), 0, 0, ctx.dp(5))
            maxLines = 1
        }.also { root.addView(it) }
        val list = RecyclerView(ctx).apply {
            layoutManager = RowLayoutManager(ctx).apply {
                initialPrefetchItemCount = if (banners) 2 else 5
                recycleChildrenOnDetach = true
            }
            setRecycledViewPool(if (banners) bannerPool else pool)
            setHasFixedSize(true)
            itemAnimator = null
            clipToPadding = false
            setPadding(ctx.dp(CONTENT_START), 0, ctx.dp(CONTENT_START), 0)
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val holder = RowHolder(root, title, list)
        val more: () -> Unit = {
            holder.row?.let { r ->
                loadMore(r) { old, added -> if (holder.row === r) holder.adapter.appended(old, added) }
            }
        }
        holder.adapter = if (banners) BannerAdapter(more, onPlay) else CardAdapter(more, onLongClick = onLongClick, onClick = onClick)
        list.adapter = holder.adapter
        return holder
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rows[position]
        if (holder is HeroHolder) {
            row.tiles.firstOrNull()?.let { holder.bind(it); onHero(it) }
            return
        }
        holder as RowHolder
        holder.row = row
        holder.title?.text = row.title.upper()
        holder.adapter.submit(row.tiles.toList())
        val lm = holder.list.layoutManager as LinearLayoutManager
        val saved = scrollState[row.id]
        if (saved != null) lm.scrollToPositionWithOffset(saved.first, saved.second) else lm.scrollToPosition(0)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder !is RowHolder) return
        val row = holder.row ?: return
        val lm = holder.list.layoutManager as LinearLayoutManager
        val first = lm.findFirstVisibleItemPosition()
        if (first >= 0) {
            val left = lm.findViewByPosition(first)?.left ?: 0
            scrollState[row.id] = first to (left - holder.list.paddingLeft)
        }
    }
}
