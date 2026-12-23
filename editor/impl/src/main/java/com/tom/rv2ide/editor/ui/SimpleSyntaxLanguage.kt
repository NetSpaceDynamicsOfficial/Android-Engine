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
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.Spans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.lang.util.BaseAnalyzeManager
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.util.regex.Pattern

/**
 * हल्का, regex-आधारित [io.github.rosemoe.sora.lang.Language] implementation.
 *
 * यह single-line syntax highlighting करता है और Sora Editor के केवल built-in APIs
 * ([AnalyzeManager], [Styles], [EditorColorScheme]) का इस्तेमाल करता है।
 * कोई external dependency या TextMate नहीं।
 *
 * @param extension lowercase file extension (जैसे `"html"`, `"py"`, `"json"`)
 */
class SimpleSyntaxLanguage(extension: String) : EmptyLanguage() {

  private val analyzeManager = SimpleAnalyzeManager(extension.lowercase())

  override fun getAnalyzeManager(): AnalyzeManager = analyzeManager

  override fun destroy() {
    analyzeManager.destroy()
    super.destroy()
  }

  override fun useTab(): Boolean = true
}

/** Logical color buckets — इन्हें बाद में [EditorColorScheme] के color IDs पर map किया जाता है. */
private enum class ColorKind { KEYWORD, STRING, COMMENT, LITERAL, FUNCTION }

/** एक compiled regex rule → [ColorKind]. */
private class Rule(
    val pattern: Pattern,
    val colorKind: ColorKind,
)

/**
 * सरल [AnalyzeManager] — हर line को regex rules से tokenize करता है और [Span]s बनाकर
 * [StyleReceiver] को भेजता है. [BaseAnalyzeManager] से सभी boilerplate methods मिल जाते हैं.
 */
private class SimpleAnalyzeManager(private val extension: String) : BaseAnalyzeManager() {

  private val rules: List<Rule> = rulesByExtension()

  /** Analysis हमेशा [reset] में होती है, इसलिए [rerun] no-op है. */
  override fun rerun() {
    // no-op
  }

  override fun insert(
      start: CharPosition,
      end: CharPosition,
      insertedContent: CharSequence,
  ) {
    // no-op — next reset पर पूरा re-analyze होगा
  }

  override fun delete(
      start: CharPosition,
      end: CharPosition,
      deletedContent: CharSequence,
  ) {
    // no-op — next reset पर पूरा re-analyze होगा
  }

  override fun reset(content: ContentReference, extraArguments: Bundle) {
    super.reset(content, extraArguments)
    val receiver = getReceiver() ?: return
    receiver.setStyles(this, buildStyles(content))
  }

  // ---------------------------------------------------------------------------------------------
  // Highlighting
  // ---------------------------------------------------------------------------------------------

  private fun buildStyles(content: ContentReference): Styles {
    val text = content.toString()
    val lines = text.split('\n')
    val spansByLine = ArrayList<List<Span>>(lines.size)

    for (lineText in lines) {
      spansByLine.add(computeSpansForLine(lineText))
    }

    return Styles(SimpleSpans(spansByLine))
  }

  private fun computeSpansForLine(lineText: String): List<Span> {
    if (lineText.isEmpty() || rules.isEmpty()) {
      return defaultSpan()
    }

    val matches = ArrayList<Match>()
    for (rule in rules) {
      val matcher = rule.pattern.matcher(lineText)
      while (matcher.find()) {
        val start = matcher.start()
        val end = matcher.end()
        if (start >= 0 && end > start) {
          matches.add(Match(start, end, rule.colorKind))
        }
      }
    }

    if (matches.isEmpty()) {
      return defaultSpan()
    }

    // पहले column से, फिर लंबे match से — sorting
    matches.sortWith(compareBy<Match> { it.start }.thenByDescending { it.end - it.start })

    val spans = ArrayList<Span>(matches.size + 1)
    var lastEnd = 0

    for (m in matches) {
      if (m.start < lastEnd) continue // overlap skip
      spans.add(Span.obtain(m.start, styleFor(m.kind)))
      lastEnd = m.end
    }

    // अगर पहला span column 0 पर नहीं है, तो default span जोड़ दें
    if (spans.isEmpty() || spans[0].column != 0) {
      spans.add(0, Span.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))
    }

    return spans
  }

  private fun defaultSpan(): List<Span> =
      listOf(Span.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))

  private fun styleFor(kind: ColorKind): Long {
    val colorId =
        when (kind) {
          ColorKind.KEYWORD -> EditorColorScheme.KEYWORD
          ColorKind.STRING -> EditorColorScheme.LITERAL // Sora में अलग STRING constant नहीं है
          ColorKind.COMMENT -> EditorColorScheme.COMMENT
          ColorKind.LITERAL -> EditorColorScheme.LITERAL
          ColorKind.FUNCTION -> EditorColorScheme.FUNCTION_NAME
        }
    return TextStyle.makeStyle(colorId)
  }

  private data class Match(val start: Int, val end: Int, val kind: ColorKind)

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

/**
 * हल्का [Spans] implementation — हर line के लिए [Span]s की list रखता है.
 * न [LineSpans] पर निर्भर, न [MappedSpans] पर — इसलिए हर Sora version में compile होगा.
 */
private class SimpleSpans(
    private val spansByLine: List<List<Span>>,
) : Spans {

  override fun adjustOnInsert(start: CharPosition, end: CharPosition) {
    // no-op
  }

  override fun adjustOnDelete(start: CharPosition, end: CharPosition) {
    // no-op
  }

  override fun read(): Spans.Reader = SimpleReader(spansByLine)

  override fun supportsModify(): Boolean = false

  override fun modify(): Spans.Modifier? = null

  override fun getLineCount(): Int = spansByLine.size

  private class SimpleReader(
      private val spansByLine: List<List<Span>>,
  ) : Spans.Reader {

    private var currentLine = 0

    override fun moveToLine(line: Int) {
      currentLine = line
    }

    override fun getSpanCount(): Int = spansFor(currentLine).size

    override fun getSpanAt(index: Int): Span = spansFor(currentLine)[index]

    override fun getSpansOnLine(line: Int): List<Span> = spansFor(line)

    private fun spansFor(line: Int): List<Span> =
        if (line in spansByLine.indices) spansByLine[line] else emptyList()
  }
}
