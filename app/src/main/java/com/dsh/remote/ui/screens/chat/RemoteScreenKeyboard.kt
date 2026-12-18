package com.dsh.remote.ui.screens.chat

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent as AndroidKeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 直连键盘的隐藏 IME 锚点控件。
 *
 * - 软键盘提交的文本由上层按公共前缀 diff 后翻译成 BackSpace / type / Return；
 * - 硬件键盘的特殊键、方向键、F1~F12 与 Ctrl/Alt/Meta 组合键通过 [RemoteHardwareKeyRouter]
 *   直接发送 `kind=key`，普通字符仍交给 IME 生成文本，避免中文输入法组合被破坏。
 */
internal class ImeAnchorEditText(context: Context) : EditText(context) {
    var onCommittedText: ((String) -> Unit)? = null
    var onBackspaceAtStart: (() -> Unit)? = null
    var onRemoteCombo: ((String) -> Unit)? = null
    private var programmatic = false

    init {
        background = null
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        setTextColor(android.graphics.Color.TRANSPARENT)
        setHintTextColor(android.graphics.Color.TRANSPARENT)
        isCursorVisible = false
        isFocusable = true
        isFocusableInTouchMode = true
        showSoftInputOnFocus = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_ACTION_NONE
        setSingleLine(false)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (programmatic || s == null) return
                // 拼音/手写还在组合区时不能把候选字母打到远端，等上屏后再 diff
                if (BaseInputConnection.getComposingSpanStart(s) >= 0) return
                onCommittedText?.invoke(s.toString())
            }
        })
    }

    fun replaceTextSilently(value: String) {
        programmatic = true
        setText(value)
        setSelection(value.length)
        programmatic = false
    }

    override fun onKeyDown(keyCode: Int, event: AndroidKeyEvent?): Boolean {
        if (event != null) {
            val combo = RemoteHardwareKeyRouter.comboFor(event)
            if (combo != null) {
                onRemoteCombo?.invoke(combo)
                return true
            }
        }
        if (keyCode == AndroidKeyEvent.KEYCODE_DEL && text.isEmpty()) {
            onBackspaceAtStart?.invoke()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: AndroidKeyEvent?): Boolean {
        if (event != null && RemoteHardwareKeyRouter.shouldConsumeKeyUp(event)) return true
        return super.onKeyUp(keyCode, event)
    }
}

/** 键盘直连条上的小芯片按钮。 */
@Composable
internal fun RemoteKeyChip(label: String, highlighted: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) Color(0xFF2563EB) else Color(0x22FFFFFF),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (highlighted) 0.35f else 0.10f)),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

/**
 * 标准模式与 BOT 模式共用的直连键盘快捷条：
 * - 修饰键 Ctrl / Alt / Shift 可多选（一次性生效，点任意主键后自动清空）；
 * - 特殊键统一走 X11 keysym 名称，服务端 XTest / CGEvent / SendInput 均可识别；
 * - 横向可滚动，不遮挡远程画面。
 */
@Composable
internal fun RemoteKeyToolbar(
    armedModifiers: Set<RemoteModifier>,
    onToggleModifier: (RemoteModifier) -> Unit,
    onKey: (String) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
) {
    Surface(
        shape = shape,
        color = Color(0xF0141820),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier = modifier,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            Text(
                text = "直连键入",
                color = Color(0xFF8FD3A0),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            RemoteKeyChip("Esc", onClick = { onKey("Escape") })
            RemoteKeyChip("Tab", onClick = { onKey("Tab") })
            RemoteModifier.entries.forEach { modifierKey ->
                val label = when (modifierKey) {
                    RemoteModifier.CTRL -> "Ctrl"
                    RemoteModifier.ALT -> "Alt"
                    RemoteModifier.SHIFT -> "Shift"
                    RemoteModifier.META -> "Super"
                }
                val armed = modifierKey in armedModifiers
                RemoteKeyChip(
                    label = if (armed) "$label ●" else label,
                    highlighted = armed,
                    onClick = { onToggleModifier(modifierKey) },
                )
            }
            RemoteKeyChip("←", onClick = { onKey("Left") })
            RemoteKeyChip("↑", onClick = { onKey("Up") })
            RemoteKeyChip("↓", onClick = { onKey("Down") })
            RemoteKeyChip("→", onClick = { onKey("Right") })
            RemoteKeyChip("回车", onClick = { onKey("Return") })
            RemoteKeyChip("退格", onClick = { onKey("BackSpace") })
            RemoteKeyChip("Del", onClick = { onKey("Delete") })
            RemoteKeyChip("Home", onClick = { onKey("Home") })
            RemoteKeyChip("End", onClick = { onKey("End") })
            RemoteKeyChip("PgUp", onClick = { onKey("Prior") })
            RemoteKeyChip("PgDn", onClick = { onKey("Next") })
            RemoteKeyChip("收起键盘", highlighted = true, onClick = onCollapse)
        }
    }
}
