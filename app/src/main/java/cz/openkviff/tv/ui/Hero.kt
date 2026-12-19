package cz.openkviff.tv.ui

import android.content.Context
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
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil3.asImage
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.request.transformations
import cz.openkviff.tv.R
import cz.openkviff.tv.api.Tile
import cz.openkviff.tv.api.Tivio
import cz.openkviff.tv.api.formatRentals
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Height of the large picture at the top of a screen; the first row starts right below it. */
const val HERO_H = 357

/** A primary pill button: blue, with a ring when focused. */
fun Context.playButton(): TextView = TextView(this).apply {
    wideText(8f)
    background = ContextCompat.getDrawable(context, R.drawable.btn_primary)
    playLabel(true)
    gravity = Gravity.CENTER_VERTICAL
    setPadding(dp(16), dp(10), dp(18), dp(10))
    isFocusable = true
    isClickable = true
}

/** "Přehrát" with a play icon, or "Podrobnosti" for a film that has to be rented first. */
private fun TextView.playLabel(play: Boolean) {
    text = (if (play) "Přehrát" else "Podrobnosti").upper()
    if (play) startIcon(R.drawable.ic_play, 11f) else setCompoundDrawablesRelative(null, null, null, null)
}

/**
 * Finds out whether [tile] is outside the subscription and only for rent. The banners play a
 * film straight away, so for such a film they say so and open its detail instead. Only films
 * that list a rental are looked up, once per session each.
 */
private class RentalCheck(private val view: View, private val show: (Tivio.Access?) -> Unit) {
    private var job: Job? = null
    var access: Tivio.Access? = null
        private set
    val rentalOnly get() = access?.rentalOnly == true

    fun start(tile: Tile) {
        job?.cancel()
        access = null
        show(null)
        if (!tile.rentable) return
        val scope = (view.context as? LifecycleOwner)?.lifecycleScope ?: return
        job = scope.launch {
            access = runCatching { Tivio.access(tile.id) }.getOrNull()
            show(access)
        }
    }

    /** Plays [tile], or opens its detail when it has to be rented first. */
    fun open(tile: Tile, onPlay: (Tile) -> Unit) =
        if (rentalOnly) openTile(view.context, tile) else onPlay(tile)
}

/**
 * The large picture at the top of the home screen: title, a short description and a play
 * button. Its backdrop is drawn by the screen behind the whole list (see MainActivity),
 * so the text here sits on a plain transparent view.
 */
