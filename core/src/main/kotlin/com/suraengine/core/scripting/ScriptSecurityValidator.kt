package com.suraengine.core.scripting

/**
 * Static security & syntax validator for SURA Java gameplay scripts.
 * Blocks reflection, process spawning, arbitrary filesystem/network access,
 * native calls, and classloader escapes before script execution or export.
 */
object ScriptSecurityValidator {

    private data class ForbiddenRule(
        val pattern: Regex,
        val code: String,
        val message: String,
    )

    private val forbiddenRules = listOf(
        ForbiddenRule(Regex("""\bRuntime\s*\.\s*getRuntime\b"""), "SEC_RUNTIME_EXEC", "Runtime.getRuntime() is prohibited in sandboxed scripts."),
        ForbiddenRule(Regex("""\bProcessBuilder\b"""), "SEC_PROCESS", "ProcessBuilder is prohibited in sandboxed scripts."),
        ForbiddenRule(Regex("""\bSystem\s*\.\s*(exit|load|loadLibrary|getenv|setProperty|setSecurityManager)\b"""), "SEC_SYSTEM", "Privileged System APIs are prohibited in sandboxed scripts."),
        ForbiddenRule(Regex("""\bjava\s*\.\s*lang\s*\.\s*reflect\b"""), "SEC_REFLECT", "Java reflection is prohibited in sandboxed scripts."),
        ForbiddenRule(Regex("""\bClass\s*\.\s*forName\b"""), "SEC_CLASS_LOAD", "Dynamic Class.forName() loading is prohibited in sandboxed scripts."),
        ForbiddenRule(Regex("""\bClassLoader\b"""), "SEC_CLASSLOADER", "Custom ClassLoader access is prohibited."),
        ForbiddenRule(Regex("""\bjava\s*\.\s*(io|nio\s*\.\s*file|net)\b"""), "SEC_IO_NET", "Direct filesystem and raw socket imports are prohibited; use SURA Asset/Audio APIs."),
        ForbiddenRule(Regex("""\bsun\s*\.\s*misc\s*\.\s*Unsafe\b|\bUnsafe\b"""), "SEC_UNSAFE", "sun.misc.Unsafe is prohibited."),
        ForbiddenRule(Regex("""\bnative\s+[A-Za-z0-9_<>\[\]]+\s+[A-Za-z_]\w*\s*\("""), "SEC_NATIVE", "JNI native method declarations are prohibited in gameplay scripts."),
        ForbiddenRule(Regex("""\bThread\s*\.\s*(stop|suspend)\b"""), "SEC_THREAD", "Unsafe Thread control methods are prohibited."),
        ForbiddenRule(Regex("""\bandroid\s*\.\s*os\s*\.\s*Process\b"""), "SEC_ANDROID_PROC", "Direct Android OS process control is prohibited."),
    )

    fun validate(sourceCode: String): List<ScriptDiagnostic> {
        val diagnostics = mutableListOf<ScriptDiagnostic>()
        val cleaned = stripCommentsAndStrings(sourceCode)
        val lines = cleaned.lines()

        // 1. Security checks per line
        for ((index, line) in lines.withIndex()) {
            for (rule in forbiddenRules) {
                val match = rule.pattern.find(line)
                if (match != null) {
                    diagnostics.add(
                        ScriptDiagnostic(
                            line = index + 1,
                            column = match.range.first + 1,
                            severity = DiagnosticSeverity.SECURITY_BLOCK,
                            message = rule.message,
                            code = rule.code,
                        ),
                    )
                }
            }
        }

        // 2. Balanced delimiters check (braces, parentheses, brackets)
        val stack = ArrayDeque<Pair<Char, Int>>()
        for ((index, line) in lines.withIndex()) {
            for (ch in line) {
                when (ch) {
                    '{', '(', '[' -> stack.addLast(ch to (index + 1))
                    '}', ')', ']' -> {
                        val expected = when (ch) {
                            '}' -> '{'
                            ')' -> '('
                            else -> '['
                        }
                        if (stack.isEmpty() || stack.last().first != expected) {
                            diagnostics.add(
                                ScriptDiagnostic(
                                    line = index + 1,
                                    column = 1,
                                    severity = DiagnosticSeverity.ERROR,
                                    message = "Unmatched closing '$ch'.",
                                    code = "SYNTAX_DELIMITER",
                                ),
                            )
                        } else {
                            stack.removeLast()
                        }
                    }
                }
            }
        }
        while (stack.isNotEmpty()) {
            val (openCh, openLine) = stack.removeLast()
            diagnostics.add(
                ScriptDiagnostic(
                    line = openLine,
                    column = 1,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed '$openCh' opened on line $openLine.",
                    code = "SYNTAX_DELIMITER",
                ),
            )
        }

        // 3. Ensure a class extending SuraBehaviour exists
        if (!Regex("""\bclass\s+[A-Za-z_]\w*\s+extends\s+SuraBehaviour\b""").containsMatchIn(cleaned)) {
            diagnostics.add(
                ScriptDiagnostic(
                    line = 1,
                    column = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "Script should declare 'public class <Name> extends SuraBehaviour'.",
                    code = "SURA_CLASS_MISSING",
                ),
            )
        }

        return diagnostics
    }

    fun isSafeToRun(sourceCode: String): Boolean =
        validate(sourceCode).none {
            it.severity == DiagnosticSeverity.SECURITY_BLOCK || it.severity == DiagnosticSeverity.ERROR
        }

    /**
     * Replaces string literals and comments with spaces while preserving line count and column positions.
     */
    internal fun stripCommentsAndStrings(code: String): String {
        val out = StringBuilder(code.length)
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inChar = false

        while (i < code.length) {
            val c = code[i]
            val next = if (i + 1 < code.length) code[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append('\n')
                    } else {
                        out.append(' ')
                    }
                    i++
                }
                inBlockComment -> {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(if (c == '\n') '\n' else ' ')
                        i++
                    }
                }
                inString -> {
                    if (c == '\\' && i + 1 < code.length) {
                        out.append("  ")
                        i += 2
                    } else if (c == '"') {
                        inString = false
                        out.append(' ')
                        i++
                    } else {
                        out.append(if (c == '\n') '\n' else ' ')
                        i++
                    }
                }
                inChar -> {
                    if (c == '\\' && i + 1 < code.length) {
                        out.append("  ")
                        i += 2
                    } else if (c == '\'') {
                        inChar = false
                        out.append(' ')
                        i++
                    } else {
                        out.append(' ')
                        i++
                    }
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    out.append("  ")
                    i += 2
                }
                c == '/' && next == '*' -> {
                    inBlockComment = true
                    out.append("  ")
                    i += 2
                }
                c == '"' -> {
                    inString = true
                    out.append(' ')
                    i++
                }
                c == '\'' -> {
                    inChar = true
                    out.append(' ')
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }
}
