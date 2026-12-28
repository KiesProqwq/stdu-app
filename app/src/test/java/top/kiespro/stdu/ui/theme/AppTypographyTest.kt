package top.kiespro.stdu.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.lerp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTypographyTest {
    @Test
    fun bodyLargeUsesSpLineHeightAndInterpolatesSafely() {
        val defaultTypography = Typography()
        val bodyLarge = AppTypography.bodyLarge
        assertTrue(bodyLarge.lineHeight.isSp)
        assertEquals(23.sp, bodyLarge.lineHeight)
        assertEquals(0.sp, bodyLarge.letterSpacing)

        val candidates = listOf(
            AppTypography.titleLarge,
            AppTypography.titleMedium,
            AppTypography.titleSmall,
            AppTypography.bodyMedium,
            AppTypography.bodySmall,
            AppTypography.labelMedium,
            AppTypography.labelSmall,
            defaultTypography.bodyLarge,
            defaultTypography.bodyMedium,
            defaultTypography.bodySmall,
            defaultTypography.labelLarge,
            defaultTypography.labelMedium,
            defaultTypography.labelSmall,
            defaultTypography.titleMedium,
        )
        for (other in candidates) {
            val mid = lerp(bodyLarge, other, 0.5f)
            assertTrue(mid.lineHeight.isSp)
        }
    }

    @Test
    fun explicitGridLineHeightStillTakesPrecedence() {
        val cell = AppTypography.bodyLarge.merge(TextStyle(fontSize = 11.sp, lineHeight = 14.sp))
        assertEquals(14.sp, cell.lineHeight)
    }
}
