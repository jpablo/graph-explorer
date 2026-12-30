package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.formats.dot.TextUtils

/** Translates label text between the stored form and Mermaid's form.
  *
  * Labels are stored DOT-escaped (`\n` is a line break, `\\` a literal backslash — see
  * formats.dot.TextUtils), which Graphviz honors but Mermaid renders literally: Mermaid's
  * line-break syntax is `<br/>`. [[fromStored]] and [[toStored]] are exact inverses so labels
  * survive a Mermaid round-trip unchanged.
  *
  * The title of the diagram has the same stored form, but its own pair of functions
  * ([[titleFromStored]] and [[titleToStored]]). Mermaid draws the title as plain text, so
  * `<br/>` is text there, and a line break is a real one.
  */
object MermaidLabelText:

  private val LineBreakTag = "(?i)<br\\s*/?>".r

  /** Stored (DOT-escaped) label -> Mermaid label text: `\n` becomes `<br/>` (as do the
    * justified variants `\l`/`\r`, which Mermaid cannot express), `\\` becomes a literal
    * backslash. Unknown escapes pass through untouched.
    */
  def fromStored(stored: String): String = withLineEnds(stored, "<br/>")

  /** Stored (DOT-escaped) title -> title text: `\n`, `\l` and `\r` become a real line break,
    * and `\\` becomes one backslash. An unknown escape stays as it is.
    *
    * Law: `titleFromStored(titleToStored(text)) == text`, for each text.
    */
  def titleFromStored(stored: String): String = withLineEnds(stored, "\n")

  /** Title text -> stored (DOT-escaped) form: a real line break becomes `\n`, and a backslash
    * becomes `\\`. A `<br/>` stays, because it is text in a title.
    */
  def titleToStored(title: String): String = TextUtils.escape(title)

  /** The text of the stored label `stored`, with `lineEnd` for each escape that ends a line. */
  private def withLineEnds(stored: String, lineEnd: String): String =
    val sb = StringBuilder()
    var i  = 0
    while i < stored.length do
      val c = stored.charAt(i)
      if c == '\\' && i + 1 < stored.length then
        stored.charAt(i + 1) match
          case '\\'            => sb.append('\\')
          case 'n' | 'l' | 'r' => sb.append(lineEnd)
          case other           => sb.append('\\').append(other)
        i += 2
      else
        sb.append(c)
        i += 1
    sb.toString

  /** Mermaid label text -> stored (DOT-escaped) form: `<br/>` variants (`<br>`, `<br />`,
    * any case) become the `\n` escape; literal backslashes are escaped so text like a
    * verbatim `\n` in Mermaid source stays verbatim.
    */
  def toStored(mermaidText: String): String =
    TextUtils.escape(LineBreakTag.replaceAllIn(mermaidText, "\n"))
