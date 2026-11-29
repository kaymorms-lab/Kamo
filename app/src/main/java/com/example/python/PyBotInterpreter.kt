package com.example.python

import com.example.telegram.TelegramIncomingMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

data class PyValidationResult(
  val isValid: Boolean,
  val errorLine: Int? = null,
  val errorMessage: String? = null,
  val handlerCount: Int = 0,
)

data class PyOutgoingReply(
  val chatId: Long,
  val replyToMessageId: Long?,
  val text: String,
)

data class PyExecutionResult(
  val success: Boolean,
  val replies: List<PyOutgoingReply>,
  val stdoutLines: List<String>,
  val matchedHandler: String? = null,
  val errorMessage: String? = null,
)

private sealed interface ExecSignal {
  data class Return(val value: Any?) : ExecSignal
  data object Break : ExecSignal
  data object Continue : ExecSignal
}

class PyBotInterpreter {
  fun validate(script: String): PyValidationResult {
    if (script.isBlank()) {
      return PyValidationResult(isValid = false, errorLine = 1, errorMessage = "Script cannot be empty")
    }
    return try {
      val stmts = PyParser.parse(script)
      val handlers = stmts.filterIsInstance<PyFuncDef>().count { it.decorators.isNotEmpty() || it.name == "handle_message" }
      PyValidationResult(isValid = true, handlerCount = handlers)
    } catch (e: PySyntaxException) {
      PyValidationResult(isValid = false, errorLine = e.lineNumber, errorMessage = e.message)
    } catch (e: Exception) {
      PyValidationResult(isValid = false, errorLine = 1, errorMessage = e.message ?: "Syntax error")
    }
  }

  fun executeMessage(
    script: String,
    message: TelegramIncomingMessage,
    botUsername: String = "pybot",
  ): PyExecutionResult {
    val stdout = mutableListOf<String>()
    val replies = mutableListOf<PyOutgoingReply>()

    val stmts =
      try {
        PyParser.parse(script)
      } catch (e: Exception) {
        return PyExecutionResult(
          success = false,
          replies = emptyList(),
          stdoutLines = stdout,
          errorMessage = e.message ?: "Syntax error",
        )
      }

    val globals = mutableMapOf<String, Any?>()
    val functions = mutableMapOf<String, PyFuncDef>()

    val msgMap = createMessageObject(message)
    globals["bot_username"] = botUsername

    val ctx = RuntimeContext(globals, functions, stdout, replies, message)

    return try {
      // Execute top-level statements and register functions
      for (stmt in stmts) {
        when (stmt) {
          is PyFuncDef -> functions[stmt.name] = stmt
          is PyImportStmt -> Unit
          else -> {
            val sig = execStmt(stmt, globals, ctx)
            if (sig is ExecSignal.Return) break
          }
        }
      }

      // Find matching handler in declaration order
      val handlerFuncs = stmts.filterIsInstance<PyFuncDef>()
      val matched =
        handlerFuncs.firstOrNull { fn -> matchesDecorators(fn, message.text, globals, ctx) }
          ?: functions["handle_message"]

      if (matched == null) {
        return PyExecutionResult(
          success = true,
          replies = replies,
          stdoutLines = stdout,
          matchedHandler = null,
        )
      }

      val localScope = HashMap(globals)
      if (matched.params.isNotEmpty()) {
        localScope[matched.params.first()] = msgMap
      } else {
        localScope["message"] = msgMap
      }
      localScope["message"] = msgMap

      for (stmt in matched.body) {
        val sig = execStmt(stmt, localScope, ctx)
        if (sig is ExecSignal.Return) break
      }

      PyExecutionResult(
        success = true,
        replies = replies,
        stdoutLines = stdout,
        matchedHandler = matched.name,
      )
    } catch (e: Exception) {
      PyExecutionResult(
        success = false,
        replies = replies,
        stdoutLines = stdout,
        errorMessage = e.message ?: "Runtime error",
      )
    }
  }

  private fun createMessageObject(msg: TelegramIncomingMessage): Map<String, Any?> {
    val chatObj =
      mapOf(
        "id" to msg.chatId,
        "title" to msg.chatTitle,
      )
    val userObj =
      mapOf(
        "id" to msg.fromUserId,
        "first_name" to msg.fromFirstName,
        "username" to msg.fromUsername,
      )
    return mapOf(
      "message_id" to msg.messageId,
      "text" to msg.text,
      "chat" to chatObj,
      "from_user" to userObj,
      "from" to userObj,
    )
  }

