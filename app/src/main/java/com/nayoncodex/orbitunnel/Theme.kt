package com.nayoncodex.orbitunnel

import android.graphics.Color

/** Premium purple/cyan palette, dark + light. Set once in MainActivity.onCreate. */
data class Palette(
    val bgTop: String, val bgMid: String, val bgBottom: String,
    val card: String, val cardAlt: String, val cardSelected: String,
    val border: String, val borderStrong: String,
    val text: String, val soft: String, val soft2: String,
    val muted: String, val faint: String, val dim: String,
    val accent: String, val violet: String, val cyan: String,
    val pill: String, val nav: String, val disc: String,
    val gradA: String, val gradB: String, val logText: String,
    val dark: Boolean
) {
    val textColor: Int get() = Color.parseColor(text)
    val mutedColor: Int get() = Color.parseColor(muted)
}

object Pal {
    val DARK = Palette(
        bgTop = "#05081A", bgMid = "#0A1030", bgBottom = "#160A38",
        card = "#101736", cardAlt = "#16204E", cardSelected = "#182457",
        border = "#26306B", borderStrong = "#3A4AA8",
        text = "#FFFFFF", soft = "#DDE6FF", soft2 = "#C6D2F5",
        muted = "#9AA7D9", faint = "#66739F", dim = "#3D4A8F",
        accent = "#00E5C7", violet = "#9B6BFF", cyan = "#00F0FF",
        pill = "#0D1430", nav = "#080D26", disc = "#0A1030",
        gradA = "#0E2A3A", gradB = "#2A1260", logText = "#A9B8E8",
        dark = true
    )

    val LIGHT = Palette(
        bgTop = "#EEF2FF", bgMid = "#E4E9FF", bgBottom = "#F3E9FF",
        card = "#FFFFFF", cardAlt = "#E8EDFF", cardSelected = "#DCE6FF",
        border = "#C3CDF2", borderStrong = "#8FA3E8",
        text = "#131A3A", soft = "#2A3560", soft2 = "#3D4A7A",
        muted = "#5A6A9E", faint = "#8A97C4", dim = "#B9C4E8",
        accent = "#009E87", violet = "#7A4DFF", cyan = "#0090C8",
        pill = "#FFFFFF", nav = "#FFFFFF", disc = "#FFFFFF",
        gradA = "#D9F5EE", gradB = "#E7DCFF", logText = "#2A3560",
        dark = false
    )

    var current: Palette = DARK
    val bgTop get() = current.bgTop
    val bgMid get() = current.bgMid
    val bgBottom get() = current.bgBottom
    val card get() = current.card
    val cardAlt get() = current.cardAlt
    val cardSelected get() = current.cardSelected
    val border get() = current.border
    val borderStrong get() = current.borderStrong
    val text get() = current.text
    val soft get() = current.soft
    val soft2 get() = current.soft2
    val muted get() = current.muted
    val faint get() = current.faint
    val dim get() = current.dim
    val accent get() = current.accent
    val violet get() = current.violet
    val cyan get() = current.cyan
    val pill get() = current.pill
    val nav get() = current.nav
    val disc get() = current.disc
    val gradA get() = current.gradA
    val gradB get() = current.gradB
    val logText get() = current.logText
    val dark get() = current.dark



    fun apply(mode: String) {
        current = if (mode == "light") LIGHT else DARK
    }
}
