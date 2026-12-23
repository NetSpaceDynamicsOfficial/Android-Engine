/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.tom.rv2ide.editor.ui

import android.os.Bundle
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.AnalyzeReceiver
import io.github.rosemoe.sora.lang.analysis.AnalyzerResult
import io.github.rosemoe.sora.lang.styling.LineSpans
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.TextModel
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.util.regex.Pattern

/**
 * A lightweight, regex-based [Language] implementation for the IDE. It performs single-line syntax
 * highlighting for a handful of common web / scripting / markup file types using only Sora Editor's
 * built-in APIs ([AnalyzeManager], [Styles], [EditorColorScheme]).
 *
 * This language is intentionally simple: it does not handle multi-line strings/comments and it
 * re-analyzes the full document on every [AnalyzeManager.analyze] call. It is meant as a fallback
 * for file types that do not (yet) have a TreeSitter grammar.
 *
 * @param extension The lowercase file extension this language was created for.
 */
class SimpleSyntaxLanguage(extension: String) : Language {

  private val extension: String = extension.lowercase()
  private val analyzeManager = SimpleAnalyzeManager(this.extension)

  override fun getAnalyzeManager(): AnalyzeManager = analyzeManager

  override fun getInterruptLength(): Int = 2000

  override fun destroy() = analyzeManager.destroy()

  override fun useTab(): Boolean = true

  override fun format(content: Content, text: TextModel) {
    // No-op: we don't reformat code from this language.
  }
}

/** Logical color buckets resolved against the active [EditorColorScheme] at span-build time. */
private enum class ColorKind { KEYWORD, STRING, COMMENT, LITERAL, FUNCTION }

/** One compiled regex rule mapped to a logical [ColorKind]. */
private class Rule(
    val pattern: Pattern,
    val colorKind: ColorKind,
    val group: Int = 0,
)

/** Minimal [AnalyzerResult] backed by a [Styles] instance. */
private class SimpleAnalyzerResult(
    private val styles: Styles,
    private val lineCount: Int,
) : AnalyzerResult {

  override fun destroy() {
    // Nothing to release — Styles/spans are GC-managed.
  }

  override fun getStyles(): Styles = styles

  override fun getLineCount(): Int = lineCount
}

/**
 * Simple [AnalyzeManager] that tokenizes each line with a set of compiled [Pattern]s and emits
 * [Span]s into a [LineSpans]. Rules are compiled once per analyzer instance (i.e. once per editor).
 */
private class SimpleAnalyzeManager(private val extension: String) : AnalyzeManager {

  private var receiver: AnalyzeReceiver? = null
  @Volatile private var colorScheme: EditorColorScheme? = null
  @Volatile private var destroyed = false
  private var currentResult: SimpleAnalyzerResult? = null
  private var lastContent: CharSequence? = null

  private val rules: List<Rule> = rulesByExtension()

  override fun setReceiver(receiver: AnalyzeReceiver?) {
    this.receiver = receiver
  }

  override fun analyze(content: CharSequence, extraArguments: Bundle?) {
    if (destroyed) return
    lastContent = content

    val styles = buildStyles(content)
    val lineCount = countLines(content)
    val result = SimpleAnalyzerResult(styles, lineCount)
    currentResult?.destroy()
    currentResult = result
    receiver?.onAnalyzeDone(result)
  }

  override fun rerun() {
    lastContent?.let { analyze(it, null) }
  }

  override fun destroy() {
    destroyed = true
    receiver = null
    colorScheme = null
    currentResult?.destroy()
    currentResult = null
    lastContent = null
  }

  override fun isDestroyed(): Boolean = destroyed

  override fun setTheme(colors: EditorColorScheme?) {
    this.colorScheme = colors
  }

  override fun getAnalyzeResult(): AnalyzerResult? = currentResult

  // ---------------------------------------------------------------------------------------------
  // Highlighting
  // ---------------------------------------------------------------------------------------------

