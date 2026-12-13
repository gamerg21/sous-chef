package com.georgevina.souschef

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp

@Composable
internal fun PageTitle(title: String, modifier: Modifier = Modifier) {
    BasicText(title, modifier.semantics { heading() }, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 32.sp, stepSize = 1.sp),
        style = MaterialTheme.typography.headlineLarge.copy(color = LocalContentColor.current,
            fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold))
}

// Like iOS TrailingDetailRow, keep a readable name column even when a long
// quantity or button needs the whole line. Measure each child only once.
@Composable
internal fun TrailingDetailRow(
    modifier: Modifier = Modifier,
    minimumLeadingWidth: Dp = 120.dp,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(modifier = modifier.fillMaxWidth(), content = {
        Box { leading() }
        Box { trailing() }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val detail = children[1].measure(loose)
        val trailingSpace = if (detail.width == 0) 0 else detail.width + 8.dp.roundToPx()
        val remaining = constraints.maxWidth - trailingSpace
        val stack = trailingSpace > 0 && remaining < (minimumLeadingWidth * fontScale.coerceAtLeast(1f)).roundToPx()
        val name = children[0].measure(if (stack) loose else loose.copy(maxWidth = remaining))
        val lineGap = 4.dp.roundToPx()
        val height = if (stack) name.height + lineGap + detail.height else maxOf(name.height, detail.height)
        layout(constraints.maxWidth, constraints.constrainHeight(height)) {
            if (stack) {
                name.placeRelative(0, 0)
                detail.placeRelative(0, name.height + lineGap)
            } else {
                name.placeRelative(0, (height - name.height) / 2)
                detail.placeRelative(constraints.maxWidth - detail.width, (height - detail.height) / 2)
            }
        }
    }
}

@Composable
internal fun largeText() = LocalDensity.current.fontScale >= 1.3f