class HeroHolder(root: LinearLayout, private val title: TextView, private val desc: TextView,
                 private val note: TextView, private val play: TextView) : RecyclerView.ViewHolder(root) {
    var tile: Tile? = null
    private val rental = RentalCheck(root) { a ->
        val only = a?.rentalOnly == true
        note.visibility = if (only) View.VISIBLE else View.GONE
        if (only) note.text = "Není v předplatném. Půjčit si ho můžete na kviff.tv: ${formatRentals(a!!.rentals)}."
        play.playLabel(!only)
    }

    fun bind(t: Tile) {
        tile = t
        title.text = t.title
        desc.text = t.description.orEmpty()
        desc.visibility = if (t.description.isNullOrBlank()) View.GONE else View.VISIBLE
        rental.start(t)
    }

    companion object {
        fun create(ctx: Context, onPlay: (Tile) -> Unit): HeroHolder {
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(HERO_H))
                setPadding(ctx.dp(CONTENT_START), 0, 0, ctx.dp(100))
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                // The play button sits 4dp into the padding so its pill lines up with the text;
                // without this the left edge of its focus ring is cut off.
                clipToPadding = false
            }
            val title = TextView(ctx).apply {
                typeface = Fonts.bold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setTextColor(ContextCompat.getColor(ctx, R.color.text))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val desc = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(0xEEFFFFFF.toInt())
                setLineSpacing(0f, 1.1f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val note = rentalNote(ctx, 9.5f)
            val play = ctx.playButton()
            root.addView(title, LinearLayout.LayoutParams(ctx.dp(600), ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(desc, LinearLayout.LayoutParams(ctx.dp(440), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(6) })
            root.addView(note, LinearLayout.LayoutParams(ctx.dp(440), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(6) })
            root.addView(play, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dp(10)
                marginStart = -ctx.dp(4)
            })
            val holder = HeroHolder(root, title, desc, note, play)
            play.setOnClickListener { holder.tile?.let { holder.rental.open(it, onPlay) } }
            return holder
        }
    }
}

/** A wide banner between rows: a film's picture with its title and a play button. */
class BannerHolder(val root: FrameLayout, val image: ImageView, val title: TextView, note: TextView,
                   pill: TextView, private val w: Int, private val h: Int) : RecyclerView.ViewHolder(root) {
    var tile: Tile? = null
    private val rental = RentalCheck(root) { a ->
        val only = a?.rentalOnly == true
        note.visibility = if (only) View.VISIBLE else View.GONE
        if (only) note.text = "Není v předplatném, půjčuje se od ${a!!.rentals.first().priceCzk} Kč"
        pill.playLabel(!only)
    }

    /** Plays the film, or opens its detail when it has to be rented first. */
    fun open(onPlay: (Tile) -> Unit) = tile?.let { rental.open(it, onPlay) }

    fun bind(t: Tile) {
        tile = t
        title.text = t.title
        root.contentDescription = t.title
        rental.start(t)
        val ctx = root.context
        val url = t.backdrop ?: t.image
        if (url == null) {
            image.dispose(); image.setImageDrawable(surface(ctx)); return
        }
        // Half the panel resolution, with the left fade painted in while decoding: a banner
        // scrolls in as one texture upload, and a smaller one keeps that frame on time.
        val bw = w / 2
        val bh = h / 2
        image.load(url) {
            placeholder(surface(ctx).asImage())
            error(surface(ctx).asImage())
            size(bw, bh)
            transformations(Shade(bw, bh, Shade.Kind.BANNER, ContextCompat.getColor(ctx, R.color.bg)))
            crossfade(false)
        }
    }

    companion object {
        fun create(ctx: Context): BannerHolder {
            val w = ctx.resources.displayMetrics.widthPixels - ctx.dp(CONTENT_START) - ctx.dp(6)
            val h = ctx.dp(244)
            val root = FrameLayout(ctx).apply {
                isFocusable = true
                isClickable = true
                layoutParams = RecyclerView.LayoutParams(w, h).apply { marginEnd = ctx.dp(CARD_GAP) }
                foreground = CornerMask(ctx, ctx.dp(5))
            }
            val image = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            root.addView(image, FrameLayout.LayoutParams(w, h))
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isDuplicateParentStateEnabled = true
                clipChildren = false
            }
            val title = TextView(ctx).apply {
                typeface = Fonts.bold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                setTextColor(ContextCompat.getColor(ctx, R.color.text))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            box.addView(title, LinearLayout.LayoutParams(ctx.dp(420), ViewGroup.LayoutParams.WRAP_CONTENT))
            val note = rentalNote(ctx, 9f)
            box.addView(note, LinearLayout.LayoutParams(ctx.dp(420), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(6) })
            val pill = ctx.playButton().apply {
                isFocusable = false
                isClickable = false
                isDuplicateParentStateEnabled = true
                // A new background resets the padding, so set it again.
                val (l, t, r, b) = listOf(paddingLeft, paddingTop, paddingRight, paddingBottom)
                background = ContextCompat.getDrawable(ctx, R.drawable.btn_banner)
                setPadding(l, t, r, b)
            }
            box.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = ctx.dp(12)
                marginStart = -ctx.dp(4)
            })
            root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = ctx.dp(18) })
            return BannerHolder(root, image, title, note, pill, w, h)
        }
    }
}

class BannerAdapter(onNearEnd: (() -> Unit)?, private val onPlay: (Tile) -> Unit) : TileAdapter<BannerHolder>(onNearEnd) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BannerHolder =
        BannerHolder.create(parent.context).also { h -> h.root.setOnClickListener { h.open(onPlay) } }

    override fun onBindViewHolder(holder: BannerHolder, position: Int) {
        holder.bind(items[position])
        nearEnd(holder, position)
    }

    override fun onViewRecycled(holder: BannerHolder) {
        holder.image.dispose()
        holder.image.setImageDrawable(null)
    }
}

/** The line that says a film is not in the subscription; hidden until that is known. */
private fun rentalNote(ctx: Context, sizeSp: Float) = TextView(ctx).apply {
    typeface = Fonts.bold
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(ContextCompat.getColor(ctx, R.color.text))
    setLineSpacing(0f, 1.1f)
    maxLines = 2
    ellipsize = TextUtils.TruncateAt.END
    visibility = View.GONE
}
