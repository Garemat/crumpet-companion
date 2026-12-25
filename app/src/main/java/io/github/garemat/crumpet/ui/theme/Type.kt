@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package io.github.garemat.crumpet.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.garemat.crumpet.R

// Variable fonts (minSdk 26). Licences are in assets/licences.
private fun family(font: Int, vararg weights: Int) = FontFamily(weights.map { w ->
    Font(font, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

val Gabarito = family(R.font.gabarito, 600, 700)          // headings
val Figtree = family(R.font.figtree, 400, 500, 600, 700)  // everything else

private fun heading(size: Int) =
    TextStyle(fontFamily = Gabarito, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = (size * 1.1f).sp)

private fun text(size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Figtree, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.4f).sp)

// Nothing smaller than 13: it's read at arm's length.
val CrumpetTypography = Typography(
    displayLarge = heading(36),
    displaySmall = heading(32),
    headlineMedium = heading(32),
    titleLarge = heading(22),
    titleMedium = text(16, FontWeight.SemiBold),
    bodyLarge = text(16),
    bodyMedium = text(15),
    labelLarge = text(15, FontWeight.SemiBold),
    labelMedium = text(13, FontWeight.SemiBold),
    labelSmall = text(13, FontWeight.SemiBold),
)
