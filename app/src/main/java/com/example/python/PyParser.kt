package com.example.python

sealed interface PyStmt {
  val line: Int
}

data class PyAssignStmt(
  override val line: Int,
  val target: String,
  val op: String,
  val expr: String,
) : PyStmt

data class PyExprStmt(override val line: Int, val expr: String) : PyStmt

data class PyImportStmt(override val line: Int, val raw: String) : PyStmt

data class PyReturnStmt(override val line: Int, val expr: String?) : PyStmt

data class PyBreakStmt(override val line: Int) : PyStmt

data class PyContinueStmt(override val line: Int) : PyStmt

data class PyPassStmt(override val line: Int) : PyStmt

data class PyIfBranch(val line: Int, val condition: String, val body: List<PyStmt>)

data class PyIfStmt(
  override val line: Int,
  val branches: List<PyIfBranch>,
  val elseBody: List<PyStmt>,
) : PyStmt

data class PyForStmt(
  override val line: Int,
  val varName: String,
  val iterableExpr: String,
  val body: List<PyStmt>,
) : PyStmt

data class PyWhileStmt(
  override val line: Int,
  val condition: String,
  val body: List<PyStmt>,
) : PyStmt

data class PyFuncDef(
  override val line: Int,
  val name: String,
  val params: List<String>,
  val decorators: List<String>,
  val body: List<PyStmt>,
) : PyStmt

class PySyntaxException(val lineNumber: Int, message: String) : Exception("Line $lineNumber: $message")

object PyParser {
  private data class RawLine(val lineNumber: Int, val indent: Int, val content: String)

  fun parse(script: String): List<PyStmt> {
    val logicalLines = preprocessLines(script)
    val (stmts, nextIdx) = parseBlock(logicalLines, 0, minIndent = 0)
    if (nextIdx < logicalLines.size) {
      throw PySyntaxException(logicalLines[nextIdx].lineNumber, "Unexpected indentation")
    }
    return stmts
  }

  private fun preprocessLines(script: String): List<RawLine> {
    val rawSplit = script.replace("\r\n", "\n").split("\n")
    val result = mutableListOf<RawLine>()
    var i = 0
    while (i < rawSplit.size) {
      val startLineNum = i + 1
      val firstLine = rawSplit[i]
      val strippedFirst = stripInlineComment(firstLine)
      if (strippedFirst.isBlank()) {
        i++
        continue
      }
      val indent = countIndent(firstLine, startLineNum)
      val buffer = StringBuilder(strippedFirst.trim())
      var balance = bracketAndQuoteBalance(buffer.toString())
      while (balance.hasUnclosed && i + 1 < rawSplit.size) {
        i++
        val nextRaw = rawSplit[i]
        val nextStripped = if (balance.inTripleQuote != null) nextRaw else stripInlineComment(nextRaw)
        buffer.append('\n').append(if (balance.inTripleQuote != null) nextRaw else nextStripped.trim())
        balance = bracketAndQuoteBalance(buffer.toString())
      }
      if (balance.inTripleQuote != null) {
        throw PySyntaxException(startLineNum, "Unterminated multi-line string literal")
      }
      if (balance.parenDepth != 0) {
        throw PySyntaxException(startLineNum, "Unclosed bracket or parenthesis")
      }
      result += RawLine(startLineNum, indent, buffer.toString())
      i++
    }
    return result
  }

  private fun countIndent(line: String, lineNum: Int): Int {
    var count = 0
    for (ch in line) {
      when (ch) {
        ' ' -> count++
        '\t' -> count += 4
        else -> return count
      }
    }
    return count
  }

  private data class BalanceInfo(val parenDepth: Int, val inTripleQuote: String?) {
    val hasUnclosed: Boolean
      get() = parenDepth > 0 || inTripleQuote != null
  }

