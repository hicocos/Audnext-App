package com.audnext.reader

import com.audnext.reader.feature.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PlayerMotionTest {
    @Test
    fun rejectsTapNoiseAndHonorsReversals() {
        assertFalse(commitPlayerPull(6f, 1500f, 760f))
        assertFalse(commitPlayerPull(30f, 20f, 760f))
        assertTrue(commitPlayerPull(31f, 970f, 760f))
        assertTrue(commitPlayerPull(86f, 10f, 760f))
        assertFalse(commitPlayerPull(86f, -900f, 760f))
        assertTrue(commitPlayerPull(325f, -800f, 760f))
    }

    @Test
    fun gesturesAreReachableOnSmallAndTallScreens() {
        assertEquals(220f, pullTravel(280f), .001f)
        assertEquals(485f, pullTravel(1400f), .001f)
        assertTrue(commitPlayerPull(49f, 0f, 240f))
        assertTrue(commitPlayerPull(100f, 0f, 1650f))
        assertFalse(commitPlayerPull(44f, 0f, 260f))
    }

    @Test
    fun aPullOnlySavesTheFinalState() = runTest {
        val saved = mutableListOf<Boolean>()
        val motion = PlayerMotion(this, false) { saved += it }
        motion.viewportHeight = 768f
        motion.begin()
        motion.drag(up = true, distanceDp = 215f)
        assertEquals(.5f, motion.amount, .01f)
        assertFalse(motion.expanded)
        assertTrue(motion.visible)
        assertTrue(saved.isEmpty())
        motion.drag(true, 0f)
        motion.cancel()
        assertFalse(motion.visible)
        assertTrue(saved.isEmpty())
        motion.begin()
        motion.drag(true, 1250f)
        motion.finish(true, 1250f, 0f)
        motion.show()
        assertEquals(listOf(true), saved)
        assertTrue(motion.expanded)
        assertEquals(1f, motion.amount, .0001f)
        motion.begin()
        motion.drag(false, 980f)
        motion.finish(false, 980f, 0f)
        assertEquals(listOf(true, false), saved)
        assertFalse(motion.visible)
    }

    @Test
    fun reducedMotionAndRestoredPlayerStillCloseExactlyOnce() = runTest {
        val saved = mutableListOf<Boolean>()
        val motion = PlayerMotion(this, true) { saved += it }
        motion.animated = false
        motion.begin()
        motion.backProgress(.85f)
        assertEquals(1f, motion.amount, .001f)
        motion.cancel()
        assertTrue(motion.expanded)
        assertTrue(saved.isEmpty())
        motion.close()
        motion.close()
        assertEquals(listOf(false), saved)
        assertFalse(motion.visible)
        motion.show()
        assertTrue(motion.visible)
        assertEquals(1f, motion.amount, .001f)
        assertEquals(listOf(false, true), saved)
    }

    @Test
    fun readoutStaysInBoundsEvenAtLargeFontSize() {
        assertEquals(0, seekLabelX(310, 96, 28, -.3f))
        assertEquals(107, seekLabelX(310, 96, 28, .5f))
        assertEquals(214, seekLabelX(310, 96, 28, 1.4f))
        assertEquals(0, seekLabelX(94, 105, 28, .88f))
        var previous = -1
        for (percent in 0..100) {
            val x = seekLabelX(336, 123, 28, percent / 100f)
            assertTrue(x in previous..213)
            previous = x
        }
    }

    @Test
    fun liftAndFadeNeverOvershoot() {
        assertEquals(0f, glide(.3f, .8f, -1f), .001f)
        assertEquals(.5f, glide(.3f, .8f, .55f), .001f)
        assertEquals(1f, glide(.3f, .8f, 1f), .001f)
        assertEquals(1f, glide(.3f, .8f, 3f), .001f)
    }
}