  private fun matchesDecorators(
    fn: PyFuncDef,
    text: String,
    scope: MutableMap<String, Any?>,
    ctx: RuntimeContext,
  ): Boolean {
    if (fn.decorators.isEmpty()) return false
    val trimmed = text.trim()
    val commandToken =
      if (trimmed.startsWith("/")) {
        trimmed.removePrefix("/").substringBefore(" ").substringBefore("@").lowercase(Locale.ROOT)
      } else {
        null
      }

    for (dec in fn.decorators) {
      if (dec.contains("message_handler")) {
        val argsRaw = dec.substringAfter("(", "").substringBeforeLast(")", "").trim()
        if (argsRaw.isBlank()) return true

        val commandsMatch = Regex("""commands\s*=\s*\[([^\]]*)]""").find(argsRaw)
        if (commandsMatch != null) {
          val cmdListRaw = commandsMatch.groupValues[1]
          val cmds =
            Regex("""['"]([a-zA-Z0-9_]+)['"]""")
              .findAll(cmdListRaw)
              .map { it.groupValues[1].lowercase(Locale.ROOT) }
              .toList()
          if (commandToken != null && commandToken in cmds) return true
          continue
        }

        val funcMatch = Regex("""func\s*=\s*lambda\s+[a-zA-Z_][a-zA-Z0-9_]*\s*:\s*(.+)""").find(argsRaw)
        if (funcMatch != null) {
          val lambdaParam = Regex("""func\s*=\s*lambda\s+([a-zA-Z_][a-zA-Z0-9_]*)""").find(argsRaw)?.groupValues?.get(1) ?: "m"
          val lambdaBody = funcMatch.groupValues[1].trim()
          val lambdaScope = HashMap(scope)
          lambdaScope[lambdaParam] = createMessageObject(ctx.message)
          val result = evalExpr(lambdaBody, lambdaScope, ctx)
          if (isTruthy(result)) return true
          continue
        }

        // Fallback catch-all decorator
        if (!argsRaw.contains("commands")) return true
      }
    }
    return false
  }

  private class RuntimeContext(
    val globals: MutableMap<String, Any?>,
    val functions: MutableMap<String, PyFuncDef>,
    val stdout: MutableList<String>,
    val replies: MutableList<PyOutgoingReply>,
    val message: TelegramIncomingMessage,
  ) {
    var steps: Int = 0

    fun tick(line: Int) {
      steps++
      if (steps > 10_000) {
        throw IllegalStateException("Line $line: Execution step limit exceeded (possible infinite loop)")
      }
    }
  }

  private fun execStmt(
    stmt: PyStmt,
    scope: MutableMap<String, Any?>,
    ctx: RuntimeContext,
  ): ExecSignal? {
    ctx.tick(stmt.line)
    return when (stmt) {
      is PyImportStmt, is PyPassStmt -> null
      is PyBreakStmt -> ExecSignal.Break
      is PyContinueStmt -> ExecSignal.Continue
      is PyReturnStmt -> ExecSignal.Return(stmt.expr?.let { evalExpr(it, scope, ctx) })
      is PyFuncDef -> {
        ctx.functions[stmt.name] = stmt
        null
      }
      is PyAssignStmt -> {
        val rhsVal = evalExpr(stmt.expr, scope, ctx)
        val newVal =
          when (stmt.op) {
            "=" -> rhsVal
            "+=" -> applyBinaryOp(scope[stmt.target], "+", rhsVal, stmt.line)
            "-=" -> applyBinaryOp(scope[stmt.target], "-", rhsVal, stmt.line)
            "*=" -> applyBinaryOp(scope[stmt.target], "*", rhsVal, stmt.line)
            else -> rhsVal
          }
        scope[stmt.target] = newVal
        null
      }
      is PyExprStmt -> {
        evalExpr(stmt.expr, scope, ctx)
        null
      }
      is PyIfStmt -> {
        for (branch in stmt.branches) {
          if (isTruthy(evalExpr(branch.condition, scope, ctx))) {
            for (s in branch.body) {
              val sig = execStmt(s, scope, ctx)
              if (sig != null) return sig
            }
            return null
          }
        }
        for (s in stmt.elseBody) {
          val sig = execStmt(s, scope, ctx)
          if (sig != null) return sig
        }
        null
      }
      is PyForStmt -> {
        val iterable = evalExpr(stmt.iterableExpr, scope, ctx)
        val items: List<Any?> =
          when (iterable) {
            is List<*> -> iterable
            is String -> iterable.map { it.toString() }
            is Map<*, *> -> iterable.keys.toList()
            else -> throw IllegalArgumentException("Line ${stmt.line}: Object is not iterable")
          }
        for (item in items) {
          ctx.tick(stmt.line)
          scope[stmt.varName] = item
          for (s in stmt.body) {
            val sig = execStmt(s, scope, ctx)
            when (sig) {
              ExecSignal.Break -> return null
              ExecSignal.Continue -> break
              is ExecSignal.Return -> return sig
              null -> Unit
            }
          }
        }
        null
      }
      is PyWhileStmt -> {
        while (isTruthy(evalExpr(stmt.condition, scope, ctx))) {
          ctx.tick(stmt.line)
          for (s in stmt.body) {
            val sig = execStmt(s, scope, ctx)
            when (sig) {
              ExecSignal.Break -> return null
              ExecSignal.Continue -> break
              is ExecSignal.Return -> return sig
              null -> Unit
            }
          }
        }
        null
      }
    }
  }

