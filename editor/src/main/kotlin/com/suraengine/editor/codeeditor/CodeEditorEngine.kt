package com.suraengine.editor.codeeditor

import com.suraengine.core.scripting.ScriptDiagnostic
import com.suraengine.core.scripting.SuraScriptInterpreter

enum class SyntaxTokenType {
    KEYWORD,
    TYPE,
    STRING,
    COMMENT,
    NUMBER,
    ANNOTATION,
    API_SYMBOL,
    IDENTIFIER,
    PUNCTUATION,
}

data class SyntaxSpan(
    val start: Int,
    val end: Int,
    val type: SyntaxTokenType,
)

data class CompletionSuggestion(
    val label: String,
    val insertText: String,
    val detail: String,
)

data class SearchMatch(
    val start: Int,
    val end: Int,
    val line: Int,
)

/**
 * Pure-Kotlin backing engine for SURA's touch-optimized Android Java Script Editor.
 * Provides lexical syntax highlighting, indentation, search/replace, autocomplete, and diagnostics.
 */
object CodeEditorEngine {

    private val javaKeywords = setOf(
        "package", "import", "public", "private", "protected", "class", "interface", "extends",
        "implements", "static", "final", "void", "return", "if", "else", "while", "for", "do",
        "switch", "case", "default", "break", "continue", "new", "this", "super", "true", "false",
        "null", "try", "catch", "finally", "throw", "throws",
    )

    private val javaTypes = setOf(
        "int", "float", "double", "boolean", "byte", "short", "long", "char", "var",
        "String", "Math", "SuraBehaviour", "Vec2", "Vec3",
    )

    private val apiSymbols = setOf(
        "transform", "rigidbody", "input", "audio", "scene", "log", "onStart", "onUpdate", "onCollision",
    )

