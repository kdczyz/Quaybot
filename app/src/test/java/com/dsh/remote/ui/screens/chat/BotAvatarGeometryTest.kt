package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Image-bot 当前 Grok 引擎移植的纯函数单测（48 点眼环 / 弹簧 / 状态机 / 色板）。 */
class BotAvatarGeometryTest {

    @Test
    fun every_mood_yields_48_point_pair() {
        AvatarMood.entries.forEach { mood ->
            val pair = expressionRings(mood)
            assertEquals("mood=$mood 两只眼", 2, pair.size)
            pair.forEach { ring ->
                assertEquals("mood=$mood 每眼 48 点", POINT_COUNT, ring.size)
                ring.forEach { p ->
                    assertTrue("mood=$mood finite", p.x.isFinite() && p.y.isFinite())
                    assertTrue("mood=$mood in range", p.x in -12f..12f && p.y in -12f..12f)
                }
            }
        }
    }

    @Test
    fun ring_index_zero_is_at_three_oclock() {
        val ring = expressionRings(AvatarMood.NEUTRAL)[0]
        assertTrue("0 号点在 3 点钟方向", ring[0].x > 0f && ring[0].x.let { kotlin.math.abs(it) } >= kotlin.math.abs(ring[0].y))
    }

    @Test
    fun mirror_preserves_index_convention() {
        val l = expressionRings(AvatarMood.NEUTRAL)[0]
        val r = expressionRings(AvatarMood.NEUTRAL)[1]
        // mirrorRing 取 N/2-i 点；0 号点来自原 24 号点（左侧），故 x 为正、y 镜像
        assertTrue("镜像后 0 号点 x 为正", r[0].x > 0f)
        assertEquals(l[0].x, -r[24].x, 0.01f)
        assertEquals(l[0].y, r[24].y, 0.01f)
    }

    @Test
    fun lerp_and_clone_are_finite() {
        val a = expressionRings(AvatarMood.NEUTRAL)
        val b = expressionRings(AvatarMood.LOVE)
        val mid = lerpPair(a, b, 0.5f)
        mid.forEach { ring -> ring.forEach { p -> assertTrue(p.x.isFinite() && p.y.isFinite()) } }
        val clone = clonePair(a)
        assertEquals(a[0][3].x, clone[0][3].x, 0f)
    }

    @Test
    fun spring_converges_to_target() {
        val engine = SpringEyeEngine()
        engine.setExpression(AvatarMood.HAPPY)
        repeat(200) { engine.update(1f / 60) }
        assertTrue("弹簧收敛", engine.isSettled())
        assertEquals(AvatarMood.HAPPY, engine.mood)
        val target = expressionRings(AvatarMood.HAPPY)[0][0].x
        assertEquals(target, engine.rings()[0][0].x, 0.02f)
    }

    @Test
    fun blink_and_look_are_bounded() {
        val engine = SpringEyeEngine()
        engine.triggerBlink(double = true)
        repeat(30) {
            engine.update(1f / 60)
            assertTrue("眨眼缩放 0..1", engine.blink() in 0f..1f)
        }
        engine.setLookTarget(5f, -5f)
        repeat(60) { engine.update(1f / 60) }
        val look = engine.look()
        assertTrue("视线钳制 -1..1", look.x in -1f..1f && look.y in -1f..1f)
    }

    @Test
    fun all_15_moods_have_palette_and_cadence() {
        assertEquals(15, EXPRESSIONS.size)
        assertEquals(12, PALETTES.size)
        listOf("idle", "thinking", "working", "waiting", "blocked", "done", "alert").forEach { state ->
            val c = cadenceOf(state)
            assertTrue("state=$state pool", c.pool.isNotEmpty())
            assertTrue("state=$state mood", c.moodLo in 1f..10f && c.moodHi > c.moodLo)
            assertTrue("state=$state blink", c.blinkLo > 0f && c.blinkHi > c.blinkLo)
            c.pool.forEach { mood -> assertTrue("$state 池内含有效表情", mood in EXPRESSIONS) }
        }
    }

    @Test
    fun body_pose_is_finite_for_all_states() {
        listOf("idle", "thinking", "working", "waiting", "blocked", "done", "alert").forEach { state ->
            val pose = computeBodyPose(1234, 1.7f, state, AvatarMood.NEUTRAL, 0.8f)
            assertTrue("state=$state lift", pose.lift.isFinite())
            assertTrue("state=$state roll", pose.roll.isFinite())
            assertTrue("state=$state scale", pose.sx.isFinite() && pose.sy.isFinite())
        }
    }

    @Test
    fun find_palette_matches_upstream() {
        assertEquals("coral", findPalette("#ff6a1a")?.id)
        assertEquals("cobalt", findPalette("cobalt")?.id)
        assertEquals(null, findPalette("#123456")?.id)
    }
}

/** 穿模回归：复合路径按子路径拆分后，每个子路径都是独立可解析的 path data。 */
class BotAvatarClippingTest {
    @Test
    fun neko_compound_path_splits_into_solid_subpaths() {
        val item = BotAvatarCatalog.byId["neko"] ?: error("neko 定义缺失")
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(item.json).jsonObject
        val pathData = (obj["body"] as kotlinx.serialization.json.JsonObject)["path"]!!.jsonPrimitive.content
        val parts = pathData.split(Regex("(?=[Mm])")).map { it.trim() }
            .filter { it.isNotEmpty() && it.any { c -> c.isLetter() && c != 'z' && c != 'Z' } }
        assertTrue("neko 应有 3 个子路径，实际 ${parts.size}", parts.size == 3)
        parts.forEach { p ->
            assertTrue("每个子路径必须以 M/m 开头", p.startsWith("M") || p.startsWith("m"))
            assertTrue("每个子路径必须闭合", p.contains('Z') || p.contains('z'))
        }
    }

    @Test
    fun all_gallery_bodies_split_safely() {
        BotAvatarCatalog.items.forEach { item ->
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(item.json).jsonObject
            val pathData = (obj["body"] as kotlinx.serialization.json.JsonObject)["path"]!!.jsonPrimitive.content
            val parts = pathData.split(Regex("(?=[Mm])")).map { it.trim() }
                .filter { it.isNotEmpty() && it.any { c -> c.isLetter() && c != 'z' && c != 'Z' } }
            assertTrue("${item.id} 至少 1 个子路径", parts.isNotEmpty())
        }
    }

    @Test
    fun catalog_matches_image_bot_builtins() {
        // Image-bot 当前内置：SHAPES（sphere/star）+ gallery（ghost/guardian/neko/orbiter/spark）。
        assertEquals(7, BotAvatarCatalog.items.size)
        assertEquals(5, BotAvatarCatalog.items.count { !it.id.startsWith("shape-") })
        assertEquals(2, BotAvatarCatalog.items.count { it.id.startsWith("shape-") })
        assertEquals(
            setOf("ghost", "guardian", "neko", "orbiter", "spark", "shape-sphere", "shape-star"),
            BotAvatarCatalog.items.map { it.id }.toSet(),
        )
    }
}
