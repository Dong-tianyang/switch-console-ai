package com.switchconsole.ai.serial

object ConsoleOutput {
    private val sensitivePasswordLine = Regex(
        """(?i)^(\s*.*\bpassword\s+(?:cipher|simple|irreversible-cipher)\s+).+$"""
    )

    fun mask(output: String): String = output.lineSequence().joinToString("\n") { line ->
        val match = sensitivePasswordLine.matchEntire(line)
        if (match == null) line else "${match.groupValues[1]}<redacted>"
    }

    fun consoleAuth(output: String): String? {
        val row = Regex("""(?im)^[ +*]*\d+\s+CON(?:SOLE)?\s*0\s+([^\r\n]+)""").find(output)
        val auth = row?.groupValues?.get(1)?.split(Regex("""\s+"""))?.firstOrNull { it in listOf("N","A","P") }
        return when (auth) {
            "N" -> "none"
            "P" -> "password"
            "A" -> "aaa"
            else -> null
        }
    }
}
