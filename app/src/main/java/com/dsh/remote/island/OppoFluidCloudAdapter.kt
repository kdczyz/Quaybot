package com.dsh.remote.island

import android.content.Context
import android.content.SharedPreferences

/**
 * A 档：OPPO 流体云（SeedlingSupportSDK）。
 *
 * 设计：OPPO SDK 依赖/白名单到位前不引入 jar，全部走反射探测。
 * 只要设备上存在 com.oplus.pantanal.seedling.* 类且业务已申请服务，就自动激活；
 * 否则静默降级到 B/C 档。字段映射集中在 [toBusinessData]，白名单模板到位只改这一个方法。
 */
class OppoFluidCloudAdapter(private val context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("dsh_island_oppo", Context.MODE_PRIVATE)

    fun update(snap: IslandSnapshot) {
        if (!isAvailable(context)) return
        runCatching {
            // SeedlingTool().updateData(card, businessData, cardOptions)
            val toolClass = Class.forName("com.oplus.pantanal.seedling.util.SeedlingTool")
            val tool = toolClass.getConstructor().newInstance()
            val card = currentCard() ?: return
            val data = toBusinessData(snap)
            val options = toCardOptions(snap)
            toolClass.getMethod(
                "updateData",
                Class.forName("com.oplus.pantanal.seedling.SeedlingCard"),
                Class.forName("org.json.JSONObject"),
                Class.forName("com.oplus.pantanal.seedling.SeedlingCardOptions"),
            ).invoke(tool, card, data, options)
        }
    }

    fun requestPanel() {
        if (!canUsePanelApi(context)) return
        // requestShowPanel=true 由 toCardOptions 在下一次 update 携带；这里记录意图
        prefs.edit().putBoolean("want_panel", true).apply()
    }

    fun clear() {
        prefs.edit().putBoolean("want_panel", false).apply()
    }

    /**
     * 逻辑槽位 → OPPO 模板 businessData。
     * 模板字段（胶囊 main/sub、面板 title/line1/line2/actions）在白名单到位后按实际模板 key 调整此处。
     */
    private fun toBusinessData(snap: IslandSnapshot): Any {
        val json = Class.forName("org.json.JSONObject").getConstructor().newInstance()
        fun put(key: String, value: String) {
            json.javaClass.getMethod("put", String::class.java, Any::class.java).invoke(json, key, value)
        }
        val now = System.currentTimeMillis()
        when (val c = snap.capsule) {
            is CapsuleView.RunningCount -> {
                put("capsule.main", "${c.count} 项运行")
                put("capsule.sub", "最长 ${IslandText.durationText(c.sinceMs, now)}")
            }
            is CapsuleView.SingleActivity -> {
                put("capsule.main", c.label)
                put("capsule.sub", c.detail.ifBlank { IslandText.durationText(c.sinceMs, now) })
            }
            is CapsuleView.PlanProgress -> {
                put("capsule.main", "任务计划 ${c.done}/${c.total}")
                put("capsule.sub", "已完成 ${c.done} 项 · 共 ${c.total} 项")
            }
            is CapsuleView.DailyOverview -> {
                put("capsule.main", "今日工作 ${c.workTimeText}")
                put("capsule.sub", "消耗 ${c.tokensText}")
            }
            is CapsuleView.DeviceStatus -> {
                val name = c.deviceName.ifBlank { "未连接设备" }
                put("capsule.main", if (c.online) name else "离线·$name")
                put("capsule.sub", if (c.online) "设备在线" else "设备已断开")
            }
            CapsuleView.Idle -> {
                put("capsule.main", "QuayBot")
            }
        }
        when (val p = snap.panel) {
            is PanelView.Pending -> {
                val item = p.items.firstOrNull()
                put("panel.title", item?.title ?: "待处理")
                put("panel.line1", item?.body.orEmpty())
                put("panel.line2", if (p.othersRunning > 0) "另有 ${p.othersRunning} 个任务运行中" else "")
                put("panel.actions", item?.actions?.joinToString(",") { "${it.op}:${it.label}" }.orEmpty())
            }
            is PanelView.DailyStats -> {
                put("panel.title", "${p.dateLabel} · 今日概览")
                put("panel.line1", "工作 ${p.workTimeText}")
                put("panel.line2", "消耗 ${p.tokensText} · ${p.sessionsToday} 个会话")
                put("panel.actions", "open:查看")
            }
            is PanelView.Plan -> {
                put("panel.title", p.title)
                // 面板每行一条步骤（✓ 完成 / ▶ 当前 / ○ 待办），最多放 6 行
                put("panel.line1", p.steps.take(6).joinToString(" | ") { s ->
                    "${if (s.isDone) "✓" else if (s.isCurrent) "▶" else "○"}${IslandText.fit(s.content, 8)}"
                })
                put("panel.line2", "当前第 ${p.done + 1} 步 / 共 ${p.total} 步")
                put("panel.actions", "open:查看")
            }
            is PanelView.Device -> {
                put("panel.title", if (p.online) "设备在线" else "设备离线")
                put("panel.line1", p.name)
                put("panel.line2", p.detail)
                put("panel.actions", "open:查看")
            }
        }
        return json
    }

    /** SeedlingCardOptions：里程碑 + 面板/胶囊切换。 */
    private fun toCardOptions(snap: IslandSnapshot): Any {
        val cls = Class.forName("com.oplus.pantanal.seedling.SeedlingCardOptions")
        val opts = cls.getConstructor().newInstance()
        // 里程碑：待办/运行数变化算里程碑；纯进度刷新不算（见文档 isMilestone 字段）
        val milestone = snap.panel is PanelView.Pending ||
            snap.capsule is CapsuleView.RunningCount
        setBool(opts, "isMilestone", milestone)

        if (canUsePanelApi(context) && prefs.getBoolean("want_panel", false)) {
            setBool(opts, "requestShowPanel", true)
            prefs.edit().putBoolean("want_panel", false).apply()
        }
        return opts
    }

    /** 同时兼容公开字段与 setXxx(Boolean) 两种 SDK 写法。 */
    private fun setBool(target: Any, name: String, value: Boolean) {
        val cls = target.javaClass
        runCatching {
            cls.getMethod("set" + name.replaceFirstChar { it.uppercaseChar() }, java.lang.Boolean.TYPE)
                .invoke(target, value)
            return
        }
        runCatching {
            cls.getField(name).setBoolean(target, value)
            return
        }
        runCatching {
            cls.getDeclaredField(name).apply { isAccessible = true }.setBoolean(target, value)
        }
    }

    /** 当前服务的 SeedlingCard：由接入方在申请到服务后填入 cardId 并通过反射构造。 */
    private fun currentCard(): Any? {
        val cardId = prefs.getString("card_id", "").orEmpty()
        if (cardId.isBlank()) return null
        return runCatching {
            val cls = Class.forName("com.oplus.pantanal.seedling.SeedlingCard")
            // 实际构造签名以 SDK 为准；此处仅占位，白名单到位后替换为真实构造
            cls.getConstructor(String::class.java).newInstance(cardId)
        }.getOrNull()
    }

    /** 由设置页/接入方在拿到 OPPO 服务后写入卡片 id。 */
    fun setCardId(cardId: String) {
        prefs.edit().putString("card_id", cardId).apply()
    }

    companion object {
        /** OPPO SDK 是否在设备上可用（不检查白名单，白名单由 setCardId 触发）。 */
        fun isAvailable(context: Context): Boolean = runCatching {
            Class.forName("com.oplus.pantanal.seedling.util.SeedlingTool")
            Class.forName("com.oplus.pantanal.seedling.SeedlingCard")
            true
        }.getOrDefault(false)

        /** requestShowPanel / remindType 是否可用（需 OPPO 白名单）。 */
        fun canUsePanelApi(context: Context): Boolean =
            isAvailable(context) && context.getSharedPreferences("dsh_island_oppo", Context.MODE_PRIVATE)
                .getBoolean("panel_whitelisted", false)
    }
}
