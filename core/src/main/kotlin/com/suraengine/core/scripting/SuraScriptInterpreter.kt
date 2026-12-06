package com.suraengine.core.scripting

import com.suraengine.core.components.AnimatorComponent
import com.suraengine.core.components.SkeletalAnimatorComponent
import com.suraengine.core.components.AudioSourceComponent
import com.suraengine.core.components.Rigidbody2DComponent
import com.suraengine.core.components.Rigidbody3DComponent
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sandboxed in-process Java-subset script interpreter for live on-device Play preview.
 * - Enforces ScriptSecurityValidator before compilation.
 * - Enforces a strict per-frame instruction budget (default 10,000 ops) so infinite loops
 *   cannot hang Android's GL thread.
 * - Exports identically as standard Java classes extending SuraBehaviour in generated APKs.
 */
class SuraScriptInterpreter(
    private val maxInstructionsPerCall: Int = 10_000,
) {
    class CompiledScript(
        val className: String,
        val initialFields: Map<String, Any>,
        val methods: Map<String, ParsedMethod>,
    )

    data class ParsedMethod(
        val name: String,
        val paramNames: List<String>,
        val body: List<Stmt>,
    )

    class ScriptInstance(
        val compiled: CompiledScript,
        val fields: LinkedHashMap<String, Any>,
        var started: Boolean = false,
    )

    fun compile(sourceCode: String): Pair<CompiledScript?, List<ScriptDiagnostic>> {
        val diagnostics = ScriptSecurityValidator.validate(sourceCode).toMutableList()
        if (diagnostics.any { it.severity == DiagnosticSeverity.SECURITY_BLOCK || it.severity == DiagnosticSeverity.ERROR }) {
            return null to diagnostics
        }
        return try {
            val tokens = Tokenizer(sourceCode).tokenize()
            val parser = ScriptParser(tokens)
            val compiled = parser.parseScript()
            compiled to diagnostics
        } catch (ex: ScriptSyntaxException) {
            diagnostics.add(
                ScriptDiagnostic(
                    line = ex.line,
                    column = ex.column,
                    severity = DiagnosticSeverity.ERROR,
                    message = ex.message ?: "Script syntax error",
                    code = "SYNTAX_PARSE",
                ),
            )
            null to diagnostics
        }
    }

    fun instantiate(compiled: CompiledScript, propertyOverrides: Map<String, String> = emptyMap()): ScriptInstance {
        val fields = LinkedHashMap<String, Any>(compiled.initialFields)
        for ((k, raw) in propertyOverrides) {
            val current = fields[k]
            fields[k] = when (current) {
                is Boolean -> raw.equals("true", ignoreCase = true)
                is Double -> raw.toDoubleOrNull() ?: current
                is String -> raw
                else -> raw.toDoubleOrNull() ?: raw
            }
        }
        return ScriptInstance(compiled, fields)
    }

    fun invoke(
        instance: ScriptInstance,
        methodName: String,
        context: ScriptContext,
        args: List<Any> = emptyList(),
    ): ScriptExecutionResult {
        val method = instance.compiled.methods[methodName]
            ?: return ScriptExecutionResult(success = true, instructionsExecuted = 0)
        val evaluator = Evaluator(instance.fields, context, maxInstructionsPerCall)
        return try {
            val localScope = LinkedHashMap<String, Any>()
            for (i in method.paramNames.indices) {
                if (i < args.size) {
                    localScope[method.paramNames[i]] = args[i]
                }
            }
            evaluator.execBlock(method.body, localScope)
            ScriptExecutionResult(success = true, instructionsExecuted = evaluator.instructions)
        } catch (ex: ReturnSignal) {
            ScriptExecutionResult(success = true, instructionsExecuted = evaluator.instructions)
        } catch (ex: Exception) {
            ScriptExecutionResult(
                success = false,
                instructionsExecuted = evaluator.instructions,
                errorMessage = ex.message ?: ex.javaClass.simpleName,
            )
        }
    }

    // ---- AST ----

    sealed interface Stmt {
        data class VarDecl(val name: String, val init: Expr?) : Stmt
        data class Assign(val name: String, val op: String, val value: Expr) : Stmt
        data class ExprStmt(val expr: Expr) : Stmt
        data class IfStmt(val condition: Expr, val thenBranch: List<Stmt>, val elseBranch: List<Stmt>) : Stmt
        data class WhileStmt(val condition: Expr, val body: List<Stmt>) : Stmt
        data class ReturnStmt(val value: Expr?) : Stmt
    }

    sealed interface Expr {
        data class NumberLit(val value: Double) : Expr
        data class StringLit(val value: String) : Expr
        data class BoolLit(val value: Boolean) : Expr
        data class Ident(val name: String) : Expr
        data class Unary(val op: String, val right: Expr) : Expr
        data class Binary(val left: Expr, val op: String, val right: Expr) : Expr
        data class Call(val receiver: String?, val method: String, val args: List<Expr>) : Expr
    }

    // ---- Tokenizer ----

    private enum class TokType {
        IDENT, NUMBER, STRING, SYMBOL, EOF
    }

    private data class Token(
        val type: TokType,
        val text: String,
        val line: Int,
        val col: Int,
    )

    private class ScriptSyntaxException(message: String, val line: Int, val column: Int) : RuntimeException(message)

    private class Tokenizer(private val src: String) {
        private var pos = 0
        private var line = 1
        private var col = 1

        fun tokenize(): List<Token> {
            val out = mutableListOf<Token>()
            while (pos < src.length) {
                val c = src[pos]
                when {
                    c == ' ' || c == '\t' || c == '\r' -> advance()
                    c == '\n' -> { advance(); line++; col = 1 }
                    c == '/' && peek(1) == '/' -> {
                        while (pos < src.length && src[pos] != '\n') advance()
                    }
                    c == '/' && peek(1) == '*' -> {
                        advance(); advance()
                        while (pos < src.length && !(src[pos] == '*' && peek(1) == '/')) {
                            if (src[pos] == '\n') { line++; col = 0 }
                            advance()
                        }
                        if (pos < src.length) { advance(); advance() }
                    }
                    c == '"' -> out.add(readString())
                    c.isDigit() -> out.add(readNumber())
                    c.isLetter() || c == '_' -> out.add(readIdent())
                    else -> out.add(readSymbol())
                }
            }
            out.add(Token(TokType.EOF, "", line, col))
            return out
        }

        private fun advance(): Char {
            val ch = src[pos++]
            col++
            return ch
        }

        private fun peek(offset: Int): Char = if (pos + offset < src.length) src[pos + offset] else '\u0000'

        private fun readString(): Token {
            val startCol = col
            advance() // '"'
            val sb = StringBuilder()
            while (pos < src.length && src[pos] != '"') {
                val ch = advance()
                if (ch == '\\' && pos < src.length) {
                    when (val esc = advance()) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            if (pos >= src.length) throw ScriptSyntaxException("Unterminated string literal", line, startCol)
            advance() // closing '"'
            return Token(TokType.STRING, sb.toString(), line, startCol)
        }

        private fun readNumber(): Token {
            val startCol = col
            val sb = StringBuilder()
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) {
                sb.append(advance())
            }
            if (pos < src.length && (src[pos] == 'f' || src[pos] == 'F' || src[pos] == 'd' || src[pos] == 'D')) {
                advance()
            }
            return Token(TokType.NUMBER, sb.toString(), line, startCol)
        }

        private fun readIdent(): Token {
            val startCol = col
            val sb = StringBuilder()
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) {
                sb.append(advance())
            }
            return Token(TokType.IDENT, sb.toString(), line, startCol)
        }

        private fun readSymbol(): Token {
            val startCol = col
            val two = if (pos + 1 < src.length) "${src[pos]}${src[pos + 1]}" else ""
            if (two in setOf("==", "!=", "<=", ">=", "&&", "||", "+=", "-=", "*=", "/=")) {
                advance(); advance()
                return Token(TokType.SYMBOL, two, line, startCol)
            }
            return Token(TokType.SYMBOL, advance().toString(), line, startCol)
        }
    }

    // ---- Parser ----

    private class ScriptParser(private val tokens: List<Token>) {
        private var pos = 0

        private fun cur(): Token = tokens[pos]
        private fun peek(offset: Int): Token = tokens.getOrElse(pos + offset) { tokens.last() }
        private fun consume(): Token = tokens[pos++]
        private fun matchSymbol(s: String): Boolean {
            if (cur().type == TokType.SYMBOL && cur().text == s) { pos++; return true }
            return false
        }
        private fun expectSymbol(s: String) {
            if (!matchSymbol(s)) {
                throw ScriptSyntaxException("Expected '$s' but found '${cur().text}'", cur().line, cur().col)
            }
        }

        private val typeKeywords = setOf("int", "float", "double", "boolean", "String", "var", "void")
        private val modifiers = setOf("public", "private", "protected", "static", "final", "override")

        fun parseScript(): CompiledScript {
            // Skip package/import statements & annotations
            while (cur().type != TokType.EOF) {
                if (cur().text == "package" || cur().text == "import") {
                    while (cur().type != TokType.EOF && cur().text != ";") consume()
                    matchSymbol(";")
                } else if (cur().text == "@") {
                    consume()
                    if (cur().type == TokType.IDENT) consume()
                } else {
                    break
                }
            }

            while (cur().text in modifiers) consume()

            var className = "AnonymousScript"
            if (cur().text == "class") {
                consume()
                if (cur().type == TokType.IDENT) className = consume().text
                if (cur().text == "extends") {
                    consume()
                    if (cur().type == TokType.IDENT) consume()
                }
                if (cur().text == "implements") {
                    consume()
                    while (cur().type != TokType.EOF && cur().text != "{") consume()
                }
                expectSymbol("{")
            }

            val fields = LinkedHashMap<String, Any>()
            val methods = LinkedHashMap<String, ParsedMethod>()

            while (cur().type != TokType.EOF && cur().text != "}") {
                if (cur().text == "@") {
                    consume()
                    if (cur().type == TokType.IDENT) consume()
                    continue
                }
                while (cur().text in modifiers) consume()
                if (cur().text == "}") break

                if (cur().type == TokType.IDENT && (cur().text in typeKeywords || peek(1).type == TokType.IDENT)) {
                    val typeName = consume().text
                    val memberName = consume().text
                    if (matchSymbol("(")) {
                        val params = mutableListOf<String>()
                        if (!matchSymbol(")")) {
                            do {
                                // param type + param name
                                if (cur().type == TokType.IDENT) consume()
                                if (cur().type == TokType.IDENT) params.add(consume().text)
                            } while (matchSymbol(","))
                            expectSymbol(")")
                        }
                        val body = parseBlock()
                        methods[memberName] = ParsedMethod(memberName, params, body)
                    } else {
                        val defaultVal: Any = when (typeName) {
                            "boolean" -> false
                            "String" -> ""
                            else -> 0.0
                        }
                        var initVal: Any = defaultVal
                        if (matchSymbol("=")) {
                            val expr = parseExpr()
                            initVal = evalConst(expr) ?: defaultVal
                        }
                        matchSymbol(";")
                        fields[memberName] = initVal
                    }
                } else {
                    consume()
                }
            }
            matchSymbol("}")
            return CompiledScript(className, fields, methods)
        }

        private fun evalConst(expr: Expr): Any? = when (expr) {
            is Expr.NumberLit -> expr.value
            is Expr.StringLit -> expr.value
            is Expr.BoolLit -> expr.value
            is Expr.Unary -> if (expr.op == "-") (evalConst(expr.right) as? Double)?.let { -it } else null
            else -> null
        }

        private fun parseBlock(): List<Stmt> {
            expectSymbol("{")
            val stmts = mutableListOf<Stmt>()
            while (cur().type != TokType.EOF && cur().text != "}") {
                stmts.add(parseStmt())
            }
            expectSymbol("}")
            return stmts
        }

        private fun parseStmt(): Stmt {
            if (cur().type == TokType.IDENT && cur().text == "if") {
                consume()
                expectSymbol("(")
                val cond = parseExpr()
                expectSymbol(")")
                val thenBranch = if (cur().text == "{") parseBlock() else listOf(parseStmt())
                val elseBranch = if (cur().type == TokType.IDENT && cur().text == "else") {
                    consume()
                    if (cur().text == "{") parseBlock() else listOf(parseStmt())
                } else {
                    emptyList()
                }
                return Stmt.IfStmt(cond, thenBranch, elseBranch)
            }
            if (cur().type == TokType.IDENT && cur().text == "while") {
                consume()
                expectSymbol("(")
                val cond = parseExpr()
                expectSymbol(")")
                val body = if (cur().text == "{") parseBlock() else listOf(parseStmt())
                return Stmt.WhileStmt(cond, body)
            }
            if (cur().type == TokType.IDENT && cur().text == "return") {
                consume()
                val value = if (cur().text != ";") parseExpr() else null
                matchSymbol(";")
                return Stmt.ReturnStmt(value)
            }
            if (cur().type == TokType.IDENT && cur().text in typeKeywords && peek(1).type == TokType.IDENT) {
                consume() // type
                val name = consume().text
                val init = if (matchSymbol("=")) parseExpr() else null
                matchSymbol(";")
                return Stmt.VarDecl(name, init)
            }
            if (cur().type == TokType.IDENT && peek(1).text in setOf("=", "+=", "-=", "*=", "/=")) {
                val name = consume().text
                val op = consume().text
                val value = parseExpr()
                matchSymbol(";")
                return Stmt.Assign(name, op, value)
            }
            val expr = parseExpr()
            matchSymbol(";")
            return Stmt.ExprStmt(expr)
        }

        private fun parseExpr(): Expr = parseOr()

        private fun parseOr(): Expr {
            var left = parseAnd()
            while (cur().text == "||") {
                val op = consume().text
                left = Expr.Binary(left, op, parseAnd())
            }
            return left
        }

        private fun parseAnd(): Expr {
            var left = parseEquality()
            while (cur().text == "&&") {
                val op = consume().text
                left = Expr.Binary(left, op, parseEquality())
            }
            return left
        }

        private fun parseEquality(): Expr {
            var left = parseComparison()
            while (cur().text == "==" || cur().text == "!=") {
                val op = consume().text
                left = Expr.Binary(left, op, parseComparison())
            }
            return left
        }

        private fun parseComparison(): Expr {
            var left = parseTerm()
            while (cur().text in setOf("<", "<=", ">", ">=")) {
                val op = consume().text
                left = Expr.Binary(left, op, parseTerm())
            }
            return left
        }

        private fun parseTerm(): Expr {
            var left = parseFactor()
            while (cur().text == "+" || cur().text == "-") {
                val op = consume().text
                left = Expr.Binary(left, op, parseFactor())
            }
            return left
        }

        private fun parseFactor(): Expr {
            var left = parseUnary()
            while (cur().text == "*" || cur().text == "/" || cur().text == "%") {
                val op = consume().text
                left = Expr.Binary(left, op, parseUnary())
            }
            return left
        }

        private fun parseUnary(): Expr {
            if (cur().text == "-" || cur().text == "!") {
                val op = consume().text
                return Expr.Unary(op, parseUnary())
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Expr {
            val tok = cur()
            return when (tok.type) {
                TokType.NUMBER -> { consume(); Expr.NumberLit(tok.text.toDouble()) }
                TokType.STRING -> { consume(); Expr.StringLit(tok.text) }
                TokType.IDENT -> {
                    consume()
                    when (tok.text) {
                        "true" -> Expr.BoolLit(true)
                        "false" -> Expr.BoolLit(false)
                        else -> {
                            if (matchSymbol(".")) {
                                val method = consume().text
                                if (matchSymbol("(")) {
                                    val args = parseArgs()
                                    Expr.Call(tok.text, method, args)
                                } else {
                                    Expr.Call(tok.text, method, emptyList())
                                }
                            } else if (matchSymbol("(")) {
                                val args = parseArgs()
                                Expr.Call(null, tok.text, args)
                            } else {
                                Expr.Ident(tok.text)
                            }
                        }
                    }
                }
                TokType.SYMBOL -> {
                    if (matchSymbol("(")) {
                        val inner = parseExpr()
                        expectSymbol(")")
                        inner
                    } else {
                        throw ScriptSyntaxException("Unexpected token '${tok.text}'", tok.line, tok.col)
                    }
                }
                TokType.EOF -> throw ScriptSyntaxException("Unexpected end of script", tok.line, tok.col)
            }
        }

        private fun parseArgs(): List<Expr> {
            val args = mutableListOf<Expr>()
            if (!matchSymbol(")")) {
                do {
                    args.add(parseExpr())
                } while (matchSymbol(","))
                expectSymbol(")")
            }
            return args
        }
    }

    private class ReturnSignal : RuntimeException()

    // ---- Sandboxed Evaluator ----

    private class Evaluator(
        private val fields: LinkedHashMap<String, Any>,
        private val ctx: ScriptContext,
        private val maxInstructions: Int,
    ) {
        var instructions: Int = 0
            private set

        private fun step() {
            instructions++
            if (instructions > maxInstructions) {
                throw IllegalStateException("Script exceeded sandbox instruction budget ($maxInstructions ops). Possible infinite loop.")
            }
        }

        fun execBlock(stmts: List<Stmt>, locals: MutableMap<String, Any>) {
            for (stmt in stmts) {
                execStmt(stmt, locals)
            }
        }

        private fun execStmt(stmt: Stmt, locals: MutableMap<String, Any>) {
            step()
            when (stmt) {
                is Stmt.VarDecl -> {
                    val v = stmt.init?.let { evalExpr(it, locals) } ?: 0.0
                    locals[stmt.name] = v
                }
                is Stmt.Assign -> {
                    val rhs = evalExpr(stmt.value, locals)
                    val curVal = lookup(stmt.name, locals)
                    val nextVal: Any = when (stmt.op) {
                        "=" -> rhs
                        "+=" -> if (curVal is String || rhs is String) "$curVal$rhs" else asDouble(curVal) + asDouble(rhs)
                        "-=" -> asDouble(curVal) - asDouble(rhs)
                        "*=" -> asDouble(curVal) * asDouble(rhs)
                        "/=" -> {
                            val d = asDouble(rhs)
                            if (abs(d) < 1e-9) 0.0 else asDouble(curVal) / d
                        }
                        else -> rhs
                    }
                    if (locals.containsKey(stmt.name)) {
                        locals[stmt.name] = nextVal
                    } else {
                        fields[stmt.name] = nextVal
                    }
                }
                is Stmt.ExprStmt -> evalExpr(stmt.expr, locals)
                is Stmt.IfStmt -> {
                    if (asBool(evalExpr(stmt.condition, locals))) {
                        execBlock(stmt.thenBranch, locals)
                    } else if (stmt.elseBranch.isNotEmpty()) {
                        execBlock(stmt.elseBranch, locals)
                    }
                }
                is Stmt.WhileStmt -> {
                    while (asBool(evalExpr(stmt.condition, locals))) {
                        step()
                        execBlock(stmt.body, locals)
                    }
                }
                is Stmt.ReturnStmt -> throw ReturnSignal()
            }
        }

        private fun lookup(name: String, locals: Map<String, Any>): Any {
            return locals[name] ?: fields[name] ?: 0.0
        }

        private fun evalExpr(expr: Expr, locals: MutableMap<String, Any>): Any {
            step()
            return when (expr) {
                is Expr.NumberLit -> expr.value
                is Expr.StringLit -> expr.value
                is Expr.BoolLit -> expr.value
                is Expr.Ident -> lookup(expr.name, locals)
                is Expr.Unary -> {
                    val v = evalExpr(expr.right, locals)
                    when (expr.op) {
                        "-" -> -asDouble(v)
                        "!" -> !asBool(v)
                        else -> v
                    }
                }
                is Expr.Binary -> {
                    if (expr.op == "&&") return asBool(evalExpr(expr.left, locals)) && asBool(evalExpr(expr.right, locals))
                    if (expr.op == "||") return asBool(evalExpr(expr.left, locals)) || asBool(evalExpr(expr.right, locals))
                    val l = evalExpr(expr.left, locals)
                    val r = evalExpr(expr.right, locals)
                    when (expr.op) {
                        "+" -> if (l is String || r is String) "$l$r" else asDouble(l) + asDouble(r)
                        "-" -> asDouble(l) - asDouble(r)
                        "*" -> asDouble(l) * asDouble(r)
                        "/" -> {
                            val rv = asDouble(r)
                            if (abs(rv) < 1e-9) 0.0 else asDouble(l) / rv
                        }
                        "%" -> asDouble(l) % asDouble(r).let { if (abs(it) < 1e-9) 1.0 else it }
                        "==" -> if (l is String || r is String) l.toString() == r.toString() else abs(asDouble(l) - asDouble(r)) < 1e-6
                        "!=" -> if (l is String || r is String) l.toString() != r.toString() else abs(asDouble(l) - asDouble(r)) >= 1e-6
                        "<" -> asDouble(l) < asDouble(r)
                        "<=" -> asDouble(l) <= asDouble(r)
                        ">" -> asDouble(l) > asDouble(r)
                        ">=" -> asDouble(l) >= asDouble(r)
                        else -> 0.0
                    }
                }
                is Expr.Call -> {
                    val args = expr.args.map { evalExpr(it, locals) }
                    dispatchCall(expr.receiver, expr.method, args)
                }
            }
        }

        private fun dispatchCall(receiver: String?, method: String, args: List<Any>): Any {
            fun argF(i: Int, def: Float = 0f): Float = args.getOrNull(i)?.let { asDouble(it).toFloat() } ?: def
            fun argS(i: Int, def: String = ""): String = args.getOrNull(i)?.toString() ?: def

            return when (receiver) {
                null -> when (method) {
                    "log", "print" -> { ctx.onLog(args.joinToString(" ")); 0.0 }
                    else -> 0.0
                }
                "transform" -> {
                    val t = ctx.gameObject.transform
                    when (method) {
                        "translate" -> {
                            t.position.x += argF(0)
                            t.position.y += argF(1)
                            t.position.z += argF(2)
                            0.0
                        }
                        "setPosition" -> {
                            t.position.x = argF(0)
                            t.position.y = argF(1)
                            t.position.z = argF(2, t.position.z)
                            0.0
                        }
                        "rotate" -> {
                            t.rotationEuler.x += argF(0)
                            t.rotationEuler.y += argF(1)
                            t.rotationEuler.z += argF(2)
                            0.0
                        }
                        "setRotation" -> {
                            t.rotationEuler.x = argF(0)
                            t.rotationEuler.y = argF(1)
                            t.rotationEuler.z = argF(2)
                            0.0
                        }
                        "setRotY" -> { t.rotationEuler.y = argF(0); 0.0 }
                        "setRotZ" -> { t.rotationEuler.z = argF(0); 0.0 }
                        "lookAt2D" -> {
                            val dx = argF(0) - t.position.x
                            val dy = argF(1) - t.position.y
                            t.rotationEuler.z = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                            0.0
                        }
                        "moveForward3D" -> {
                            val dist = argF(0)
                            val rad = Math.toRadians(t.rotationEuler.y.toDouble())
                            t.position.x -= sin(rad).toFloat() * dist
                            t.position.z -= cos(rad).toFloat() * dist
                            0.0
                        }
                        "setScale" -> {
                            t.scale.x = argF(0, 1f)
                            t.scale.y = argF(1, 1f)
                            t.scale.z = argF(2, 1f)
                            0.0
                        }
                        "getX" -> t.position.x.toDouble()
                        "getY" -> t.position.y.toDouble()
                        "getZ" -> t.position.z.toDouble()
                        "getRotX" -> t.rotationEuler.x.toDouble()
                        "getRotY" -> t.rotationEuler.y.toDouble()
                        "getRotZ" -> t.rotationEuler.z.toDouble()
                        else -> 0.0
                    }
                }
                "rigidbody" -> {
                    val rb = ctx.gameObject.getComponent<Rigidbody2DComponent>()
                    when (method) {
                        "setVelocity" -> {
                            val vx = argF(0)
                            val vy = argF(1)
                            rb?.linearVelocity?.x = vx
                            rb?.linearVelocity?.y = vy
                            ctx.physics2D?.setLinearVelocity(ctx.gameObject.id, vx, vy)
                            0.0
                        }
                        "applyImpulse" -> {
                            ctx.physics2D?.applyLinearImpulse(ctx.gameObject.id, argF(0), argF(1))
                            0.0
                        }
                        "getVelX" -> (rb?.linearVelocity?.x ?: 0f).toDouble()
                        "getVelY" -> (rb?.linearVelocity?.y ?: 0f).toDouble()
                        else -> 0.0
                    }
                }
                "rigidbody3D" -> {
                    val rb3 = ctx.gameObject.getComponent<Rigidbody3DComponent>()
                    when (method) {
                        "setVelocity" -> {
                            val v = Vec3(argF(0), argF(1), argF(2))
                            rb3?.linearVelocity = v
                            ctx.physics3D?.setVelocity(ctx.scene, ctx.gameObject.id, v)
                            0.0
                        }
                        "applyImpulse" -> {
                            ctx.physics3D?.applyImpulse(ctx.gameObject.id, Vec3(argF(0), argF(1), argF(2)))
                            0.0
                        }
                        "applyForce" -> {
                            ctx.physics3D?.applyForce(ctx.gameObject.id, Vec3(argF(0), argF(1), argF(2)))
                            0.0
                        }
                        "getVelX" -> (rb3?.linearVelocity?.x ?: 0f).toDouble()
                        "getVelY" -> (rb3?.linearVelocity?.y ?: 0f).toDouble()
                        "getVelZ" -> (rb3?.linearVelocity?.z ?: 0f).toDouble()
                        "isGrounded" -> ctx.physics3D?.isGrounded(ctx.gameObject.id) ?: false
                        else -> 0.0
                    }
                }
                "input" -> when (method) {
                    "getAxisX" -> ctx.input.axisX.toDouble()
                    "getAxisY" -> ctx.input.axisY.toDouble()
                    "isJumpPressed" -> ctx.input.jumpPressed
                    "isActionPressed" -> ctx.input.actionPressed
                    "isPointerDown" -> ctx.input.pointerDown
                    "getPointerX" -> ctx.input.pointerWorldPos.x.toDouble()
                    "getPointerY" -> ctx.input.pointerWorldPos.y.toDouble()
                    else -> 0.0
                }
                "audio" -> when (method) {
                    "play" -> {
                        val src = ctx.gameObject.getComponent<AudioSourceComponent>()
                        if (src != null && src.audioAssetPath.isNotBlank()) {
                            if (src.isMusic) ctx.audio?.playMusic(src.audioAssetPath, src.volume, src.loop)
                            else if (src.spatial3D) ctx.audio?.playSpatialForObject(
                                objectId = ctx.gameObject.id,
                                assetPath = src.audioAssetPath,
                                sourcePos = ctx.gameObject.transform.position,
                                volume = src.volume,
                                pitch = src.pitch,
                                minDistance = src.minDistance,
                                maxDistance = src.maxDistance,
                                rolloff = src.rolloffFactor,
                                bus = src.bus,
                                loop = src.loop,
                            )
                            else ctx.audio?.playSound(src.audioAssetPath, src.volume, src.pitch, src.loop)
                        }
                        0.0
                    }
                    "playSound" -> { ctx.audio?.playSound(argS(0), argF(1, 1f), argF(2, 1f), false); 0.0 }
                    "playSpatial3D" -> {
                        ctx.audio?.playSoundSpatial3D(
                            assetPath = argS(0),
                            sourcePos = ctx.gameObject.transform.position,
                            volume = argF(1, 1f),
                            pitch = argF(2, 1f),
                            loop = false,
                        )
                        0.0
                    }
                    "setPitch" -> {
                        val p = argF(0, 1f).coerceIn(0.4f, 2.5f)
                        ctx.gameObject.getComponent<AudioSourceComponent>()?.pitch = p
                        ctx.audio?.setLoopingPitch(ctx.gameObject.id, p)
                        0.0
                    }
                    "playMusic" -> { ctx.audio?.playMusic(argS(0), argF(1, 1f), true); 0.0 }
                    "stopAll" -> { ctx.audio?.stopAll(); 0.0 }
                    else -> 0.0
                }
                "animator" -> {
                    val twin = ctx.gameObject.getComponent<AnimatorComponent>()
                    val skeletal = ctx.gameObject.getComponent<SkeletalAnimatorComponent>()
                    when (method) {
                        // Named clip with a cross-fade (3D rig first, then the 2D timeline animator).
                        "play", "playClip" -> {
                            if (skeletal != null) {
                                skeletal.defaultClip = argS(0)
                                skeletal.isPlaying = true
                            } else if (twin != null) {
                                twin.defaultClipName = argS(0)
                                twin.isPlaying = true
                            }
                            1.0
                        }
                        "pause" -> {
                            skeletal?.isPlaying = false
                            twin?.isPlaying = false
                            0.0
                        }
                        "resume" -> {
                            skeletal?.isPlaying = true
                            twin?.isPlaying = true
                            0.0
                        }
                        "setSpeed" -> {
                            skeletal?.speed = argF(0, 1f)
                            twin?.speed = argF(0, 1f)
                            0.0
                        }
                        "getSpeed" -> (skeletal?.speed ?: twin?.speed ?: 1f).toDouble()
                        "setLoop" -> {
                            val looping = argF(0, 1f) > 0.5f
                            skeletal?.loop = looping
                            twin?.loop = looping
                            0.0
                        }
                        "getClipName" -> skeletal?.defaultClip ?: twin?.defaultClipName ?: ""
                        "isPlaying" -> if (skeletal?.isPlaying == true || twin?.isPlaying == true) 1.0 else 0.0
                        "hasClips" -> if (skeletal?.hasClips == true) 1.0 else 0.0
                        else -> 0.0
                    }
                }
                "scene" -> when (method) {
                    "loadScene" -> { ctx.onLoadScene(argS(0)); 0.0 }
                    "findExists" -> ctx.scene.findByName(argS(0)) != null
                    "getObjectName" -> ctx.gameObject.name
                    "getObjectX" -> (ctx.scene.findByName(argS(0))?.transform?.position?.x ?: 0f).toDouble()
                    "getObjectY" -> (ctx.scene.findByName(argS(0))?.transform?.position?.y ?: 0f).toDouble()
                    "getObjectZ" -> (ctx.scene.findByName(argS(0))?.transform?.position?.z ?: 0f).toDouble()
                    "setObjectPos" -> {
                        ctx.scene.findByName(argS(0))?.transform?.position = Vec3(argF(1), argF(2), argF(3))
                        0.0
                    }
                    "setObjectRotY" -> {
                        ctx.scene.findByName(argS(0))?.transform?.rotationEuler?.y = argF(1)
                        0.0
                    }
                    "setObjectActive" -> {
                        ctx.scene.findByName(argS(0))?.active = asBool(args.getOrNull(1) ?: true)
                        0.0
                    }
                    "distanceTo" -> {
                        val other = ctx.scene.findByName(argS(0))
                        if (other == null) 9999.0
                        else ctx.gameObject.transform.position.distanceTo(other.transform.position).toDouble()
                    }
                    "setCamera3D" -> {
                        ctx.onSetCamera3D?.invoke(argF(0), argF(1), argF(2), argF(3), argF(4), argF(5))
                        0.0
                    }
                    "setHudText" -> {
                        ctx.onHudText?.invoke(argS(0))
                        0.0
                    }
                    else -> 0.0
                }
                "Math" -> when (method) {
                    "sin" -> sin(asDouble(args.getOrNull(0) ?: 0.0))
                    "cos" -> cos(asDouble(args.getOrNull(0) ?: 0.0))
                    "atan2" -> atan2(asDouble(args.getOrNull(0) ?: 0.0), asDouble(args.getOrNull(1) ?: 0.0))
                    "abs" -> abs(asDouble(args.getOrNull(0) ?: 0.0))
                    "floor" -> floor(asDouble(args.getOrNull(0) ?: 0.0))
                    "sqrt" -> sqrt(max(0.0, asDouble(args.getOrNull(0) ?: 0.0)))
                    "min" -> min(asDouble(args.getOrNull(0) ?: 0.0), asDouble(args.getOrNull(1) ?: 0.0))
                    "max" -> max(asDouble(args.getOrNull(0) ?: 0.0), asDouble(args.getOrNull(1) ?: 0.0))
                    "clamp" -> MathUtil.clamp(argF(0), argF(1), argF(2)).toDouble()
                    "rad" -> Math.toRadians(asDouble(args.getOrNull(0) ?: 0.0))
                    "deg" -> Math.toDegrees(asDouble(args.getOrNull(0) ?: 0.0))
                    else -> 0.0
                }
                else -> 0.0
            }
        }

        private fun asDouble(v: Any): Double = when (v) {
            is Number -> v.toDouble()
            is Boolean -> if (v) 1.0 else 0.0
            is String -> v.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }

        private fun asBool(v: Any): Boolean = when (v) {
            is Boolean -> v
            is Number -> abs(v.toDouble()) > 1e-6
            is String -> v.isNotEmpty() && !v.equals("false", ignoreCase = true)
            else -> false
        }
    }
}
