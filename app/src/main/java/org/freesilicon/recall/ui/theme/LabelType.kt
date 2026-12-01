package org.freesilicon.recall.ui.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

enum class LabelRole { SECTION, CHIP, META, BUTTON }

private fun monoStyle(sizeSp: Float, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = sizeSp.sp,
    fontWeight = weight,
    letterSpacing = 0.sp,
)

private val LabelStyles = mapOf(
    LabelRole.SECTION to monoStyle(12f, FontWeight.SemiBold),
    LabelRole.CHIP to monoStyle(12.5f, FontWeight.Normal),
    LabelRole.META to monoStyle(11f, FontWeight.Normal),
    LabelRole.BUTTON to monoStyle(14f, FontWeight.Medium),
)

/**
 * Sentence-case system monospace label text (no uppercase tracking, no bundled fonts).
 */
@Composable
fun LabelText(
    text: String,
    role: LabelRole,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val roleStyle = LabelStyles.getValue(role)
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style.merge(roleStyle),
        maxLines = maxLines,
        overflow = overflow,
    )
}