  private fun evalExpr(raw: String, scope: MutableMap<String, Any?>, ctx: RuntimeContext): Any? {
    val expr = raw.trim()
    if (expr.isEmpty()) return null

    // Strip redundant outer parentheses
    if (hasEnclosingParens(expr)) {
      return evalExpr(expr.substring(1, expr.length - 1), scope, ctx)
    }

    // Boolean operators: or, and, not
    splitTopLevelKeyword(expr, " or ")?.let { (left, right) ->
      val lv = evalExpr(left, scope, ctx)
      return if (isTruthy(lv)) lv else evalExpr(right, scope, ctx)
    }
    splitTopLevelKeyword(expr, " and ")?.let { (left, right) ->
      val lv = evalExpr(left, scope, ctx)
      return if (!isTruthy(lv)) lv else evalExpr(right, scope, ctx)
    }
    if (expr.startsWith("not ")) {
      return !isTruthy(evalExpr(expr.removePrefix("not "), scope, ctx))
    }

    // Comparisons
    val compOps = listOf(" not in ", " in ", "==", "!=", "<=", ">=", "<", ">")
    for (op in compOps) {
      val idx = findTopLevelOp(expr, op)
      if (idx > 0) {
        val left = evalExpr(expr.substring(0, idx), scope, ctx)
        val right = evalExpr(expr.substring(idx + op.length), scope, ctx)
        return evalComparison(left, op.trim(), right)
      }
    }

    // Addition / Subtraction (right-to-left scan for lowest precedence left-associative)
    findTopLevelAddSub(expr)?.let { (idx, op) ->
      val left = evalExpr(expr.substring(0, idx), scope, ctx)
      val right = evalExpr(expr.substring(idx + 1), scope, ctx)
      return applyBinaryOp(left, op.toString(), right, 0)
    }

    // Multiplication / Division / Modulo
    findTopLevelMulDiv(expr)?.let { (idx, op) ->
      val left = evalExpr(expr.substring(0, idx), scope, ctx)
      val right = evalExpr(expr.substring(idx + op.length), scope, ctx)
      return applyBinaryOp(left, op, right, 0)
    }

    // Unary minus
    if (expr.startsWith("-") && !expr.startsWith("--")) {
      val v = evalExpr(expr.substring(1), scope, ctx)
      return when (v) {
        is Long -> -v
        is Double -> -v
        else -> 0L
      }
    }

    // Literals
    when (expr) {
      "True" -> return true
      "False" -> return false
      "None" -> return null
    }
    expr.toLongOrNull()?.let { return it }
    expr.toDoubleOrNull()?.let { return it }

    // String / f-string literals
    if (isStringLiteral(expr)) {
      return evalStringLiteral(expr, scope, ctx)
    }

    // List literal
    if (expr.startsWith("[") && expr.endsWith("]") && hasMatchingClose(expr, 0, '[', ']')) {
      val inner = expr.substring(1, expr.length - 1).trim()
      if (inner.isEmpty()) return mutableListOf<Any?>()
      return splitTopLevelArgs(inner).map { evalExpr(it, scope, ctx) }.toMutableList()
    }

    // Dict literal
    if (expr.startsWith("{") && expr.endsWith("}") && hasMatchingClose(expr, 0, '{', '}')) {
      val inner = expr.substring(1, expr.length - 1).trim()
      val map = linkedMapOf<Any?, Any?>()
      if (inner.isNotEmpty()) {
        for (entry in splitTopLevelArgs(inner)) {
          val colonIdx = findTopLevelOp(entry, ":")
          if (colonIdx > 0) {
            val k = evalExpr(entry.substring(0, colonIdx), scope, ctx)
            val v = evalExpr(entry.substring(colonIdx + 1), scope, ctx)
            map[k] = v
          }
        }
      }
      return map
    }

    // Postfix chain: identifier / call / attribute / indexing
    return evalPostfixChain(expr, scope, ctx)
  }

