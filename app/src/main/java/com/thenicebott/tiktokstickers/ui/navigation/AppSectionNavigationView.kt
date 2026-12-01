package com.thenicebott.tiktokstickers.ui.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.button.MaterialButton
import com.thenicebott.tiktokstickers.R

enum class AppSection(val label: String, val iconRes: Int) {
    IMPORT("Buscar", R.drawable.ic_nav_import),
    LIBRARY("Biblioteca", R.drawable.ic_nav_library),
    PACKS("Paquetes", R.drawable.ic_nav_packs)
}

/** Shared compact bottom navigation on phones and navigation rail on tablets. */
class AppSectionNavigationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private var currentSection = AppSection.IMPORT
    private var sectionListener: ((AppSection) -> Unit)? = null
    private val sectionButtons = linkedMapOf<AppSection, MaterialButton>()

    val usesRail: Boolean
        get() = resources.configuration.smallestScreenWidthDp >= TABLET_WIDTH_DP

    init {
        gravity = Gravity.CENTER
        setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        orientation = if (usesRail) VERTICAL else HORIZONTAL
        render()
    }

    fun setCurrentSection(section: AppSection) {
        currentSection = section
        render()
    }

    fun setOnSectionSelectedListener(listener: (AppSection) -> Unit) {
        sectionListener = listener
        render()
    }

    private fun render() {
        removeAllViews()
        sectionButtons.clear()
        orientation = if (usesRail) VERTICAL else HORIZONTAL
        val spacing = resources.getDimensionPixelSize(R.dimen.space_1)
        val touchTarget = resources.getDimensionPixelSize(R.dimen.min_touch_target)
        val railWidth = resources.getDimensionPixelSize(R.dimen.navigation_rail_width)
        val itemHeight = resources.getDimensionPixelSize(R.dimen.navigation_item_height)
        val inset = resources.getDimensionPixelSize(R.dimen.space_1)
        setPadding(inset, spacing, inset, spacing)

        AppSection.entries.forEach { section ->
            val selected = section == currentSection
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = section.label
                isAllCaps = false
                setPadding(0, 0, 0, 0)
                if (usesRail) {
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
                    maxLines = 1
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                icon = AppCompatResources.getDrawable(context, section.iconRes)
                if (usesRail) iconSize = resources.getDimensionPixelSize(R.dimen.space_5)
                iconTint = ColorStateList.valueOf(resolveColor(
                    if (selected) com.google.android.material.R.attr.colorOnSecondaryContainer
                    else com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                iconPadding = spacing
                iconGravity = if (usesRail) MaterialButton.ICON_GRAVITY_TOP else MaterialButton.ICON_GRAVITY_TEXT_START
                minHeight = touchTarget
                minimumHeight = touchTarget
                minWidth = touchTarget
                contentDescription = if (selected) "${section.label}, sección actual" else section.label
                setTextColor(resolveColor(
                    if (selected) com.google.android.material.R.attr.colorOnSecondaryContainer
                    else com.google.android.material.R.attr.colorOnSurfaceVariant
                ))
                backgroundTintList = ColorStateList.valueOf(resolveColor(
                    if (selected) com.google.android.material.R.attr.colorSecondaryContainer
                    else com.google.android.material.R.attr.colorSurface
                ))
                strokeWidth = if (selected) 0 else resources.getDimensionPixelSize(R.dimen.navigation_outline_width)
                strokeColor = ColorStateList.valueOf(resolveColor(com.google.android.material.R.attr.colorOutlineVariant))
                cornerRadius = resources.getDimensionPixelSize(R.dimen.card_corner_radius)
                setOnClickListener { if (section != currentSection) sectionListener?.invoke(section) }
            }
            val params = if (usesRail) {
                LayoutParams(railWidth, itemHeight).apply { bottomMargin = spacing }
            } else {
                LayoutParams(0, itemHeight, 1f).apply { marginStart = spacing; marginEnd = spacing }
            }
            button.layoutParams = params
            addView(button)
            sectionButtons[section] = button
        }
        layoutParams?.let { params ->
            if (usesRail) {
                params.width = railWidth
                params.height = ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                params.height = itemHeight + 2 * spacing
            }
            layoutParams = params
        }
    }

    private fun resolveColor(attribute: Int): Int {
        val value = android.util.TypedValue()
        context.theme.resolveAttribute(attribute, value, true)
        return if (value.resourceId != 0) resources.getColor(value.resourceId, context.theme) else value.data
    }

    companion object {
        private const val TABLET_WIDTH_DP = 600
    }
}
