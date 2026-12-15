package app.tvremote.core.search

import org.junit.Assert.assertTrue
import org.junit.Test

/** TVmaze's background lane never starts more than its share of calls in a window. */
class PaceTest {
    @Test fun waitsForTheOldestToAgeOut() {
        val pace = TvMaze.Pace(2, 300L)
        val t0 = System.currentTimeMillis()
        pace.await(); pace.await()
        assertTrue("first two start at once", System.currentTimeMillis() - t0 < 150)
        pace.await()
        assertTrue("third waits for the window", System.currentTimeMillis() - t0 >= 280)
    }
}