  private fun bracketAndQuoteBalance(text: String): BalanceInfo {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var triple: String? = null
    var idx = 0
    while (idx < text.length) {
      val ch = text[idx]
      if (triple != null) {
        if (text.startsWith(triple, idx)) {
          triple = null
          idx += 3
          continue
        }
        if (ch == '\\') idx += 2 else idx++
        continue
      }
      if (inSingle) {
        if (ch == '\\') {
          idx += 2
          continue
        }
        if (ch == '\'') inSingle = false
        idx++
        continue
      }
      if (inDouble) {
        if (ch == '\\') {
          idx += 2
          continue
        }
        if (ch == '"') inDouble = false
        idx++
        continue
      }
      if (text.startsWith("\"\"\"", idx)) {
        triple = "\"\"\""
        idx += 3
        continue
      }
      if (text.startsWith("'''", idx)) {
        triple = "'''"
        idx += 3
        continue
      }
      when (ch) {
        '\'' -> inSingle = true
        '"' -> inDouble = true
        '(', '[', '{' -> depth++
        ')', ']', '}' -> depth--
      }
      idx++
    }
    return BalanceInfo(depth, triple)
  }

  private fun stripInlineComment(line: String): String {
    var inSingle = false
    var inDouble = false
    var idx = 0
    while (idx < line.length) {
      val ch = line[idx]
      if (ch == '\\' && (inSingle || inDouble)) {
        idx += 2
        continue
      }
      if (ch == '\'' && !inDouble) inSingle = !inSingle
      else if (ch == '"' && !inSingle) inDouble = !inDouble
      else if (ch == '#' && !inSingle && !inDouble) return line.substring(0, idx)
      idx++
    }
    return line
  }

  private fun parseBlock(
    lines: List<RawLine>,
    startIdx: Int,
    minIndent: Int,
  ): Pair<List<PyStmt>, Int> {
    if (startIdx >= lines.size) return emptyList<PyStmt>() to startIdx
    val blockIndent = lines[startIdx].indent
    if (blockIndent < minIndent) return emptyList<PyStmt>() to startIdx

    val statements = mutableListOf<PyStmt>()
    var idx = startIdx
    val pendingDecorators = mutableListOf<String>()

    while (idx < lines.size) {
      val line = lines[idx]
      if (line.indent < blockIndent) break
      if (line.indent > blockIndent) {
        throw PySyntaxException(line.lineNumber, "Unexpected indentation")
      }
      val text = line.content.trim()

      if (text.startsWith("@")) {
        pendingDecorators += text.substring(1).trim()
        idx++
        continue
      }

      if (text.startsWith("def ") || text.startsWith("async def ")) {
        val header = if (text.startsWith("async def ")) text.removePrefix("async ").trim() else text
        val (funcStmt, nextIdx) = parseFuncDef(lines, idx, blockIndent, header, pendingDecorators.toList())
        pendingDecorators.clear()
        statements += funcStmt
        idx = nextIdx
        continue
      }

      if (pendingDecorators.isNotEmpty()) {
        throw PySyntaxException(line.lineNumber, "Decorator must precede a 'def' function definition")
      }

      when {
        text.startsWith("if ") -> {
          val (ifStmt, nextIdx) = parseIfStmt(lines, idx, blockIndent)
          statements += ifStmt
          idx = nextIdx
        }
        text.startsWith("for ") -> {
          val (forStmt, nextIdx) = parseForStmt(lines, idx, blockIndent)
          statements += forStmt
          idx = nextIdx
        }
        text.startsWith("while ") -> {
          val (whileStmt, nextIdx) = parseWhileStmt(lines, idx, blockIndent)
          statements += whileStmt
          idx = nextIdx
        }
        text.startsWith("import ") || text.startsWith("from ") -> {
          statements += PyImportStmt(line.lineNumber, text)
          idx++
        }
        text == "return" || text.startsWith("return ") -> {
          val expr = text.removePrefix("return").trim().ifBlank { null }
          statements += PyReturnStmt(line.lineNumber, expr)
          idx++
        }
        text == "break" -> {
          statements += PyBreakStmt(line.lineNumber)
          idx++
        }
        text == "continue" -> {
          statements += PyContinueStmt(line.lineNumber)
          idx++
        }
        text == "pass" -> {
          statements += PyPassStmt(line.lineNumber)
          idx++
        }
        text.startsWith("elif ") || text.startsWith("else:") -> {
          throw PySyntaxException(line.lineNumber, "Unexpected '${text.substringBefore(' ').substringBefore(':')}' without matching 'if'")
        }
        else -> {
          val assign = tryParseAssignment(line.lineNumber, text)
          statements += assign ?: PyExprStmt(line.lineNumber, text)
          idx++
        }
      }
    }

    if (pendingDecorators.isNotEmpty()) {
      throw PySyntaxException(lines.last().lineNumber, "Dangling decorator without function definition")
    }
    return statements to idx
  }

