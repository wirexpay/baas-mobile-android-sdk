package com.wirexapp.baas.example

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.widget.LinearLayout

/** A line through the daily closes of one symbol, with the low, the high and the change over the period. */
internal object PriceChart {
    private const val GREEN = 0xFF3CC65E.toInt()
    private const val PINK = 0xFFFF407F.toInt()

    /** Replaces what [into] shows with the chart of [symbol]. */
    fun render(into: LinearLayout, symbol: String, points: List<MarketData.Point>) {
        into.removeAllViews()
        val context = into.context
        val summary = MarketData.summary(points)
        if (summary == null) {
            into.addView(Ui.caption(context, "No price history for $symbol."))
            return
        }
        val change = MarketData.showChange(summary.changePct)
        into.addView(Ui.heading(context, "$symbol · ${MarketData.CHART_DAYS} days · $change").apply { textSize = 13f; setPadding(0, 16, 0, 8) })
        val height = (120 * context.resources.displayMetrics.density).toInt()
        val color = if ((summary.changePct ?: 0.0) < 0) PINK else GREEN
        into.addView(Line(context, points.map { it.close }, color).apply {
            contentDescription = "$symbol ${MarketData.CHART_DAYS} days $change"
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height))
        into.addView(Ui.mono(context).apply {
            text = "low ${MarketData.showPrice(summary.low)} · high ${MarketData.showPrice(summary.high)} · last ${MarketData.showPrice(summary.last)}"
        })
    }

    private class Line(context: Context, private val closes: List<Double>, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * context.resources.displayMetrics.density
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val low = closes.min()
            val span = (closes.max() - low).takeIf { it > 0 } ?: 1.0
            val inset = paint.strokeWidth
            val h = height - 2 * inset
            val path = Path()
            closes.forEachIndexed { index, close ->
                val x = width * index.toFloat() / (closes.size - 1)
                val y = inset + (h * (1 - (close - low) / span)).toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
        }
    }
}
