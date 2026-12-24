package app.tvremote

import android.os.Looper
import android.view.Choreographer
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * Starts each Compose test with a working UI thread queue. Compose keeps one dispatcher for the
 * whole test run, and it posts itself a message whenever some state changes. When a test ends with
 * that message still waiting, Robolectric throws the message away, but the dispatcher goes on
 * believing it's coming and never posts again. Every later test then fails with "Compose did not
 * get idle in 60 SECONDS". A phone never empties its main thread's queue, so only tests need this.
 *
 * Android's own frame scheduler can be left the same way. Between tests Robolectric clears the scheduler
 * first and the queue after it, so a background thread still running from the last test can ask for a
 * frame in between and have its message thrown away. The next screen is then never laid out, and opening
 * it fails with a NullPointerException in ActivityController.windowFocusChanged.
 *
 * It's also an ordinary day in every test, whatever the date, so no holiday changes what's on
 * Discover (or on the house). A test about one sets [app.tvremote.ui.HouseClock] itself.
 */
class UiThreadRule : ExternalResource() {
    override fun before() {
        app.tvremote.ui.HouseClock.now = { java.time.LocalDate.of(2026, 9, 15).atTime(13, 0).atZone(java.time.ZoneId.systemDefault()) }
        val main = AndroidUiDispatcher.Main[ContinuationInterceptor] as CoroutineDispatcher
        shadowOf(Looper.getMainLooper()).idle()
        for (flag in listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")) {
            main.javaClass.getDeclaredField(flag).apply { isAccessible = true }.setBoolean(main, false)
        }
        // Everything waiting has run by now, so a frame that's still "on its way" was lost.
        frameScheduled.setBoolean(Choreographer.getInstance(), false)
        // Anything at all makes it post again, and it then runs what was left waiting too.
        main.dispatch(EmptyCoroutineContext, Runnable { })
        shadowOf(Looper.getMainLooper()).idle()
    }
}

/** Whether Android's frame scheduler believes a frame is on its way. */
internal val frameScheduled = Choreographer::class.java.getDeclaredField("mFrameScheduled").apply { isAccessible = true }
