package app.tvremote

import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A frame lost between two tests must not stop the next test's screen from opening. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UiThreadRuleTest {
    @get:Rule(order = -1) val lostFrame = object : ExternalResource() {
        override fun before() = frameScheduled.setBoolean(Choreographer.getInstance(), true)
    }
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theScreenOpensAfterALostFrame() {
        assertTrue(compose.activity.window.decorView.isAttachedToWindow)
    }
}
