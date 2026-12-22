package app.tvremote

import android.os.Looper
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
 */
class UiThreadRule : ExternalResource() {
    override fun before() {
        val main = AndroidUiDispatcher.Main[ContinuationInterceptor] as CoroutineDispatcher
        shadowOf(Looper.getMainLooper()).idle()
        for (flag in listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")) {
            main.javaClass.getDeclaredField(flag).apply { isAccessible = true }.setBoolean(main, false)
        }
        // Anything at all makes it post again, and it then runs what was left waiting too.
        main.dispatch(EmptyCoroutineContext, Runnable { })
        shadowOf(Looper.getMainLooper()).idle()
    }
}
