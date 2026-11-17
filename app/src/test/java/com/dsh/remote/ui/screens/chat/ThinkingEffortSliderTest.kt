package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ThinkingEffortSliderTest {

    @Test
    fun mapsFourStagesToSnapshotProgressAndPercentages() {
        val pcts = (0 until 4).map { (effortProgressForIndex(it, 4) * 100f).roundToInt() }
        assertEquals(listOf(0, 33, 67, 100), pcts)

        assertEquals(0f, effortProgressForIndex(0, 4), 1e-6f)
        assertEquals(1f, effortProgressForIndex(3, 4), 1e-6f)
        assertEquals(0f, effortProgressForIndex(0, 1), 1e-6f)
        assertEquals(1f, effortProgressForIndex(99, 4), 1e-6f)
    }

    @Test
    fun snapsDraggedProgressToNearestStage() {
        assertEquals(0, effortSnapIndexForProgress(-0.1f, 4))
        assertEquals(0, effortSnapIndexForProgress(0.15f, 4))
        assertEquals(1, effortSnapIndexForProgress(0.30f, 4))
        assertEquals(2, effortSnapIndexForProgress(0.65f, 4))
        assertEquals(3, effortSnapIndexForProgress(0.85f, 4))
        assertEquals(3, effortSnapIndexForProgress(1.2f, 4))
        assertEquals(0, effortSnapIndexForProgress(0.8f, 1))
    }

    @Test
    fun blendsFromBlueToPurpleBetween78And98Percent() {
        assertEquals(0f, stage4ColorBlend(0f, 4), 1e-6f)
        assertEquals(0f, stage4ColorBlend(0.67f, 4), 1e-6f)
        assertEquals(0f, stage4ColorBlend(0.75f, 5), 1e-6f)
        assertEquals(0.5f, stage4ColorBlend(0.88f, 4), 1e-4f)
        assertEquals(1f, stage4ColorBlend(0.98f, 4), 1e-6f)
        assertEquals(1f, stage4ColorBlend(1.0f, 4), 1e-6f)
        assertEquals(0f, stage4ColorBlend(1.0f, 1), 1e-6f)
    }

    @Test
    fun dampedApproachConvergesMonotonicallyWithoutOvershoot() {
        var cur = 0f
        val target = 2f / 3f
        repeat(60) {
            val next = dampedApproach(cur, target, dampRate = 10.5f, dt = 1f / 60f)
            assertTrue("Should approach target monotonically without overshoot", next >= cur && next <= target + 1e-6f)
            cur = next
        }
        assertEquals(target, cur, 1e-3f)
    }
}