    fun tokenize(code: String): List<SyntaxSpan> {
        val spans = mutableListOf<SyntaxSpan>()
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            when {
                c.isWhitespace() -> i++
                c == '/' && i + 1 < n && code[i + 1] == '/' -> {
                    val start = i
                    while (i < n && code[i] != '\n') i++
                    spans.add(SyntaxSpan(start, i, SyntaxTokenType.COMMENT))
                }
                c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                    val start = i
                    i += 2
                    while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(n)
                    spans.add(SyntaxSpan(start, i, SyntaxTokenType.COMMENT))
                }
                c == '"' -> {
                    val start = i++
                    while (i < n && code[i] != '"') {
                        if (code[i] == '\\' && i + 1 < n) i += 2 else i++
                    }
                    if (i < n) i++
                    spans.add(SyntaxSpan(start, i, SyntaxTokenType.STRING))
                }
                c == '@' -> {
                    val start = i++
                    while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                    spans.add(SyntaxSpan(start, i, SyntaxTokenType.ANNOTATION))
                }
                c.isDigit() -> {
                    val start = i
                    while (i < n && (code[i].isDigit() || code[i] == '.' || code[i] == 'f' || code[i] == 'F' || code[i] == 'L')) i++
                    spans.add(SyntaxSpan(start, i, SyntaxTokenType.NUMBER))
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                    val word = code.substring(start, i)
                    val type = when {
                        word in javaKeywords -> SyntaxTokenType.KEYWORD
                        word in javaTypes -> SyntaxTokenType.TYPE
                        word in apiSymbols -> SyntaxTokenType.API_SYMBOL
                        else -> SyntaxTokenType.IDENTIFIER
                    }
                    spans.add(SyntaxSpan(start, i, type))
                }
                else -> {
                    spans.add(SyntaxSpan(i, i + 1, SyntaxTokenType.PUNCTUATION))
                    i++
                }
            }
        }
        return spans
    }

    /**
     * Computes smart indentation string for a newly inserted newline at cursorIndex.
     */
    fun computeAutoIndent(code: String, cursorIndex: Int, indentSpaces: Int = 4): String {
        val safeCursor = cursorIndex.coerceIn(0, code.length)
        val lineStart = code.lastIndexOf('\n', (safeCursor - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val currentLinePrefix = code.substring(lineStart, safeCursor)
        val leadingSpaces = currentLinePrefix.takeWhile { it == ' ' || it == '\t' }
        val trimmed = currentLinePrefix.trimEnd()
        val extra = if (trimmed.endsWith("{")) " ".repeat(indentSpaces) else ""
        return leadingSpaces + extra
    }

    /**
     * Formats Java source code with consistent 4-space brace indentation.
     */
    fun formatIndentation(code: String, indentSpaces: Int = 4): String {
        val sb = StringBuilder()
        var depth = 0
        val lines = code.lines()
        for ((idx, rawLine) in lines.withIndex()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("}") && depth > 0) depth--
            if (trimmed.isNotEmpty()) {
                sb.append(" ".repeat(depth * indentSpaces)).append(trimmed)
            }
            if (idx < lines.lastIndex) sb.append('\n')
            val opens = trimmed.count { it == '{' }
            val closes = trimmed.count { it == '}' }
            val startsWithClose = if (trimmed.startsWith("}")) 1 else 0
            depth = (depth + opens - (closes - startsWithClose)).coerceAtLeast(0)
        }
        return sb.toString()
    }

    fun findMatches(code: String, query: String, caseSensitive: Boolean = false): List<SearchMatch> {
        if (query.isEmpty()) return emptyList()
        val haystack = if (caseSensitive) code else code.lowercase()
        val needle = if (caseSensitive) query else query.lowercase()
        val matches = mutableListOf<SearchMatch>()
        var idx = haystack.indexOf(needle, 0)
        while (idx >= 0) {
            val line = code.substring(0, idx).count { it == '\n' } + 1
            matches.add(SearchMatch(idx, idx + query.length, line))
            idx = haystack.indexOf(needle, idx + query.length)
        }
        return matches
    }

    fun replaceAll(code: String, query: String, replacement: String, caseSensitive: Boolean = false): Pair<String, Int> {
        if (query.isEmpty()) return code to 0
        val matches = findMatches(code, query, caseSensitive)
        if (matches.isEmpty()) return code to 0
        val sb = StringBuilder()
        var last = 0
        for (m in matches) {
            sb.append(code, last, m.start)
            sb.append(replacement)
            last = m.end
        }
        sb.append(code, last, code.length)
        return sb.toString() to matches.size
    }

    fun autocomplete(code: String, cursorIndex: Int): List<CompletionSuggestion> {
        val safeCursor = cursorIndex.coerceIn(0, code.length)
        val before = code.substring(0, safeCursor)

        // Member completion after receiver + '.'
        val dotMatch = Regex("""([A-Za-z_]\w*)\.([A-Za-z_0-9]*)$""").find(before)
        if (dotMatch != null) {
            val receiver = dotMatch.groupValues[1]
            val prefix = dotMatch.groupValues[2].lowercase()
            val memberList = when (receiver) {
                "transform" -> listOf(
                    CompletionSuggestion("translate(dx, dy, dz)", "translate(0.0f, 0.0f, 0.0f)", "Move relative to current position"),
                    CompletionSuggestion("setPosition(x, y, z)", "setPosition(0.0f, 0.0f, 0.0f)", "Set local position"),
                    CompletionSuggestion("rotate(rx, ry, rz)", "rotate(0.0f, 0.0f, 0.0f)", "Rotate by Euler degrees"),
                    CompletionSuggestion("setScale(sx, sy, sz)", "setScale(1.0f, 1.0f, 1.0f)", "Set local scale"),
                    CompletionSuggestion("getX()", "getX()", "Current X position"),
                    CompletionSuggestion("getY()", "getY()", "Current Y position"),
                    CompletionSuggestion("getZ()", "getZ()", "Current Z position"),
                    CompletionSuggestion("getRotZ()", "getRotZ()", "Current Z rotation degrees"),
                )
                "rigidbody" -> listOf(
                    CompletionSuggestion("setVelocity(vx, vy)", "setVelocity(0.0f, 0.0f)", "Set Box2D linear velocity"),
                    CompletionSuggestion("applyImpulse(ix, iy)", "applyImpulse(0.0f, 8.0f)", "Apply instantaneous impulse"),
                    CompletionSuggestion("getVelX()", "getVelX()", "Current horizontal velocity"),
                    CompletionSuggestion("getVelY()", "getVelY()", "Current vertical velocity"),
                )
                "input" -> listOf(
                    CompletionSuggestion("getAxisX()", "getAxisX()", "Horizontal virtual pad / controller axis [-1..1]"),
                    CompletionSuggestion("getAxisY()", "getAxisY()", "Vertical virtual pad / controller axis [-1..1]"),
                    CompletionSuggestion("isJumpPressed()", "isJumpPressed()", "True while Jump button is active"),
                    CompletionSuggestion("isActionPressed()", "isActionPressed()", "True while Action button is active"),
                    CompletionSuggestion("isPointerDown()", "isPointerDown()", "True while screen touch is active"),
                )
                "audio" -> listOf(
                    CompletionSuggestion("play()", "play()", "Play attached AudioSource clip"),
                    CompletionSuggestion("playSound(path, vol, pitch)", "playSound(\"Audio/sfx.wav\", 1.0f, 1.0f)", "Play sound effect"),
                    CompletionSuggestion("playMusic(path, vol)", "playMusic(\"Audio/bgm.ogg\", 0.7f)", "Play streaming music"),
                    CompletionSuggestion("stopAll()", "stopAll()", "Stop active sounds"),
                )
                "scene" -> listOf(
                    CompletionSuggestion("loadScene(path)", "loadScene(\"Scenes/Level2.surascene.json\")", "Transition to another scene"),
                    CompletionSuggestion("findExists(name)", "findExists(\"Player\")", "Check if object exists by name"),
                    CompletionSuggestion("getObjectName()", "getObjectName()", "Current GameObject name"),
                )
                "Math" -> listOf(
                    CompletionSuggestion("sin(rad)", "sin(0.0)", "Sine of radians"),
                    CompletionSuggestion("cos(rad)", "cos(0.0)", "Cosine of radians"),
                    CompletionSuggestion("abs(val)", "abs(0.0)", "Absolute value"),
                    CompletionSuggestion("clamp(v, min, max)", "clamp(v, 0.0f, 1.0f)", "Clamp value to range"),
                    CompletionSuggestion("sqrt(val)", "sqrt(4.0)", "Square root"),
                )
                else -> emptyList()
            }
            return memberList.filter { it.label.lowercase().startsWith(prefix) }
        }

        // Top-level identifier completion
        val wordPrefix = Regex("""([A-Za-z_]\w*)$""").find(before)?.groupValues?.get(1)?.lowercase() ?: ""
        val globalSuggestions = listOf(
            CompletionSuggestion("transform", "transform.", "GameObject Transform API"),
            CompletionSuggestion("rigidbody", "rigidbody.", "Box2D Rigidbody2D API"),
            CompletionSuggestion("input", "input.", "Touch & Controller Input API"),
            CompletionSuggestion("audio", "audio.", "libGDX Audio playback API"),
            CompletionSuggestion("scene", "scene.", "Scene management API"),
            CompletionSuggestion("log(msg)", "log(\"\");", "Write to SURA Console"),
            CompletionSuggestion("onStart()", "public void onStart() {\n    \n}", "Lifecycle callback on play start"),
            CompletionSuggestion("onUpdate(float dt)", "public void onUpdate(float dt) {\n    \n}", "Per-frame update callback"),
            CompletionSuggestion("public float", "public float ", "Inspector-editable float field"),
            CompletionSuggestion("if (...)", "if () {\n    \n}", "Conditional block"),
        )
        return if (wordPrefix.isEmpty()) {
            globalSuggestions.take(6)
        } else {
            globalSuggestions.filter { it.label.lowercase().startsWith(wordPrefix) }
        }
    }

    fun analyze(code: String): List<ScriptDiagnostic> {
        val interpreter = SuraScriptInterpreter()
        return interpreter.compile(code).second
    }
}
