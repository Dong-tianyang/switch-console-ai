package com.switchconsole.ai.serial

object ConsoleOutput {
    private val sensitivePasswordLine = Regex(
        """(?i)^(\s*.*\bpassword\s+(?:cipher|simple|irreversible-cipher)\s+).+$"""
    )

    fun mask(output: String): String = output.lineSequence().joinToString("\n") { line ->
        val match = sensitivePasswordLine.matchEntire(line)
        if (match == null) line else "${match.groupValues[1]}<redacted>"
    }

    fun interfaceConfiguration(output: String, target: String): String? {
        val lines = mask(output).lines()
        fun normalize(value: String) = value.filterNot { it.isWhitespace() }.lowercase()
            .replace("gigabitethernet", "ge")
        val index = lines.indexOfFirst { line ->
            val trimmed = line.trim()
            trimmed.startsWith("interface ", true) &&
                normalize(trimmed.substringAfter(" ")) == normalize(target)
        }
        if (index < 0) return null
        return (listOf(lines[index].trim()) + lines.drop(index + 1).takeWhile {
            it.isNotBlank() && it.first().isWhitespace() && it.trim() !in setOf("#", "!")
        }).joinToString("\n") { it.trimEnd() }
    }

    fun runningConfiguration(response: CommandResponse): String? {
        val prompt = response.detectedPrompt ?: return null
        if (response.timedOut || response.cliError != null || !PromptDetector.isCommandReadyPrompt(prompt)) {
            return null
        }
        val lines = response.output.lines()
        if (lines.lastOrNull()?.trim() != prompt.rawPrompt) return null
        val body = lines.dropLast(1).dropWhile {
            val line = it.trim()
            line.isEmpty() || line.equals(response.command, true) ||
                line.endsWith(">${response.command}", true) ||
                line.endsWith("#${response.command}", true)
        }.dropLastWhile { it.isBlank() }
        return body.takeIf { it.isNotEmpty() }?.joinToString("\n", postfix = "\n")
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
