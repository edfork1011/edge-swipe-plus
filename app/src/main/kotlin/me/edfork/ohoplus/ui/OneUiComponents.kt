package me.edfork.ohoplus.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import me.edfork.ohoplus.R

/**
 * DayNight-adaptive OneUI 8 design tokens.
 */
class OneUiPalette(context: Context) {
    val isDark: Boolean = (context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    val pageBg: Int = if (isDark) 0xFF010101.toInt() else 0xFFF2F3F7.toInt()
    val cardBg: Int = if (isDark) 0xFF1C1D22.toInt() else 0xFFFFFFFF.toInt()
    val cardBorder: Int = if (isDark) 0x16FFFFFF else 0x0A000000
    val masterActiveBg: Int = if (isDark) 0xFF152946.toInt() else 0xFFE3EEFF.toInt()
    val masterInactiveBg: Int = if (isDark) 0xFF22242B.toInt() else 0xFFE7E9EF.toInt()
    val accent: Int = if (isDark) 0xFF4A9EFF.toInt() else 0xFF0369E8.toInt()
    val accentSoft: Int = if (isDark) 0x2B4A9EFF else 0x160369E8
    val selectedRowBg: Int = if (isDark) 0x244A9EFF else 0x120369E8
    val textPrimary: Int = if (isDark) 0xFFF5F6F8.toInt() else 0xFF111318.toInt()
    val textSecondary: Int = if (isDark) 0xFF9AA3B2.toInt() else 0xFF6B7280.toInt()
    val divider: Int = if (isDark) 0x1EFFFFFF else 0x14000000
    val sliderTrackInactive: Int = if (isDark) 0xFF363A44.toInt() else 0xFFDCE0E8.toInt()
    val segmentBg: Int = if (isDark) 0xFF252830.toInt() else 0xFFE6E8EF.toInt()
    val pillSecondaryBg: Int = if (isDark) 0xFF2B2F3A.toInt() else 0xFFDCE7FA.toInt()
    val pillSecondaryText: Int = if (isDark) 0xFFE5ECFF.toInt() else 0xFF0357C4.toInt()
    val success: Int = if (isDark) 0xFF81C995.toInt() else 0xFF137333.toInt()
    val successBg: Int = if (isDark) 0x2634A853 else 0x1A1E8E3E
    val danger: Int = if (isDark) 0xFFF28B82.toInt() else 0xFFD93025.toInt()
    val dangerBg: Int = if (isDark) 0x29F28B82 else 0x18D93025
    val disabledAlpha: Float = 0.42f
}

/**
 * Reusable OneUI 8 grouped rounded cards, inset dividers, split switch rows,
 * badge list rows, segmented selectors, and capsule action buttons.
 */
class ListRowHandle(
    val root: LinearLayout,
    val titleView: TextView,
    val subtitleView: TextView?,
    private val context: Context,
    private val clickable: Boolean,
) {
    fun setSelectedState(selected: Boolean) {
        OneUiComponents.applyRowBackground(context, root, selected = selected, clickable = clickable)
    }
}

class SwitchRowHandle(
    val container: LinearLayout,
    val leftClickArea: LinearLayout,
    val titleView: TextView,
    val subtitleView: TextView?,
    val trailingDotView: View?,
    val switchView: SwitchCompat,
    private val context: Context,
) {
    fun setSelectedState(selected: Boolean) {
        OneUiComponents.applyRowBackground(context, container, selected = selected, clickable = false)
    }

    fun updateTrailingColorDot(argb: Int) {
        trailingDotView?.let { OneUiComponents.styleColorDotView(context, it, argb) }
    }
}

object OneUiComponents {

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun roundedBg(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(color)
            if (strokeColor != 0 && strokePx > 0) {
                setStroke(strokePx, strokeColor)
            }
        }