  private fun evalPostfixChain(expr: String, scope: MutableMap<String, Any?>, ctx: RuntimeContext): Any? {
    // Parse base token
    var idx = 0
    val base: Any?
    val firstChar = expr[0]
    if (firstChar == '"' || firstChar == '\'' || ((firstChar == 'f' || firstChar == 'F') && expr.length > 1 && (expr[1] == '"' || expr[1] == '\''))) {
      val strEnd = findStringLiteralEnd(expr, 0)
      base = evalStringLiteral(expr.substring(0, strEnd), scope, ctx)
      idx = strEnd
    } else if (firstChar == '(' || firstChar == '[') {
      val closeChar = if (firstChar == '(') ')' else ']'
      val end = findMatchingIndex(expr, 0, firstChar, closeChar)
      base = evalExpr(expr.substring(0, end + 1), scope, ctx)
      idx = end + 1
    } else {
      while (idx < expr.length && (expr[idx].isLetterOrDigit() || expr[idx] == '_')) idx++
      val name = expr.substring(0, idx)
      // Check direct builtin or function call
      if (idx < expr.length && expr[idx] == '(') {
        val endParen = findMatchingIndex(expr, idx, '(', ')')
        val argsRaw = expr.substring(idx + 1, endParen)
        val args = if (argsRaw.isBlank()) emptyList() else splitTopLevelArgs(argsRaw).map { evalExpr(it, scope, ctx) }
        val callResult = invokeTopLevelFunction(name, args, scope, ctx)
        idx = endParen + 1
        return continuePostfix(callResult, expr, idx, scope, ctx)
      }
      base =
        when (name) {
          "bot", "random", "datetime" -> PyNamespace(name)
          else -> scope[name]
        }
    }
    return continuePostfix(base, expr, idx, scope, ctx)
  }

  private data class PyNamespace(val name: String)

  private fun continuePostfix(
    current: Any?,
    expr: String,
    startIdx: Int,
    scope: MutableMap<String, Any?>,
    ctx: RuntimeContext,
  ): Any? {
    var value = current
    var idx = startIdx
    while (idx < expr.length) {
      when (expr[idx]) {
        '.' -> {
          idx++
          val attrStart = idx
          while (idx < expr.length && (expr[idx].isLetterOrDigit() || expr[idx] == '_')) idx++
          val attr = expr.substring(attrStart, idx)
          if (idx < expr.length && expr[idx] == '(') {
            val endParen = findMatchingIndex(expr, idx, '(', ')')
            val argsRaw = expr.substring(idx + 1, endParen)
            val args = if (argsRaw.isBlank()) emptyList() else splitTopLevelArgs(argsRaw).map { evalExpr(it, scope, ctx) }
            value = invokeMethod(value, attr, args, ctx)
            idx = endParen + 1
          } else {
            value = accessAttribute(value, attr)
          }
        }
        '[' -> {
          val endBracket = findMatchingIndex(expr, idx, '[', ']')
          val keyExpr = expr.substring(idx + 1, endBracket).trim()
          val keyVal = evalExpr(keyExpr, scope, ctx)
          value =
            when (value) {
              is Map<*, *> -> value[keyVal]
              is List<*> -> {
                val i = (keyVal as? Number)?.toInt() ?: 0
                val norm = if (i < 0) value.size + i else i
                value.getOrNull(norm)
              }
              is String -> {
                val i = (keyVal as? Number)?.toInt() ?: 0
                val norm = if (i < 0) value.length + i else i
                value.getOrNull(norm)?.toString()
              }
              else -> null
            }
          idx = endBracket + 1
        }
        else -> idx++
      }
    }
    return value
  }

