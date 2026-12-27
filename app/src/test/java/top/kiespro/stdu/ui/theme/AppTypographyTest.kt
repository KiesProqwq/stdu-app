package top.kiespro.stdu.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTypographyTest {
    @Test
    fun inheritedLineHeightScalesWithCaptionSize() {
        for (size in listOf(11, 12, 13, 14, 16)) {
            val style = AppTypography.bodyLarge.merge(TextStyle(fontSize = size.sp))
            assertTrue(style.lineHeight.isEm)
            assertTrue(style.lineHeight.value in 1.3f..1.5f)
            assertEquals(0.sp, style.letterSpacing)
        }
    }

    @Test
    fun explicitGridLineHeightStillTakesPrecedence() {
        val cell = AppTypography.bodyLarge.merge(TextStyle(fontSize = 11.sp, lineHeight = 14.sp))
        assertEquals(14.sp, cell.lineHeight)
    }
}