  private fun buildStyles(content: CharSequence): Styles {
    val spans = LineSpans(1024)

    var lineStart = 0
    var line = 0
    val total = content.length

    while (lineStart <= total) {
      val lineEnd = content.indexOf('\n', lineStart).let { if (it == -1) total else it }
      val lineText = content.subSequence(lineStart, lineEnd)

      if (rules.isNotEmpty() && lineText.isNotEmpty()) {
        val matches = ArrayList<Triple<Int, Int, ColorKind>>()

        for (rule in rules) {
          val matcher = rule.pattern.matcher(lineText)
          while (matcher.find()) {
            val group = if (rule.group <= matcher.groupCount()) rule.group else 0
            val start = matcher.start(group)
            val end = matcher.end(group)
            if (start >= 0 && end > start) {
              matches.add(Triple(start, end, rule.colorKind))
            }
          }
        }

        if (matches.isNotEmpty()) {
          // Priority: earliest start first, then longest match first.
          matches.sortWith(
              compareBy<Triple<Int, Int, ColorKind>> { it.first }
                  .thenByDescending { it.second - it.first })

          var lastEnd = 0
          for ((start, end, kind) in matches) {
            if (start < lastEnd) continue // skip overlapping span
            val color = resolveColor(kind)
            val span = Span.obtain(start, end - start, TextStyle.makeStyle(color))
            spans.add(line, span)
            lastEnd = end
          }
        }
      }

      line++
      lineStart = lineEnd + 1
    }

    spans.setLineCount(line)

    val styles = Styles()
    styles.spans = spans
    return styles
  }

  private fun resolveColor(kind: ColorKind): Int {
    val scheme = colorScheme
    if (scheme != null) {
      val colorId =
          when (kind) {
            ColorKind.KEYWORD -> EditorColorScheme.KEYWORD
            ColorKind.STRING -> EditorColorScheme.STRING
            ColorKind.COMMENT -> EditorColorScheme.COMMENT
            ColorKind.LITERAL -> EditorColorScheme.LITERAL
            ColorKind.FUNCTION -> EditorColorScheme.KEYWORD
          }
      try {
        val color = scheme.getColor(colorId)
        if (color != 0) return color
      } catch (_: Throwable) {
        // fall through to fallback
      }
    }
    return fallbackColor(kind)
  }

  private fun fallbackColor(kind: ColorKind): Int =
      when (kind) {
        ColorKind.KEYWORD -> 0xFFCC7832.toInt()
        ColorKind.STRING -> 0xFF6A8759.toInt()
        ColorKind.COMMENT -> 0xFF808080.toInt()
        ColorKind.LITERAL -> 0xFF6897BB.toInt()
        ColorKind.FUNCTION -> 0xFFFFC66D.toInt()
      }

  private fun countLines(content: CharSequence): Int {
    if (content.isEmpty()) return 1
    var count = 1
    var i = 0
    while (i < content.length) {
      if (content[i] == '\n') count++
      i++
    }
    return count
  }

  // ---------------------------------------------------------------------------------------------
  // Rule tables
  // ---------------------------------------------------------------------------------------------

  private fun rulesByExtension(): List<Rule> =
      when (extension) {
        "html", "htm" -> htmlRules()
        "css", "scss" -> cssRules()
        "js", "mjs", "cjs" -> jsRules()
        "php" -> phpRules()
        "py" -> pyRules()
        "json" -> jsonRules()
        "md" -> mdRules()
        "sh", "bash" -> shRules()
        "groovy" -> groovyRules()
        else -> emptyList()
      }

