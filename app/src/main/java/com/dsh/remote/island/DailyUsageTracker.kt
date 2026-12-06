package com.dsh.remote.island

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 今日工作时长 + token 累计。
 *
 * - 时长：今日所有会话 running 区间的**并集**（墙钟），并发运行不重复计时。
 * - token：各会话 totalTokens 的**正向增量**之和（会话重置不倒扣）。
 * - 跨本地日期自动归零；节流落盘，进程重启读回。
 */
object DailyUsageTracker {

    private const val PREF = "dsh_island_daily"
    private const val K_DATE = "date_key"
    private const val K_ACTIVE_MS = "active_ms"
    private const val K_TOKENS = "tokens"
    private const val K_INTERVALS = "intervals"      // "start,end;start,end;..."
    private const val K_LAST_TOTAL = "last_total"    // "sid:total;sid:total;..."
    private const val K_SESSIONS = "sessions"        // "sid,sid,..."
    private const val K_OPEN_SINCE = "open_since"    // "sid:start;sid:start;..." 进程被杀时未结算的运行区间
    private const val SAVE_THROTTLE_MS = 5_000L

    @Volatile private var loaded = false
    @Volatile private var dateKey = ""
    @Volatile private var activeMs = 0L
    @Volatile private var tokens = 0L
    private val intervals = mutableListOf<LongArray>()          // [start, end]
    private val openSince = mutableMapOf<String, Long>()
    private val lastTotalBySession = mutableMapOf<String, Long>()
    private val sessionIds = mutableSetOf<String>()
    @Volatile private var lastSaveAt = 0L

