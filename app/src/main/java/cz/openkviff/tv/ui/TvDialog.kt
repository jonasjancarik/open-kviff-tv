package cz.openkviff.tv.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cz.openkviff.tv.R

/**
 * A small dialog in the app's own look: a heading, optional text and buttons, side by side or,
 * for a list of choices, one under another. The first button is the main one and has focus.
 */
class TvDialog(ctx: Context, title: String, text: String? = null, private val stacked: Boolean = false) {
    val dialog = Dialog(ctx)
    val body: TextView
    private val buttons: LinearLayout

    init {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(28), ctx.dp(24), ctx.dp(24), ctx.dp(20))
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(ctx, R.color.surface))
                cornerRadius = ctx.dp(12).toFloat()
            }
        }
        box.addView(TextView(ctx).apply {
            wideText(12f)
            setLineSpacing(0f, 1.15f)
            this.text = title
        })
        body = TextView(ctx).apply {
            setTextColor(ContextCompat.getColor(ctx, R.color.text_dim))
            textSize = 10f
            setLineSpacing(0f, 1.2f)
            this.text = text
            visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        box.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = ctx.dp(10) })
        buttons = LinearLayout(ctx).apply { orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        box.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = ctx.dp(20); marginStart = -ctx.dp(4) })

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(box, ViewGroup.LayoutParams(ctx.dp(if (stacked) 340 else 440), ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.7f)
            setWindowAnimations(0)
        }
    }

    /** Adds a button; [close] dismisses the dialog before running [action]. */
    fun button(label: String, close: Boolean = true, action: () -> Unit = {}): TextView {
        val ctx = dialog.context
        val primary = buttons.childCount == 0
        val b = TextView(ctx, null, 0, if (primary) R.style.TvButton_Primary else R.style.TvButton).apply {
            text = label
            setOnClickListener { if (close) dialog.dismiss(); action() }
        }
        buttons.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { if (stacked) bottomMargin = ctx.dp(6) else marginEnd = ctx.dp(8) })
        return b
    }

    fun clearButtons() = buttons.removeAllViews()

    fun show(): TvDialog {
        dialog.show()
        buttons.getChildAt(0)?.requestFocus()
        return this
    }
}
