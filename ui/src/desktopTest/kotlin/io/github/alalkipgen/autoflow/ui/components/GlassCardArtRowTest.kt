package io.github.alalkipgen.autoflow.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test

/**
 * Home's Continue row on the computer: cards of one height in a row that asks for intrinsic sizes, each drawing its
 * project's frame as card art. Measuring the art for an intrinsic size used to ask for an infinite height and crashed
 * Home ("Can't represent a width of 0 and height of 2147483647") once any project had a frame.
 */
@OptIn(ExperimentalTestApi::class)
class GlassCardArtRowTest {
    @Test fun cardsWithArtLayOutInARowOfEqualHeights() = runDesktopComposeUiTest(width = 900, height = 400) {
        val frame = ImageBitmap(240, 135)
        setContent {
            Row(Modifier.height(IntrinsicSize.Min)) {
                listOf(120, 80).forEachIndexed { i, tall ->
                    Box(Modifier.width(200.dp).fillMaxHeight()) {
                        GlassCard(Modifier.matchParentSize().testTag("card-$i"), onClick = {}, thumbnail = frame) {}
                        Column { Spacer(Modifier.height(tall.dp)) }
                    }
                }
            }
        }
        onNodeWithTag("card-0").assertHeightIsEqualTo(120.dp)
        onNodeWithTag("card-1").assertHeightIsEqualTo(120.dp)
    }
}