  private fun parseFuncDef(
    lines: List<RawLine>,
    idx: Int,
    blockIndent: Int,
    header: String,
    decorators: List<String>,
  ): Pair<PyFuncDef, Int> {
    val lineNum = lines[idx].lineNumber
    if (!header.endsWith(":")) {
      throw PySyntaxException(lineNum, "Expected ':' at end of function header")
    }
    val sig = header.removePrefix("def ").dropLast(1).trim()
    val openParen = sig.indexOf('(')
    val closeParen = sig.lastIndexOf(')')
    if (openParen <= 0 || closeParen < openParen) {
      throw PySyntaxException(lineNum, "Invalid function signature '$sig'")
    }
    val name = sig.substring(0, openParen).trim()
    val paramsRaw = sig.substring(openParen + 1, closeParen).trim()
    val params =
      if (paramsRaw.isBlank()) emptyList()
      else paramsRaw.split(",").map { it.trim().substringBefore(":").substringBefore("=").trim() }.filter { it.isNotBlank() }

    val (body, nextIdx) = parseIndentedBody(lines, idx + 1, blockIndent, lineNum, "function '$name'")
    return PyFuncDef(lineNum, name, params, decorators, body) to nextIdx
  }

  private fun parseIfStmt(lines: List<RawLine>, startIdx: Int, blockIndent: Int): Pair<PyIfStmt, Int> {
    val firstLine = lines[startIdx]
    val branches = mutableListOf<PyIfBranch>()
    val firstCond = extractHeaderCondition(firstLine.content, "if", firstLine.lineNumber)
    val (firstBody, afterFirst) = parseIndentedBody(lines, startIdx + 1, blockIndent, firstLine.lineNumber, "'if' block")
    branches += PyIfBranch(firstLine.lineNumber, firstCond, firstBody)

    var idx = afterFirst
    var elseBody = emptyList<PyStmt>()
    while (idx < lines.size && lines[idx].indent == blockIndent) {
      val trimmed = lines[idx].content.trim()
      if (trimmed.startsWith("elif ")) {
        val cond = extractHeaderCondition(trimmed, "elif", lines[idx].lineNumber)
        val (elifBody, nextIdx) = parseIndentedBody(lines, idx + 1, blockIndent, lines[idx].lineNumber, "'elif' block")
        branches += PyIfBranch(lines[idx].lineNumber, cond, elifBody)
        idx = nextIdx
      } else if (trimmed == "else:") {
        val (eb, nextIdx) = parseIndentedBody(lines, idx + 1, blockIndent, lines[idx].lineNumber, "'else' block")
        elseBody = eb
        idx = nextIdx
        break
      } else {
        break
      }
    }
    return PyIfStmt(firstLine.lineNumber, branches, elseBody) to idx
  }