  private fun accessAttribute(target: Any?, attr: String): Any? {
    return when (target) {
      is Map<*, *> -> target[attr]
      else -> null
    }
  }

  private fun invokeTopLevelFunction(
    name: String,
    args: List<Any?>,
    scope: MutableMap<String, Any?>,
    ctx: RuntimeContext,
  ): Any? {
    ctx.functions[name]?.let { fn ->
      val fnScope = HashMap(ctx.globals)
      fn.params.forEachIndexed { index, param ->
        if (index < args.size) fnScope[param] = args[index]
      }
      for (s in fn.body) {
        val sig = execStmt(s, fnScope, ctx)
        if (sig is ExecSignal.Return) return sig.value
      }
      return null
    }

    return when (name) {
      "print" -> {
        ctx.stdout += args.joinToString(" ") { formatPyValue(it) }
        null
      }
      "len" -> {
        when (val arg = args.firstOrNull()) {
          is String -> arg.length.toLong()
          is Collection<*> -> arg.size.toLong()
          is Map<*, *> -> arg.size.toLong()
          else -> 0L
        }
      }
      "str" -> formatPyValue(args.firstOrNull())
      "int" -> {
        when (val arg = args.firstOrNull()) {
          is Number -> arg.toLong()
          is String -> arg.trim().toLongOrNull() ?: 0L
          is Boolean -> if (arg) 1L else 0L
          else -> 0L
        }
      }
      "float" -> {
        when (val arg = args.firstOrNull()) {
          is Number -> arg.toDouble()
          is String -> arg.trim().toDoubleOrNull() ?: 0.0
          else -> 0.0
        }
      }
      "bool" -> isTruthy(args.firstOrNull())
      "abs" -> {
        when (val arg = args.firstOrNull()) {
          is Long -> abs(arg)
          is Double -> abs(arg)
          else -> 0L
        }
      }
      "round" -> {
        when (val arg = args.firstOrNull()) {
          is Double -> arg.roundToLong()
          is Long -> arg
          else -> 0L
        }
      }
      "min" -> args.filterIsInstance<Number>().minByOrNull { it.toDouble() }
      "max" -> args.filterIsInstance<Number>().maxByOrNull { it.toDouble() }
      "range" -> {
        val start = if (args.size >= 2) (args[0] as? Number)?.toLong() ?: 0L else 0L
        val end = if (args.size >= 2) (args[1] as? Number)?.toLong() ?: 0L else (args.firstOrNull() as? Number)?.toLong() ?: 0L
        val step = if (args.size >= 3) (args[2] as? Number)?.toLong() ?: 1L else 1L
        val out = mutableListOf<Long>()
        if (step > 0) {
          var cur = start
          while (cur < end && out.size < 2000) {
            out += cur
            cur += step
          }
        }
        out
      }
      "sorted" -> {
        val list = args.firstOrNull() as? List<*> ?: return emptyList<Any?>()
        list.sortedBy { formatPyValue(it) }
      }
      else -> throw IllegalArgumentException("Unknown function '$name'")
    }
  }

