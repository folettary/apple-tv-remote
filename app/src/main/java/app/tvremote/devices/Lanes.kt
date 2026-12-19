package app.tvremote.devices

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Marks work nobody is looking at yet: My List's re-check, episode alerts, warming titles ahead
 * of a tap. It queues in its own lane for TMDB and TVmaze, so a page you open never waits behind it.
 */
object BackgroundWork : AbstractCoroutineContextElement(BackgroundWork.Key) {
    object Key : CoroutineContext.Key<BackgroundWork>
}

/** True inside [BackgroundWork]. */
suspend fun inBackground(): Boolean = currentCoroutineContext()[BackgroundWork.Key] != null

/** The caller's lane, to carry into work started in another scope (shared in-flight answers). */
suspend fun laneOfCaller(): CoroutineContext = currentCoroutineContext()[BackgroundWork.Key] ?: EmptyCoroutineContext
