package io.github.chestds.launcher

import com.movtery.zalithlauncher.R

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/** Colours and type from the approved launcher mockups (teal on dark). */
object Ds {
    val Ground = Color(0xFF0A0F11)
    val Panel = Color(0xFF111A1D)
    val Panel2 = Color(0xFF162024)
    val Raised = Color(0xFF1D2A2F)
    val Line = Color(0xFF26343A)
    val Line2 = Color(0xFF33464D)
    val Text = Color(0xFFE8F1F0)
    val Soft = Color(0xFFC5D6D4)
    val Muted = Color(0xFF9DB3B1)
    val Accent = Color(0xFF35C9BE)
    val OnAccent = Color(0xFF062022)
    val Amber = Color(0xFFF2B34A)

    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun grotesk(w: Int) = Font(R.font.space_grotesk, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

    val Body = FontFamily(inter(400), inter(500), inter(600))
    val Display = FontFamily(grotesk(500), grotesk(700))
}
