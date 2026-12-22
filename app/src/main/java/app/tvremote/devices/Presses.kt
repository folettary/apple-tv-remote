package app.tvremote.devices

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext

/**
 * Ties what a key sends to the key itself, whatever device it goes to: anything [DeviceHub.act]
 * starts [during] a press tells that press if the TV never got it (it couldn't be reached, or it's
 * asleep and the key wouldn't wake it), so the key can say so where you pressed.
 */
object Presses {
    class Press(private val onMiss: () -> Unit) : AbstractCoroutineContextElement(Press) {
        fun missed() = onMiss()
        companion object Key : CoroutineContext.Key<Press>
    }

    /** The press being handled right now. Only the main thread presses keys. */
    internal var current: Press? = null
        private set

    fun during(onMiss: () -> Unit, action: () -> Unit) {
        val before = current
        current = Press(onMiss)
        try { action() } finally { current = before }
    }

    /** From inside work a key started: it won't get there. */
    internal suspend fun missed() { currentCoroutineContext()[Press]?.missed() }
}