  private fun invokeMethod(
    target: Any?,
    method: String,
    args: List<Any?>,
    ctx: RuntimeContext,
  ): Any? {
    if (target is PyNamespace) {
      return when (target.name) {
        "bot" -> {
          when (method) {
            "reply_to" -> {
              val msgMap = args.getOrNull(0) as? Map<*, *>
              val chatId = ((msgMap?.get("chat") as? Map<*, *>)?.get("id") as? Number)?.toLong() ?: ctx.message.chatId
              val msgId = (msgMap?.get("message_id") as? Number)?.toLong() ?: ctx.message.messageId
              val text = formatPyValue(args.getOrNull(1))
              ctx.replies += PyOutgoingReply(chatId, msgId, text)
              null
            }
            "send_message" -> {
              val chatId = (args.getOrNull(0) as? Number)?.toLong() ?: ctx.message.chatId
              val text = formatPyValue(args.getOrNull(1))
              ctx.replies += PyOutgoingReply(chatId, null, text)
              null
            }
            else -> null
          }
        }
        "random" -> {
          when (method) {
            "choice" -> {
              val list = args.firstOrNull() as? List<*>
              if (list.isNullOrEmpty()) null else list[Random.nextInt(list.size)]
            }
            "randint" -> {
              val a = (args.getOrNull(0) as? Number)?.toInt() ?: 0
              val b = (args.getOrNull(1) as? Number)?.toInt() ?: 1
              if (b >= a) Random.nextInt(a, b + 1).toLong() else a.toLong()
            }
            else -> null
          }
        }
        "datetime" -> {
          when (method) {
            "now" -> SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            else -> null
          }
        }
        else -> null
      }
    }

    if (target is Map<*, *> && (method == "reply" || method == "answer")) {
      val chatId = ((target["chat"] as? Map<*, *>)?.get("id") as? Number)?.toLong() ?: ctx.message.chatId
      val msgId = (target["message_id"] as? Number)?.toLong() ?: ctx.message.messageId
      val text = formatPyValue(args.firstOrNull())
      ctx.replies += PyOutgoingReply(chatId, msgId, text)
      return null
    }

    return when (target) {
      is String -> {
        when (method) {
          "lower" -> target.lowercase(Locale.ROOT)
          "upper" -> target.uppercase(Locale.ROOT)
          "strip" -> {
            val chars = args.firstOrNull()?.toString()?.toCharArray()
            if (chars != null) target.trim(*chars) else target.trim()
          }
          "lstrip" -> {
            val chars = args.firstOrNull()?.toString()?.toCharArray()
            if (chars != null) target.trimStart(*chars) else target.trimStart()
          }
          "rstrip" -> {
            val chars = args.firstOrNull()?.toString()?.toCharArray()
            if (chars != null) target.trimEnd(*chars) else target.trimEnd()
          }
          "split" -> {
            val sep = args.firstOrNull()?.toString()
            if (sep == null) target.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            else target.split(sep)
          }
          "replace" -> target.replace(args.getOrNull(0)?.toString().orEmpty(), args.getOrNull(1)?.toString().orEmpty())
          "startswith" -> target.startsWith(args.firstOrNull()?.toString().orEmpty())
          "endswith" -> target.endsWith(args.firstOrNull()?.toString().orEmpty())
          "isdigit" -> target.isNotEmpty() && target.all { it.isDigit() }
          "join" -> {
            val list = args.firstOrNull() as? List<*> ?: emptyList<Any?>()
            list.joinToString(target) { formatPyValue(it) }
          }
          else -> throw IllegalArgumentException("String has no method '$method'")
        }
      }
      is MutableList<*> -> {
        @Suppress("UNCHECKED_CAST")
        val mutable = target as MutableList<Any?>
        when (method) {
          "append" -> {
            mutable.add(args.firstOrNull())
            null
          }
          "pop" -> if (mutable.isNotEmpty()) mutable.removeAt(mutable.lastIndex) else null
          else -> null
        }
      }
      is Map<*, *> -> {
        when (method) {
          "get" -> target[args.getOrNull(0)] ?: args.getOrNull(1)
          "keys" -> target.keys.toList()
          "values" -> target.values.toList()
          else -> null
        }
      }
      else -> null
    }
  }

  private fun evalStringLiteral(expr: String, scope: MutableMap<String, Any?>, ctx: RuntimeContext): String {
    val isFString = (expr.startsWith("f\"") || expr.startsWith("f'") || expr.startsWith("F\"") || expr.startsWith("F'"))
    val rawLiteral = if (isFString) expr.substring(1) else expr
    val unquoted =
      when {
        rawLiteral.startsWith("\"\"\"") && rawLiteral.endsWith("\"\"\"") -> rawLiteral.substring(3, rawLiteral.length - 3)
        rawLiteral.startsWith("'''") && rawLiteral.endsWith("'''") -> rawLiteral.substring(3, rawLiteral.length - 3)
        else -> rawLiteral.substring(1, rawLiteral.length - 1)
      }
    val unescaped =
      unquoted
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\\"", "\"")
        .replace("\\'", "'")
        .replace("\\\\", "\\")

    if (!isFString) return unescaped

