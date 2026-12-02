package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-xxhdpi")
class EditorIconsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editorActionIcons() {
        val actions = listOf("volume", "filter", "adjust", "transform", "opacity", "reverse", "freeze", "mask", "duplicate", "record", "extract")
        compose.setContent {
            Column(Modifier.fillMaxSize().background(Color(0xff15171b)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                actions.forEach { action ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CapCutIcons.EditorActionIcon(action)
                        Text(action, color = Color.White)
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/CONCAT_editor_action_icons.png")
    }
}
