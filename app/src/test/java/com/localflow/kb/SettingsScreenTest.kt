package com.localflow.kb

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.*
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.localflow.ui.KeyboardSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsScreenTest {
    @get:Rule val rule = createComposeRule()

    private var hostView: android.view.View? = null

    private fun shot(name: String) {
        val v = hostView!!.rootView
        val bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        val f = File("build/screenshots/$name.png"); f.parentFile!!.mkdirs()
        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun keyboardTabRendersAndSectionsOpen() {
        var cfg by mutableStateOf(KbConfig())
        rule.setContent { hostView = androidx.compose.ui.platform.LocalView.current; MaterialTheme { Surface { KeyboardSettings(cfg) { cfg = it } } } }
        rule.waitForIdle()
        shot("settings_top")
        for (title in listOf("Size & shape", "Glide typing", "Space bar cursor", "Feel")) {
            rule.onNodeWithText(title).performScrollTo().performClick()
        }
        rule.onNodeWithText("Customise every colour", substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        shot("settings_open")
        // toggling a theme chip and a switch must flow back into the config
        rule.onNodeWithText("Graphite").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        org.junit.Assert.assertEquals("graphite", cfg.themeName)
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Glide typing", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextSafe(t: String): Boolean =
    this.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
