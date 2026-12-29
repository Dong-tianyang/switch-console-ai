package com.switchconsole.ai.serial

/**
 * 清理串口回显中的 ANSI 转义序列、控制字符及分页退格覆盖字符。
 */
object AnsiStripper {
    private val ANSI_ESCAPE = Regex("\u001B\\[[;?0-9]*[a-zA-Z]|\u001B\\][^\u0007]*\u0007|\u001B[=>]")
    private val MORE_CLEANUP = Regex("----\\s*More\\s*----\\s*|\\s*--More--\\s*", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String {
        val noAnsi = ANSI_ESCAPE.replace(raw, "")
        val sb = StringBuilder(noAnsi.length)
        for (ch in noAnsi) {
            when {
                ch == '\b' -> if (sb.isNotEmpty() && sb.last() != '\n') sb.deleteCharAt(sb.length - 1)
                ch == '\r' -> Unit
                ch == '\n' || ch == '\t' || ch.code >= 32 -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun stripMoreArtifacts(text: String): String {
        return MORE_CLEANUP.replace(text, "\n")
    }
}