  private fun parseForStmt(lines: List<RawLine>, idx: Int, blockIndent: Int): Pair<PyForStmt, Int> {
    val line = lines[idx]
    val trimmed = line.content.trim()
    if (!trimmed.endsWith(":")) {
      throw PySyntaxException(line.lineNumber, "Expected ':' at end of 'for' statement")
    }
    val inner = trimmed.removePrefix("for ").dropLast(1).trim()
    val inIndex = inner.indexOf(" in ")
    if (inIndex <= 0) {
      throw PySyntaxException(line.lineNumber, "Invalid 'for' loop syntax, expected 'for <var> in <iterable>:'")
    }
    val varName = inner.substring(0, inIndex).trim()
    val iterableExpr = inner.substring(inIndex + 4).trim()
    val (body, nextIdx) = parseIndentedBody(lines, idx + 1, blockIndent, line.lineNumber, "'for' loop")
    return PyForStmt(line.lineNumber, varName, iterableExpr, body) to nextIdx
  }

  private fun parseWhileStmt(lines: List<RawLine>, idx: Int, blockIndent: Int): Pair<PyWhileStmt, Int> {
    val line = lines[idx]
    val cond = extractHeaderCondition(line.content, "while", line.lineNumber)
    val (body, nextIdx) = parseIndentedBody(lines, idx + 1, blockIndent, line.lineNumber, "'while' loop")
    return PyWhileStmt(line.lineNumber, cond, body) to nextIdx
  }

  private fun parseIndentedBody(
    lines: List<RawLine>,
    bodyStartIdx: Int,
    parentIndent: Int,
    headerLineNum: Int,
    label: String,
  ): Pair<List<PyStmt>, Int> {
    if (bodyStartIdx >= lines.size || lines[bodyStartIdx].indent <= parentIndent) {
      throw PySyntaxException(headerLineNum, "Expected an indented block for $label")
    }
    return parseBlock(lines, bodyStartIdx, parentIndent + 1)
  }

  private fun extractHeaderCondition(text: String, keyword: String, lineNum: Int): String {
    val trimmed = text.trim()
    if (!trimmed.endsWith(":")) {
      throw PySyntaxException(lineNum, "Expected ':' at end of '$keyword' statement")
    }
    val cond = trimmed.removePrefix("$keyword ").dropLast(1).trim()
    if (cond.isBlank()) {
      throw PySyntaxException(lineNum, "Missing condition in '$keyword' statement")
    }
    return cond
  }

  private fun tryParseAssignment(lineNum: Int, text: String): PyAssignStmt? {
    val compoundOps = listOf("+=", "-=", "*=")
    for (op in compoundOps) {
      val idx = findTopLevelToken(text, op)
      if (idx > 0) {
        val lhs = text.substring(0, idx).trim()
        val rhs = text.substring(idx + op.length).trim()
        if (lhs.matches(Regex("^[a-zA-Z_][a-zA-Z0-9_]*$")) && rhs.isNotBlank()) {
          return PyAssignStmt(lineNum, lhs, op, rhs)
        }
      }
    }
    val eqIdx = findTopLevelSingleEquals(text)
    if (eqIdx > 0) {
      val lhs = text.substring(0, eqIdx).trim()
      val rhs = text.substring(eqIdx + 1).trim()
      if (lhs.matches(Regex("^[a-zA-Z_][a-zA-Z0-9_]*$")) && rhs.isNotBlank()) {
        return PyAssignStmt(lineNum, lhs, "=", rhs)
      }
    }
    return null
  }

  private fun findTopLevelToken(text: String, token: String): Int {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i <= text.length - token.length) {
      val ch = text[i]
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
          else -> if (depth == 0 && text.startsWith(token, i)) return i
        }
      }
      i++
    }
    return -1
  }

  private fun findTopLevelSingleEquals(text: String): Int {
    var depth = 0
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i < text.length) {
      val ch = text[i]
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
          '=' -> {
            val prev = if (i > 0) text[i - 1] else ' '
            val next = if (i + 1 < text.length) text[i + 1] else ' '
            if (depth == 0 && prev !in listOf('=', '!', '<', '>', '+', '-', '*') && next != '=') {
              return i
            }
          }
        }
      }
      i++
    }
    return -1
  }
}