  private fun htmlRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("<!--.*?-->"), ColorKind.COMMENT),
          Rule(Pattern.compile("</?[a-zA-Z][\\w:-]*"), ColorKind.KEYWORD),
          Rule(Pattern.compile("[a-zA-Z_:][\\w:.-]*(?=\\s*=)"), ColorKind.FUNCTION),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
      )

  private fun cssRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("/\\*.*?\\*/"), ColorKind.COMMENT),
          Rule(Pattern.compile("[a-zA-Z-]+(?=\\s*:)"), ColorKind.KEYWORD),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+(\\.\\d+)?(px|em|rem|%|vh|vw|s|ms)?\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("#[0-9a-fA-F]{3,8}\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("(?<=\\s|^|;|\\{|:)[a-zA-Z-]+(?=\\s*\\()"), ColorKind.FUNCTION),
      )

  private fun jsRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("//.*$"), ColorKind.COMMENT),
          Rule(Pattern.compile("/\\*.*?\\*/"), ColorKind.COMMENT),
          Rule(
              Pattern.compile(
                  "\\b(?:function|var|let|const|return|if|else|for|while|do|switch|case|break|" +
                      "continue|new|this|class|extends|super|import|export|from|as|async|await|" +
                      "try|catch|finally|throw|typeof|instanceof|delete|void|yield|in|of|default)\\b"),
              ColorKind.KEYWORD),
          Rule(
              Pattern.compile("\\b(?:true|false|null|undefined|NaN|Infinity)\\b"),
              ColorKind.LITERAL),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'|`[^`]*`"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+(\\.\\d+)?\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("\\b[a-zA-Z_$][\\w$]*(?=\\s*\\()"), ColorKind.FUNCTION),
      )

  private fun phpRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("//.*$"), ColorKind.COMMENT),
          Rule(Pattern.compile("/\\*.*?\\*/"), ColorKind.COMMENT),
          Rule(Pattern.compile("#.*$"), ColorKind.COMMENT),
          Rule(Pattern.compile("<\\?php|\\?>"), ColorKind.KEYWORD),
          Rule(
              Pattern.compile(
                  "\\b(?:function|class|interface|trait|extends|implements|public|private|" +
                      "protected|static|final|abstract|const|var|if|else|elseif|for|foreach|" +
                      "while|do|switch|case|break|continue|return|echo|print|new|require|" +
                      "include|require_once|include_once|use|namespace|try|catch|finally|" +
                      "throw|as|instanceof)\\b"),
              ColorKind.KEYWORD),
          Rule(Pattern.compile("\\$[a-zA-Z_][\\w]*"), ColorKind.FUNCTION),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+(\\.\\d+)?\\b"), ColorKind.LITERAL),
      )

  private fun pyRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("#.*$"), ColorKind.COMMENT),
          Rule(
              Pattern.compile(
                  "\\b(?:def|class|if|elif|else|for|while|return|yield|import|from|as|with|" +
                      "try|except|finally|raise|pass|break|continue|lambda|and|or|not|in|is|" +
                      "None|True|False|global|nonlocal|assert|del|async|await)\\b"),
              ColorKind.KEYWORD),
          Rule(Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"|'''[\\s\\S]*?'''"), ColorKind.STRING),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+(\\.\\d+)?\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("\\b[a-zA-Z_][\\w]*(?=\\s*\\()"), ColorKind.FUNCTION),
      )

  private fun jsonRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("\"[^\"]*\"(?=\\s*:)"), ColorKind.KEYWORD),
          Rule(Pattern.compile("\"[^\"]*\""), ColorKind.STRING),
          Rule(Pattern.compile("\\b(?:true|false|null)\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("-?\\b\\d+(\\.\\d+)?([eE][+-]?\\d+)?\\b"), ColorKind.LITERAL),
      )

  private fun mdRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("^#{1,6}\\s+.*$"), ColorKind.KEYWORD),
          Rule(Pattern.compile("\\*\\*[^*]+\\*\\*"), ColorKind.STRING),
          Rule(Pattern.compile("__[^_]+__"), ColorKind.STRING),
          Rule(Pattern.compile("\\*[^*]+\\*"), ColorKind.STRING),
          Rule(Pattern.compile("_[^_]+_"), ColorKind.STRING),
          Rule(Pattern.compile("`[^`]+`"), ColorKind.LITERAL),
          Rule(Pattern.compile("\\[[^\\]]+\\]\\([^)]+\\)"), ColorKind.FUNCTION),
          Rule(Pattern.compile("!\\[[^\\]]*\\]\\([^)]+\\)"), ColorKind.FUNCTION),
          Rule(Pattern.compile("^>\\s+.*$"), ColorKind.COMMENT),
      )

  private fun shRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("#.*$"), ColorKind.COMMENT),
          Rule(
              Pattern.compile(
                  "\\b(?:if|then|else|elif|fi|for|while|do|done|case|esac|function|return|" +
                      "in|select|until|time|local|export|readonly|declare|unset|shift|source)\\b"),
              ColorKind.KEYWORD),
          Rule(Pattern.compile("\\$\\{?[a-zA-Z_][\\w]*\\}?"), ColorKind.FUNCTION),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+\\b"), ColorKind.LITERAL),
      )

  private fun groovyRules(): List<Rule> =
      listOf(
          Rule(Pattern.compile("//.*$"), ColorKind.COMMENT),
          Rule(Pattern.compile("/\\*.*?\\*/"), ColorKind.COMMENT),
          Rule(
              Pattern.compile(
                  "\\b(?:def|class|interface|trait|extends|implements|public|private|" +
                      "protected|static|final|abstract|if|else|for|while|do|switch|case|" +
                      "break|continue|return|try|catch|finally|throw|new|this|super|import|" +
                      "package|as|in|instanceof|assert|void|boolean|int|long|double|float|" +
                      "String|true|false|null)\\b"),
              ColorKind.KEYWORD),
          Rule(Pattern.compile("\"[^\"]*\"|'[^']*'"), ColorKind.STRING),
          Rule(Pattern.compile("\\b\\d+(\\.\\d+)?\\b"), ColorKind.LITERAL),
          Rule(Pattern.compile("\\b[a-zA-Z_][\\w]*(?=\\s*\\()"), ColorKind.FUNCTION),
      )
}