    private fun todayKey(now: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(java.util.Date(now))

    private fun ensureLoaded(context: Context, now: Long) {
        if (loaded) {
            resetIfNewDay(now)
            return
        }
        synchronized(this) {
            if (loaded) return
            val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            dateKey = sp.getString(K_DATE, "").orEmpty()
            activeMs = sp.getLong(K_ACTIVE_MS, 0L)
            tokens = sp.getLong(K_TOKENS, 0L)
            sp.getString(K_INTERVALS, "").orEmpty().split(';').filter { it.isNotBlank() }.forEach {
                val parts = it.split(',')
                if (parts.size == 2) {
                    val s = parts[0].toLongOrNull()
                    val e = parts[1].toLongOrNull()
                    if (s != null && e != null && e >= s) intervals.add(longArrayOf(s, e))
                }
            }
            sp.getString(K_LAST_TOTAL, "").orEmpty().split(';').filter { it.isNotBlank() }.forEach {
                val idx = it.lastIndexOf(':')
                if (idx > 0) {
                    val sid = it.substring(0, idx)
                    val total = it.substring(idx + 1).toLongOrNull()
                    if (total != null) lastTotalBySession[sid] = total
                }
            }
            sp.getString(K_SESSIONS, "").orEmpty().split(',').filter { it.isNotBlank() }
                .forEach { sessionIds.add(it) }
            sp.getString(K_OPEN_SINCE, "").orEmpty().split(';').filter { it.isNotBlank() }.forEach {
                val idx = it.lastIndexOf(':')
                if (idx > 0) {
                    val sid = it.substring(0, idx)
                    val start = it.substring(idx + 1).toLongOrNull()
                    if (start != null) openSince[sid] = start
                }
            }
            loaded = true
            resetIfNewDay(now)
        }
    }

    private fun resetIfNewDay(now: Long) {
        val key = todayKey(now)
        if (dateKey != key) {
            dateKey = key
            activeMs = 0L
            tokens = 0L
            intervals.clear()
            openSince.clear()
            lastTotalBySession.clear()
            sessionIds.clear()
        }
    }

    /** running 变化：进入记起点，离开把区间计入今日并集。 */
    fun onRunningChanged(context: Context, sid: String, running: Boolean, now: Long) {
        ensureLoaded(context, now)
        synchronized(this) {
            resetIfNewDay(now)
            sessionIds.add(sid)
            if (running) {
                if (!openSince.containsKey(sid)) openSince[sid] = now
            } else {
                val start = openSince.remove(sid)
                if (start != null && now > start) {
                    intervals.add(longArrayOf(start, now))
                    compactIntervals()
                    recomputeActiveMs()
                }
            }
        }
        maybeSave(context, now, force = !running)
    }

    /** 会话整段 token 更新：取正向增量计入今日。 */
    fun onTokensUpdated(context: Context, sid: String, totalTokens: Long, now: Long) {
        if (totalTokens <= 0L) return
        ensureLoaded(context, now)
        synchronized(this) {
            resetIfNewDay(now)
            sessionIds.add(sid)
            val prev = lastTotalBySession[sid] ?: 0L
            if (totalTokens > prev) {
                tokens += totalTokens - prev
            }
            // 小于上次视为会话重置（新会话 id 复用），更新基线但不倒扣
            lastTotalBySession[sid] = totalTokens
        }
        maybeSave(context, now, force = false)
    }

    /** 会话在 running 中途被杀：用 wall clock 兜底结算未关闭的区间。 */
    fun flushOpenIntervals(context: Context, now: Long) {
        if (!loaded) return
        synchronized(this) {
            for ((sid, start) in openSince) {
                if (now > start) intervals.add(longArrayOf(start, now))
            }
            openSince.clear()
            compactIntervals()
            recomputeActiveMs()
        }
        maybeSave(context, now, force = true)
    }

    /** App 启动时恢复：把上次持久化里"仍开着"的区间按 now 结算（进程被杀场景）。 */
    fun onAppStart(context: Context, now: Long) {
        ensureLoaded(context, now)
        flushOpenIntervals(context, now)
    }

    fun snapshot(context: Context, now: Long): DailyUsage {
        ensureLoaded(context, now)
        synchronized(this) {
            resetIfNewDay(now)
            return DailyUsage(dateKey, activeMs, tokens, sessionIds.toSet())
        }
    }

    /** 日期相关的短标签，如 "今日 12-04"。 */
    fun dateLabel(now: Long): String {
        val md = SimpleDateFormat("MM-dd", Locale.getDefault()).format(java.util.Date(now))
        return "今日 $md"
    }

    private fun compactIntervals() {
        if (intervals.size < 2) return
        intervals.sortBy { it[0] }
        val merged = mutableListOf<LongArray>()
        for (cur in intervals) {
            val last = merged.lastOrNull()
            if (last != null && cur[0] <= last[1]) {
                if (cur[1] > last[1]) last[1] = cur[1]
            } else {
                merged.add(cur.copyOf())
            }
        }
        intervals.clear()
        // 上限 512 段：超限时把最早两段合并掉，保持容量有界
        while (merged.size > 512) {
            val first = merged.removeAt(0)
            val second = merged.removeAt(0)
            merged.add(0, longArrayOf(first[0], maxOf(first[1], second[1])))
        }
        intervals.addAll(merged)
    }

    private fun recomputeActiveMs() {
        var sum = 0L
        for (iv in intervals) sum += iv[1] - iv[0]
        // 加上当前仍开着的区间
        val now = System.currentTimeMillis()
        for ((_, start) in openSince) if (now > start) sum += now - start
        activeMs = sum
    }

    private fun maybeSave(context: Context, now: Long, force: Boolean) {
        if (!force && now - lastSaveAt < SAVE_THROTTLE_MS) return
        synchronized(this) {
            if (!force && now - lastSaveAt < SAVE_THROTTLE_MS) return
            val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val intervalsText = intervals.joinToString(";") { "${it[0]},${it[1]}" }
            val totalsText = lastTotalBySession.entries.joinToString(";") { "${it.key}:${it.value}" }
            sp.edit()
                .putString(K_DATE, dateKey)
                .putLong(K_ACTIVE_MS, activeMs)
                .putLong(K_TOKENS, tokens)
                .putString(K_INTERVALS, intervalsText)
                .putString(K_LAST_TOTAL, totalsText)
                .putString(K_SESSIONS, sessionIds.joinToString(","))
                .putString(K_OPEN_SINCE, openSince.entries.joinToString(";") { "${it.key}:${it.value}" })
                .apply()
            lastSaveAt = now
        }
    }
}
