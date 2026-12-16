package cz.openkviff.tv.ui

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import cz.openkviff.tv.R

/**
 * The menu on the left edge. Collapsed it shows only icons; when it gets focus it opens
 * with labels over a dark fade. Opening only toggles label visibility and one gradient,
 * with no animation, so it costs a single cheap frame.
 */
class Sidebar(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private class Item(val view: LinearLayout, val label: TextView)

    private val items = ArrayList<Item>()
    private val top = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val bottom = LinearLayout(ctx).apply { orientation = VERTICAL }
    private var selected = 0
    var expanded = false
        private set

    /** Called when the menu opens or closes. */
    var onExpand: ((Boolean) -> Unit)? = null
    /** Where Right leads from the menu: the place in the catalog the user came from. */
    var exitRight: (() -> View?)? = null

    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> setExpanded(hasFocus()) }

    init {
        orientation = VERTICAL
        background = ContextCompat.getDrawable(ctx, R.drawable.sidebar_bg)
        setPadding(0, 0, ctx.dp(8), ctx.dp(18))
        addView(Space(ctx), LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 0, 1f))
        addView(top, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(Space(ctx), LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 0, 1f))
        addView(bottom, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun add(icon: Int, label: String, atBottom: Boolean = false, onClick: () -> Unit) {
        val ctx = context
        val tint = ContextCompat.getColorStateList(ctx, R.drawable.menu_tint)
        val row = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(ctx, R.drawable.menu_item_bg)
            setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
            isFocusable = true
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }
        val img = ImageView(ctx).apply {
            setImageResource(icon)
            imageTintList = tint
            isDuplicateParentStateEnabled = true
        }
        row.addView(img, LayoutParams(ctx.dp(12), ctx.dp(12)))
        val text = TextView(ctx).apply {
            this.text = label.upper()
            wideText(8f)
            setTextColor(tint)
            isDuplicateParentStateEnabled = true
            visibility = View.GONE
        }
        row.addView(text, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = ctx.dp(7) })
        val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dp(24)).apply {
            marginStart = ctx.dp(10)
            topMargin = ctx.dp(5)
            bottomMargin = ctx.dp(5)
        }
        (if (atBottom) bottom else top).addView(row, lp)
        items += Item(row, text)
    }

    fun select(index: Int) { selected = index }

    fun focusSelected() { items.getOrNull(selected)?.view?.requestFocus() }

    private fun setExpanded(on: Boolean) {
        if (on == expanded) return
        expanded = on
        items.forEach { it.label.visibility = if (on) View.VISIBLE else View.GONE }
        background = if (on) null else ContextCompat.getDrawable(context, R.drawable.sidebar_bg)
        onExpand?.invoke(on)
    }

    // From the catalog, Left always lands on the current section, never on the nearest icon.
    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        if (hasFocus()) super.addFocusables(views, direction, focusableMode)
        else items.getOrNull(selected)?.view?.addFocusables(views, direction, focusableMode)
    }

    override fun focusSearch(focused: View?, direction: Int): View? {
        val i = items.indexOfFirst { it.view === focused }
        if (focused != null && i >= 0) {
            when (direction) {
                FOCUS_UP -> return items.getOrNull(i - 1)?.view ?: focused
                FOCUS_DOWN -> return items.getOrNull(i + 1)?.view ?: focused
                FOCUS_LEFT -> return focused
                FOCUS_RIGHT -> exitRight?.invoke()?.let { return it }
            }
        }
        return super.focusSearch(focused, direction)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(focusListener)
        super.onDetachedFromWindow()
    }
}