    fun addSectionLabel(context: Context, parent: LinearLayout, title: String) {
        val p = OneUiPalette(context)
        val tv = TextView(context).apply {
            text = title
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(p.textSecondary)
            setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 6))
        }
        parent.addView(tv)
    }

    fun createCard(context: Context, parent: LinearLayout, topMarginDp: Int = 6): LinearLayout {
        val p = OneUiPalette(context)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            background = roundedBg(
                color = p.cardBg,
                radiusPx = dp(context, 24).toFloat(),
                strokeColor = p.cardBorder,
                strokePx = 1,
            )
        }
        parent.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, topMarginDp)
                bottomMargin = dp(context, 6)
            },
        )
        return card
    }

    fun addInsetDivider(context: Context, card: LinearLayout, marginHorizDp: Int = 20) {
        val p = OneUiPalette(context)
        val div = View(context).apply {
            setBackgroundColor(p.divider)
        }
        card.addView(
            div,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = dp(context, marginHorizDp)
                marginEnd = dp(context, marginHorizDp)
            },
        )
    }

    fun addListRow(
        context: Context,
        card: LinearLayout,
        title: String,
        subtitle: String? = null,
        subtitleAccent: Boolean = false,
        titleColorOverride: Int? = null,
        leadingBadgeText: String? = null,
        leadingColorDot: Int? = null,
        trailingColorDot: Int? = null,
        showChevron: Boolean = true,
        selected: Boolean = false,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): ListRowHandle {
        val p = OneUiPalette(context)
        val rowClickable = enabled && onClick != null
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 20), dp(context, 14), dp(context, 18), dp(context, 14))
            alpha = if (enabled) 1f else p.disabledAlpha
            isEnabled = enabled
            isClickable = rowClickable
            isFocusable = rowClickable
            applyRowBackground(context, this, selected = selected, clickable = rowClickable)
            if (rowClickable) {
                setOnClickListener { onClick?.invoke() }
            }
        }

        if (leadingColorDot != null) {
            row.addView(
                createColorDotView(context, leadingColorDot),
                LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)).apply {
                    marginEnd = dp(context, 14)
                },
            )
        } else if (leadingBadgeText != null) {
            val badge = TextView(context).apply {
                text = leadingBadgeText
                textSize = 15f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (enabled) p.accent else p.textSecondary)
                background = roundedBg(p.accentSoft, dp(context, 16).toFloat())
            }
            row.addView(
                badge,
                LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
                    marginEnd = dp(context, 14)
                },
            )
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(context).apply {
            text = title
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(titleColorOverride ?: p.textPrimary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleTv)

        val subTv = if (!subtitle.isNullOrBlank()) {
            TextView(context).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(if (subtitleAccent && enabled) p.accent else p.textSecondary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 2), 0, 0)
            }.also { textCol.addView(it) }
        } else {
            null
        }
        row.addView(textCol)

        if (trailingColorDot != null) {
            row.addView(
                createColorDotView(context, trailingColorDot),
                LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                    marginStart = dp(context, 10)
                },
            )
        }

        if (showChevron) {
            val chevron = ImageView(context).apply {
                setImageResource(R.drawable.ic_oneui_chevron_right)
                setColorFilter(p.textSecondary)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            row.addView(
                chevron,
                LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                    marginStart = dp(context, 8)
                },
            )
        }

        card.addView(row)
        return ListRowHandle(
            root = row,
            titleView = titleTv,
            subtitleView = subTv,
            context = context,
            clickable = rowClickable,
        )
    }

    fun addSwitchListRow(
        context: Context,
        card: LinearLayout,
        title: String,
        subtitle: String? = null,
        initialChecked: Boolean,
        leadingBadgeText: String? = null,
        trailingColorDot: Int? = null,
        selected: Boolean = false,
        onRowClick: (() -> Unit)? = null,
        onToggle: (Boolean) -> Unit,
    ): SwitchRowHandle {
        val p = OneUiPalette(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            applyRowBackground(context, this, selected = selected, clickable = false)
        }

        val leftClickArea = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 20), dp(context, 14), dp(context, 10), dp(context, 14))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
            applyRowBackground(context, this, selected = false, clickable = true)
        }

        if (leadingBadgeText != null) {
            val badge = TextView(context).apply {
                text = leadingBadgeText
                textSize = 14f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(p.accent)
                background = roundedBg(p.accentSoft, dp(context, 15).toFloat())
            }
            leftClickArea.addView(
                badge,
                LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)).apply {
                    marginEnd = dp(context, 12)
                },
            )
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(context).apply {
            text = title
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        textCol.addView(titleTv)
        val subTv = if (!subtitle.isNullOrBlank()) {
            TextView(context).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(p.textSecondary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 2), 0, 0)
            }.also { textCol.addView(it) }
        } else {
            null
        }
        leftClickArea.addView(textCol)

        val dotView = if (trailingColorDot != null) {
            createColorDotView(context, trailingColorDot).also { view ->
                leftClickArea.addView(
                    view,
                    LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)).apply {
                        marginStart = dp(context, 10)
                    },
                )
            }
        } else {
            null
        }

        container.addView(leftClickArea)

        if (onRowClick != null) {
            val vertSep = View(context).apply {
                setBackgroundColor(p.divider)
            }
            container.addView(
                vertSep,
                LinearLayout.LayoutParams(1, dp(context, 24)).apply {
                    marginEnd = dp(context, 6)
                },
            )
        }

        val sw = SwitchCompat(context).apply {
            isChecked = initialChecked
            setPadding(dp(context, 6), dp(context, 8), dp(context, 18), dp(context, 8))
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        container.addView(sw)

        if (onRowClick != null) {
            leftClickArea.setOnClickListener { onRowClick() }
        } else {
            leftClickArea.setOnClickListener { sw.toggle() }
        }

        card.addView(container)
        return SwitchRowHandle(
            container = container,
            leftClickArea = leftClickArea,
            titleView = titleTv,
            subtitleView = subTv,
            trailingDotView = dotView,
            switchView = sw,
            context = context,
        )
    }

    fun addKeyValueRow(
        context: Context,
        card: LinearLayout,
        label: String,
        value: String,
        valueColor: Int? = null,
    ) {
        val p = OneUiPalette(context)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 12))
        }
        row.addView(
            TextView(context).apply {
                text = label
                textSize = 14f
                setTextColor(p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.42f)
            },
        )
        row.addView(
            TextView(context).apply {
                text = value
                textSize = 14f
                gravity = Gravity.END
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(valueColor ?: p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f)
            },
        )
        card.addView(row)
    }

    fun addSliderRow(
        context: Context,
        card: LinearLayout,
        title: String,
        min: Int,
        max: Int,
        initialValue: Int,
        minLabel: String = "",
        maxLabel: String = "",
        formatter: (Int) -> String = { it.toString() },
        onValueChanged: (Int) -> Unit,
    ): OneUiSliderView {
        val slider = OneUiSliderView(context).apply {
            configure(
                title = title,
                min = min,
                max = max,
                initialValue = initialValue,
                minLabel = minLabel,
                maxLabel = maxLabel,
                formatter = formatter,
                onValueChanged = onValueChanged,
            )
        }
        card.addView(slider)
        return slider
    }

    fun createSegmentedBar(
        context: Context,
        labels: List<String>,
        selectedIndex: Int,
        onSelected: (Int) -> Unit,
    ): LinearLayout {
        val p = OneUiPalette(context)
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            background = roundedBg(p.segmentBg, dp(context, 20).toFloat())
        }
        labels.forEachIndexed { idx, label ->
            val isSel = idx == selectedIndex
            val itemTv = TextView(context).apply {
                text = label
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(dp(context, 8), dp(context, 9), dp(context, 8), dp(context, 9))
                setTypeface(typeface, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isSel) p.textPrimary else p.textSecondary)
                if (isSel) {
                    background = roundedBg(p.cardBg, dp(context, 16).toFloat(), p.cardBorder, 1)
                }
                setOnClickListener {
                    if (!isSel) onSelected(idx)
                }
            }
            bar.addView(
                itemTv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        return bar
    }

    fun createPillButton(
        context: Context,
        label: String,
        primary: Boolean = true,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ): Button {
        val p = OneUiPalette(context)
        val bgColor = when {
            destructive -> p.dangerBg
            primary -> p.accent
            else -> p.pillSecondaryBg
        }
        val fgColor = when {
            destructive -> p.danger
            primary -> Color.WHITE
            else -> p.pillSecondaryText
        }
        return Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fgColor)
            stateListAnimator = null
            minimumHeight = 0
            minHeight = dp(context, 42)
            setPadding(dp(context, 18), dp(context, 8), dp(context, 18), dp(context, 8))
            background = roundedBg(bgColor, dp(context, 21).toFloat())
            setOnClickListener { onClick() }
        }
    }

    fun styleColorDotView(context: Context, view: View, argb: Int) {
        val visibleColor = if (Color.alpha(argb) < 28) 0x33808080 else argb
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(visibleColor)
            setStroke(dp(context, 1), 0x44808080)
        }
    }

    fun createColorDotView(context: Context, argb: Int): View = View(context).apply {
        styleColorDotView(context, this, argb)
    }

    fun applyRowBackground(context: Context, view: View, selected: Boolean, clickable: Boolean) {
        val p = OneUiPalette(context)
        view.setBackgroundColor(if (selected) p.selectedRowBg else Color.TRANSPARENT)
        if (clickable) {
            val outValue = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                view.foreground = context.getDrawable(outValue.resourceId)
            }
        } else {
            view.foreground = null
        }
    }
}
