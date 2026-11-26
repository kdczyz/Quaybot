package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Image-bot 几何/姿态移植的纯函数单测（不触达 android.graphics）。 */
class BotAvatarGeometryTest {

    private val spot = EyeSpot(x = 50f, y = 43f, w = 4f, h = 11f, open = 11f, shift = 0f, closed = false)

    @Test
    fun every_mood_yields_40_finite_points() {
        AvatarMood.entries.forEach { mood ->
            val pts = eyeOutline(moodLook(mood), spot)
            assertEquals("mood=$mood", 40, pts.size)
            pts.forEach { p ->
                assertTrue("mood=$mood finite", p.x.isFinite() && p.y.isFinite())
                assertTrue("mood=$mood in range", p.x > 30f && p.x < 70f && p.y > 20f && p.y < 70f)
            }
        }
    }

    @Test
    fun star_eye_is_wider_than_neutral_pill() {
        fun width(m: AvatarMood): Float {
            val pts = eyeOutline(moodLook(m), spot)
            return pts.maxOf { it.x } - pts.minOf { it.x }
        }
        assertTrue(width(AvatarMood.LOVE) > width(AvatarMood.NEUTRAL))
        assertTrue(width(AvatarMood.SURPRISED) >= width(AvatarMood.NEUTRAL) * 0.9f)
    }

    @Test
    fun cadence_pools_are_non_empty_and_intervals_sane() {
        listOf("idle", "thinking", "working", "waiting", "blocked", "done").forEach { state ->
            val c = cadenceOf(state)
            assertTrue("state=$state pool", c.pool.isNotEmpty())
            assertTrue("state=$state mood", c.moodLo in 1f..10f && c.moodHi > c.moodLo)
            assertTrue("state=$state blink", c.blinkLo > 0f && c.blinkHi > c.blinkLo)
        }
    }

    @Test
    fun compute_pose_is_finite_for_all_states() {
        listOf("idle", "thinking", "working", "waiting", "blocked", "done").forEach { state ->
            val pose = computePose(1234, 1.7f, state, AvatarMood.NEUTRAL, EyeLook(), 0.8f)
            assertTrue("state=$state lift", pose.lift.isFinite())
            assertTrue("state=$state roll", pose.roll.isFinite())
            assertTrue("state=$state scale", pose.sx.isFinite() && pose.sy.isFinite())
        }
    }
}
