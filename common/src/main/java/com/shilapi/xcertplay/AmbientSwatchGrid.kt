package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AmbientAlbumPalette
import kotlin.math.roundToInt

/**
 * The car's 31 ambient colors as tappable swatches, drawn with the stock settings' preview colors.
 * [single] picks one color; otherwise any number may be selected, but never none.
 */
internal class AmbientSwatchGrid(
    context: Context,
    private val accent: Int,
    initial: Set<Int>,
    var single: Boolean,
    private val onChanged: (Set<Int>) -> Unit,
    private val onLastDeselected: () -> Unit,
) : ViewGroup(context) {
    var selection: Set<Int> = initial
        private set
    private val swatches = HashMap<Int, FrameLayout>()
    private val density = context.resources.displayMetrics.density
    private var columns = 1
    private var rowHeight = 0

    init {
        for (index in 1..COLORS) {
            val swatch = swatchView(context, index)
            swatches[index] = swatch
            addView(swatch)
        }
        refresh()
    }

    // Use the whole row width, with equal space around each fixed-size swatch and its name below.
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val fontScale = context.resources.configuration.fontScale
        val tileWidth = maxOf(dp(SWATCH_DP), dp((TILE_WIDTH_DP * fontScale.coerceAtLeast(1f)).roundToInt()))
        val labelHeight = dp((LABEL_HEIGHT_DP * fontScale).roundToInt())
        val minimumCellWidth = tileWidth + dp(MARGIN_DP) * 2
        val width = resolveSize(maxOf(MeasureSpec.getSize(widthSpec),
            dp(SWATCH_DP) + dp(MARGIN_DP) * 2 + paddingLeft + paddingRight), widthSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        columns = (available / minimumCellWidth).coerceAtLeast(1)
        // A window narrower than one tile shrinks the tile, and the swatch with it, instead of clipping.
        val cellWidth = minOf(tileWidth, (available / columns - dp(MARGIN_DP) * 2).coerceAtLeast(0))
        val swatchSize = minOf(dp(SWATCH_DP), cellWidth)
        for (i in 0 until childCount) {
            val tile = getChildAt(i) as ViewGroup
            for (tag in listOf(COLOR, CHECK)) tile.findViewWithTag<View>(tag).layoutParams.apply {
                this.width = swatchSize
                height = swatchSize
            }
            tile.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(swatchSize + labelHeight, MeasureSpec.EXACTLY))
        }
        rowHeight = swatchSize + labelHeight + dp(MARGIN_DP) * 2
        val rows = (childCount + columns - 1) / columns
        setMeasuredDimension(width, resolveSize(paddingTop + rows * rowHeight + paddingBottom, heightSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val available = (right - left - paddingLeft - paddingRight).coerceAtLeast(0)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val logicalColumn = i % columns
            val column = if (layoutDirection == LAYOUT_DIRECTION_RTL) columns - 1 - logicalColumn else logicalColumn
            val cellLeft = paddingLeft + available * column / columns
            val cellRight = paddingLeft + available * (column + 1) / columns
            val x = cellLeft + (cellRight - cellLeft - child.measuredWidth) / 2
            val y = paddingTop + i / columns * rowHeight + dp(MARGIN_DP)
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams = MarginLayoutParams(-2, -2)
    override fun generateLayoutParams(attrs: android.util.AttributeSet?): LayoutParams = MarginLayoutParams(context, attrs)
    override fun generateLayoutParams(p: LayoutParams): LayoutParams = MarginLayoutParams(p)
    override fun checkLayoutParams(p: LayoutParams): Boolean = p is MarginLayoutParams

    fun setSelection(colors: Set<Int>) {
        selection = colors
        refresh()
    }

    fun setInteractive(enabled: Boolean) {
        isEnabled = enabled
        swatches.values.forEach { it.isEnabled = enabled }
        alpha = if (enabled) 1f else 0.4f
    }

    private fun swatchView(context: Context, index: Int): FrameLayout {
        val size = dp(SWATCH_DP)
        val labelHeight = dp((LABEL_HEIGHT_DP * context.resources.configuration.fontScale).roundToInt())
        val check = TextView(context).apply {
            text = "✓"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (isLight(AmbientAlbumPalette.previewRgb(index))) Color.BLACK else Color.WHITE)
            tag = CHECK
        }
        return FrameLayout(context).apply {
            tag = "ambient-swatch"
            isClickable = true
            isFocusable = true
            addView(View(context).apply { tag = COLOR }, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(check, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(TextView(context).apply {
                text = colorName(context, index)
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(accent)
                maxLines = 2
            }, FrameLayout.LayoutParams(-1, labelHeight, Gravity.BOTTOM))
            setOnClickListener { toggle(index) }
        }
    }

    private fun toggle(index: Int) {
        if (!isEnabled) return
        val next = when {
            single -> setOf(index)
            index in selection && selection.size == 1 -> { onLastDeselected(); return }
            index in selection -> selection - index
            else -> selection + index
        }
        if (next == selection) return
        selection = next
        refresh()
        onChanged(next)
    }

    private fun refresh() {
        for ((index, swatch) in swatches) {
            val selected = index in selection
            swatch.findViewWithTag<View>(COLOR).background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(AmbientAlbumPalette.previewRgb(index))
                if (selected) setStroke(dp(3), accent) else setStroke(dp(1), UNSELECTED_RING)
            }
            swatch.findViewWithTag<View>(CHECK).visibility = if (selected) VISIBLE else INVISIBLE
            swatch.contentDescription = context.getString(
                if (selected) R.string.settings_ambient_swatch_selected else R.string.settings_ambient_swatch, index, colorName(context, index),
            )
        }
    }

    private fun isLight(rgb: Int): Boolean =
        (0.299 * Color.red(rgb) + 0.587 * Color.green(rgb) + 0.114 * Color.blue(rgb)) > 150

    private fun dp(value: Int) = (value * density).roundToInt()

    internal companion object {
        const val COLORS = 31
        fun colorName(context: Context, index: Int): String {
            require(index in 1..COLORS)
            return context.resources.getStringArray(R.array.settings_ambient_color_names)[index - 1]
        }
        private const val TILE_WIDTH_DP = 84
        private const val LABEL_HEIGHT_DP = 34
        private const val COLOR = "color"
        private const val SWATCH_DP = 44
        private const val MARGIN_DP = 5
        private const val CHECK = "check"
        private const val UNSELECTED_RING = 0x55808080
    }
}
