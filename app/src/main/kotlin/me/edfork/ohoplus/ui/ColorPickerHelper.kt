package me.edfork.ohoplus.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/**
 * Reusable ARGB color picker dialog with curated preset swatches and OneUI 8 A/R/G/B sliders.
 */
object ColorPickerHelper {

    private val PRESET_SWATCHES = intArrayOf(
        0xCC2C2C2C.toInt(),
        0xE6121212.toInt(),
        0xCC1A73E8.toInt(),
        0xCC1E8E3E.toInt(),
        0xCCF9AB00.toInt(),
        0xCCD93025.toInt(),
        0xCC9334E6.toInt(),
        0xCC00897B.toInt(),
        0x55808080,
        0xCCCFD8DC.toInt(),
        0xFFFFFFFF.toInt(),
        0x00000000,
    )

    fun showColorPickerDialog(
        context: Context,
        title: String,
        initialArgb: Int,
        onPicked: (Int) -> Unit,
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        var alpha = Color.alpha(initialArgb)
        var red = Color.red(initialArgb)
        var green = Color.green(initialArgb)
        var blue = Color.blue(initialArgb)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }

        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), dp(10))
        }

        val previewBox = View(context).apply {
            background = swatchDrawable(initialArgb, dp(14), strokeColor = 0x55808080)
        }
        val hexTv = TextView(context).apply {
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), 0, 0, 0)
            text = formatHex(initialArgb)
        }
        previewRow.addView(previewBox, LinearLayout.LayoutParams(dp(56), dp(36)))
        previewRow.addView(hexTv)
        root.addView(previewRow)

        val alphaSlider = OneUiSliderView(context)
        val redSlider = OneUiSliderView(context)
        val greenSlider = OneUiSliderView(context)
        val blueSlider = OneUiSliderView(context)

        fun refreshPreview() {
            val cur = Color.argb(alpha, red, green, blue)
            previewBox.background = swatchDrawable(cur, dp(14), strokeColor = 0x55808080)
            hexTv.text = formatHex(cur)
        }

        fun bindSliders() {
            alphaSlider.configure("不透明度", 0, 255, alpha) {
                alpha = it
                refreshPreview()
            }
            redSlider.configure("红 (R)", 0, 255, red) {
                red = it
                refreshPreview()
            }
            greenSlider.configure("绿 (G)", 0, 255, green) {
                green = it
                refreshPreview()
            }
            blueSlider.configure("蓝 (B)", 0, 255, blue) {
                blue = it
                refreshPreview()
            }
        }

        // Swatch grid: 2 rows of 6
        for (rowSwatches in PRESET_SWATCHES.toList().chunked(6)) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(4))
            }
            for ((idx, swatchColor) in rowSwatches.withIndex()) {
                val swatch = View(context).apply {
                    background = swatchDrawable(swatchColor, dp(17), strokeColor = 0x66808080)
                    setOnClickListener {
                        alpha = Color.alpha(swatchColor)
                        red = Color.red(swatchColor)
                        green = Color.green(swatchColor)
                        blue = Color.blue(swatchColor)
                        bindSliders()
                        refreshPreview()
                    }
                }
                row.addView(
                    swatch,
                    LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        if (idx > 0) marginStart = dp(8)
                    },
                )
            }
            root.addView(row)
        }

        bindSliders()
        root.addView(alphaSlider)
        root.addView(redSlider)
        root.addView(greenSlider)
        root.addView(blueSlider)

        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("应用") { _, _ ->
                onPicked(Color.argb(alpha, red, green, blue))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun formatHex(argb: Int): String = String.format("#%08X", argb)

    private fun swatchDrawable(color: Int, cornerPx: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerPx.toFloat()
            setColor(color)
            setStroke(2, strokeColor)
        }
}