    val out = StringBuilder()
    var i = 0
    while (i < unescaped.length) {
      if (unescaped[i] == '{') {
        if (i + 1 < unescaped.length && unescaped[i + 1] == '{') {
          out.append('{')
          i += 2
          continue
        }
        val close = unescaped.indexOf('}', i + 1)
        if (close > i) {
          val innerExpr = unescaped.substring(i + 1, close).trim()
          out.append(formatPyValue(evalExpr(innerExpr, scope, ctx)))
          i = close + 1
          continue
        }
      } else if (unescaped[i] == '}' && i + 1 < unescaped.length && unescaped[i + 1] == '}') {
        out.append('}')
        i += 2
        continue
      }
      out.append(unescaped[i])
      i++
    }
    return out.toString()
  }

  private fun applyBinaryOp(left: Any?, op: String, right: Any?, line: Int): Any? {
    return when (op) {
      "+" -> {
        when {
          left is String || right is String -> "${formatPyValue(left)}${formatPyValue(right)}"
          left is Double || right is Double -> ((left as? Number)?.toDouble() ?: 0.0) + ((right as? Number)?.toDouble() ?: 0.0)
          left is Number && right is Number -> left.toLong() + right.toLong()
          left is List<*> && right is List<*> -> left + right
          else -> throw IllegalArgumentException("Line $line: Unsupported '+' operands")
        }
      }
      "-" -> {
        if (left is Double || right is Double) ((left as? Number)?.toDouble() ?: 0.0) - ((right as? Number)?.toDouble() ?: 0.0)
        else ((left as? Number)?.toLong() ?: 0L) - ((right as? Number)?.toLong() ?: 0L)
      }
      "*" -> {
        when {
          left is String && right is Number -> left.repeat(right.toInt().coerceIn(0, 500))
          left is Double || right is Double -> ((left as? Number)?.toDouble() ?: 0.0) * ((right as? Number)?.toDouble() ?: 0.0)
          else -> ((left as? Number)?.toLong() ?: 0L) * ((right as? Number)?.toLong() ?: 0L)
        }
      }
      "/" -> {
        val denom = (right as? Number)?.toDouble() ?: 0.0
        if (denom == 0.0) throw ArithmeticException("Division by zero")
        ((left as? Number)?.toDouble() ?: 0.0) / denom
      }
      "//" -> {
        val denom = (right as? Number)?.toLong() ?: 0L
        if (denom == 0L) throw ArithmeticException("Division by zero")
        ((left as? Number)?.toLong() ?: 0L) / denom
      }
      "%" -> {
        val denom = (right as? Number)?.toLong() ?: 0L
        if (denom == 0L) throw ArithmeticException("Modulo by zero")
        ((left as? Number)?.toLong() ?: 0L) % denom
      }
      else -> null
    }
  }

  private fun evalComparison(left: Any?, op: String, right: Any?): Boolean {
    return when (op) {
      "==" -> pyEquals(left, right)
      "!=" -> !pyEquals(left, right)
      "<" -> compareNumbersOrStrings(left, right) < 0
      "<=" -> compareNumbersOrStrings(left, right) <= 0
      ">" -> compareNumbersOrStrings(left, right) > 0
      ">=" -> compareNumbersOrStrings(left, right) >= 0
      "in" -> containsValue(right, left)
      "not in" -> !containsValue(right, left)
      else -> false
    }
  }

  private fun pyEquals(a: Any?, b: Any?): Boolean {
    if (a is Number && b is Number) return a.toDouble() == b.toDouble()
    return a == b
  }

  private fun compareNumbersOrStrings(a: Any?, b: Any?): Int {
    if (a is Number && b is Number) return a.toDouble().compareTo(b.toDouble())
    return formatPyValue(a).compareTo(formatPyValue(b))
  }

  private fun containsValue(container: Any?, element: Any?): Boolean {
    return when (container) {
      is String -> container.contains(formatPyValue(element))
      is List<*> -> container.any { pyEquals(it, element) }
      is Map<*, *> -> container.containsKey(element)
      else -> false
    }
  }

  private fun isTruthy(v: Any?): Boolean =
    when (v) {
      null -> false
      is Boolean -> v
      is Number -> v.toDouble() != 0.0
      is String -> v.isNotEmpty()
      is Collection<*> -> v.isNotEmpty()
      is Map<*, *> -> v.isNotEmpty()
      else -> true
    }

  private fun formatPyValue(v: Any?): String =
    when (v) {
      null -> "None"
      true -> "True"
      false -> "False"
      else -> v.toString()
    }

  // --- Lexical helpers for expressions ---

  private fun isStringLiteral(expr: String): Boolean {
    val f = expr.startsWith("f\"") || expr.startsWith("f'") || expr.startsWith("F\"") || expr.startsWith("F'")
    val body = if (f) expr.substring(1) else expr
    if (body.length < 2) return false
    if (body[0] != '"' && body[0] != '\'') return false
    val end = findStringLiteralEnd(expr, 0)
    return end == expr.length
  }

  private fun findStringLiteralEnd(expr: String, start: Int): Int {
    var i = start
    if (i < expr.length && (expr[i] == 'f' || expr[i] == 'F')) i++
    if (expr.startsWith("\"\"\"", i) || expr.startsWith("'''", i)) {
      val q = expr.substring(i, i + 3)
      val close = expr.indexOf(q, i + 3)
      return if (close >= 0) close + 3 else expr.length
    }
    val quote = expr[i]
    i++
    while (i < expr.length) {
      if (expr[i] == '\\') {
        i += 2
        continue
      }
      if (expr[i] == quote) return i + 1
      i++
    }
    return expr.length
  }

  private fun hasEnclosingParens(expr: String): Boolean {
    if (!expr.startsWith("(") || !expr.endsWith(")")) return false
    return findMatchingIndex(expr, 0, '(', ')') == expr.length - 1
  }

  private fun hasMatchingClose(expr: String, start: Int, open: Char, close: Char): Boolean =
    findMatchingIndex(expr, start, open, close) == expr.length - 1

  private fun findMatchingIndex(expr: String, start: Int, open: Char, close: Char): Int {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var i = start
    while (i < expr.length) {
      val ch = expr[i]
      if (ch == '\\' && (inSingle || inDouble)) {
        i += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (!inSingle && !inDouble) {
        if (ch == open) depth++
        else if (ch == close) {
          depth--
          if (depth == 0) return i
        }
      }
      i++
    }
    return expr.length - 1
  }

  private fun splitTopLevelArgs(raw: String): List<String> {
    val result = mutableListOf<String>()
    var depth = 0
    var inSingle = false
    var inDouble = false
    var start = 0
    var i = 0
    while (i < raw.length) {
      val ch = raw[i]
      if (ch == '\\' && (inSingle || inDouble)) {
        i += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (!inSingle && !inDouble) {
        when (ch) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> depth--
          ',' -> if (depth == 0) {
            result += raw.substring(start, i).trim()
            start = i + 1
          }
        }
      }
      i++
    }
    val tail = raw.substring(start).trim()
    if (tail.isNotEmpty()) result += tail
    return result
  }

  private fun splitTopLevelKeyword(expr: String, keyword: String): Pair<String, String>? {
    val idx = findTopLevelOp(expr, keyword)
    return if (idx > 0) expr.substring(0, idx) to expr.substring(idx + keyword.length) else null
  }

  private fun findTopLevelOp(expr: String, op: String): Int {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i <= expr.length - op.length) {
      val ch = expr[i]
      if (ch == '\\' && (inSingle || inDouble)) {
        i += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (!inSingle && !inDouble) {
        when (ch) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> depth--
          else -> if (depth == 0 && expr.startsWith(op, i)) return i
        }
      }
      i++
    }
    return -1
  }

  private fun findTopLevelAddSub(expr: String): Pair<Int, Char>? {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var lastMatch: Pair<Int, Char>? = null
    var i = 0
    while (i < expr.length) {
      val ch = expr[i]
      if (ch == '\\' && (inSingle || inDouble)) {
        i += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (!inSingle && !inDouble) {
        when (ch) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> depth--
          '+', '-' -> if (depth == 0 && i > 0) lastMatch = i to ch
        }
      }
      i++
    }
    return lastMatch
  }

  private fun findTopLevelMulDiv(expr: String): Pair<Int, String>? {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var lastMatch: Pair<Int, String>? = null
    var i = 0
    while (i < expr.length) {
      val ch = expr[i]
      if (ch == '\\' && (inSingle || inDouble)) {
        i += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (!inSingle && !inDouble) {
        when (ch) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> depth--
          '*', '%' -> if (depth == 0 && i > 0) lastMatch = i to ch.toString()
          '/' -> if (depth == 0 && i > 0) {
            if (i + 1 < expr.length && expr[i + 1] == '/') {
              lastMatch = i to "//"
              i++
            } else {
              lastMatch = i to "/"
            }
          }
        }
      }
      i++
    }
    return lastMatch
  }
}
