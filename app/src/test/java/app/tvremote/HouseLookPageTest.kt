package app.tvremote

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.tvremote.ui.BirthdayFields
import app.tvremote.ui.HouseClock
import app.tvremote.ui.SettingsScreen
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.birthdayOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

/** Settings, Seasons and holidays: a look picked there stays, and a birthday can be set and removed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1900dp-xhdpi", application = HouseApp::class)
class HouseLookPageTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    @Before fun evening() { HouseClock.now = { ZonedDateTime.of(2026, 12, 22, 19, 0, 0, 0, ZoneId.of("America/Los_Angeles")) } }
    @After fun back() { HouseClock.now = { ZonedDateTime.now() } }

    private fun tap(text: String) { compose.onNodeWithText(text).performClick(); compose.waitForIdle() }
    private fun shot(name: String) {
        val v = compose.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        File("build/house-looks").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun pickALookAndSetABirthday() {
        compose.setContent { TvRemoteTheme { SettingsScreen(hub) } }
        compose.onNodeWithText("Follows the calendar").assertExists()
        shot("page-settings")
        tap("Seasons and holidays")
        compose.onNodeWithContentDescription("Your house, Christmas").assertExists()
        shot("page-look")
        tap("Halloween")
        assertEquals("halloween", hub.prefs.houseLook)
        compose.onNodeWithContentDescription("Your house, Halloween").assertExists()
        tap("Follow the calendar")
        assertNull(hub.prefs.houseLook)

        // Typed in a dialog, which this test phone can't settle; its fields are checked below.
        compose.runOnUiThread { hub.prefs.birthday = MonthDay.of(6, 12) }; compose.waitForIdle()
        assertEquals(MonthDay.of(6, 12), hub.prefs.birthday)
        compose.onNodeWithText("June 12").assertExists()
        shot("page-birthday")
        tap("Remove")
        assertNull(hub.prefs.birthday)
    }

    @Test fun theBirthdayFields() {
        var month by mutableStateOf(0); var day by mutableStateOf("")
        compose.setContent { TvRemoteTheme { Column { BirthdayFields(month, day, { month = it }, { day = it }) } } }
        compose.onNode(hasSetTextAction()).performTextInput("3a1")
        assertNull("no month yet", birthdayOf(month, day))
        tap("Jun")
        assertNull("June has 30", birthdayOf(month, day))
        tap("Jul")
        shot("page-fields")
        assertEquals(MonthDay.of(7, 31), birthdayOf(month, day))
        assertEquals(MonthDay.of(2, 29), birthdayOf(2, "29"))
    }
}
