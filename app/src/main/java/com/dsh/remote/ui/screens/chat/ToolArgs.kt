package com.dsh.remote.ui.screens.chat

/**
 * 工具参数展示格式化（原 `ChatScreen.kt` 遗留，旧入口删除后由工具卡片单独持有）。
 *
 * 超长 JSON 参数只展示前 600 字符，避免单行工具卡把整屏撑爆。
 */
internal fun prettyArgs(args: String): String {
    if (args.length <= 600) return args
    return args.take(600) + "\n… (共 ${args.length} 字符)"
}