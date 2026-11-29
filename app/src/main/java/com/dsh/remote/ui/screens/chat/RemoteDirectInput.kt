package com.dsh.remote.ui.screens.chat

/**
 * 手机软键盘 → 远端屏幕 的「直连输入」翻译器（纯函数，便于单测）。
 *
 * 手机 IME 只告诉我们「输入框里的文本变成了什么」，所以按公共前缀 diff：
 * - 少了 N 个字符 → N 次 BackSpace；
 * - 多出来的文本 → 直接 type 进画面（中文/emoji 由服务端走剪贴板粘贴）；
 * - 换行符不 paste，单独翻译成 Return 键，避免把 '\n' 粘进不支持换行的输入框。
 */
sealed interface DirectInputOp {
    /** 按一个键（X11 keysym / ctrl 组合，例如 BackSpace、Return、ctrl+c） */
    data class Key(val combo: String) : DirectInputOp

    /** 输入一段文本（ASCII 走 XTest 逐字符，非 ASCII 由服务端粘贴） */
    data class Text(val text: String) : DirectInputOp
}

fun diffDirectInput(old: String, new: String): List<DirectInputOp> {
    if (old == new) return emptyList()
    var prefix = 0
    val maxPrefix = minOf(old.length, new.length)
    while (prefix < maxPrefix && old[prefix] == new[prefix]) prefix++

    val ops = mutableListOf<DirectInputOp>()
    // 先退格，再输入，顺序不能反
    repeat(old.length - prefix) { ops += DirectInputOp.Key("BackSpace") }

    val added = new.substring(prefix)
    if (added.isNotEmpty()) {
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                ops += DirectInputOp.Text(buf.toString())
                buf.clear()
            }
        }
        for (ch in added) {
            if (ch == '\n') {
                flush()
                ops += DirectInputOp.Key("Return")
            } else {
                buf.append(ch)
            }
        }
        flush()
    }
    return ops
}

/** 隐藏输入框的长度上限与裁剪保留长度：远端早已收到文本，本地只保留一小段上下文即可。 */
const val DIRECT_FIELD_MAX = 48
const val DIRECT_FIELD_KEEP = 16

fun trimDirectField(text: String): String? =
    if (text.length > DIRECT_FIELD_MAX) text.takeLast(DIRECT_FIELD_KEEP) else null
