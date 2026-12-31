package com.switchconsole.ai.ai

/** Narrow offline fallback for the chat screen when no cloud key is configured. */
internal object ConsoleIntent {
    const val query = "display user-interface console 0"
    val plan = listOf("system-view", "user-interface console 0", "authentication-mode none", "return")
    private val change = Regex("""(?:请|帮我)?(?:取消|关闭|去掉|移除)console口?0?(?:登录|登陆)?(?:密码|认证|密码认证)""")
    private val inspect = Regex("""(?:查询|查看|检查)console口?0?(?:登录|登陆)?(?:认证|密码|状态|认证方式)""")
    private fun normalize(text: String) = text.lowercase().filterNot { it.isWhitespace() }.trimEnd('。')
    fun remove(text: String) = change.matches(normalize(text))
    fun matches(text: String) = remove(text) || inspect.matches(normalize(text))
}
