package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, TextUtils}

/** Translates label text between the stored form and Mermaid's form.
  *
  * Labels are stored DOT-escaped (`\n` is a line break, `\\` a literal backslash — see
  * formats.dot.TextUtils), which Graphviz honors but Mermaid renders literally: Mermaid's
  * line-break syntax is `<br/>`.
  *
  * A text with markup (see [[isMarkup]]) is an HTML-like label in the graph, and Graphviz draws
  * `\n` in such a label as text. Thus its stored form keeps `<br/>` for a line break. The stored
  * form of each other text is a string, with `\n`.
  *
  * Law: `fromStored(toStored(text)) == text`, for each text in which each line break is `<br/>`.
  * Thus a label survives a Mermaid round trip.
  *
  * A label dialog uses the same functions (see `LabelSyntax.Mermaid`). [[dialogText]] gives its
  * text, and [[toStored]] reads it.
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

  /** Stored (DOT-escaped) label -> the text of a label dialog: the text of [[fromStored]], with a
    * real line break for each `<br/>`.
    */
  def dialogText(stored: String): String = withRealLineBreaks(fromStored(stored))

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

  /** True when the Mermaid label text `mermaidText` is an HTML-like label in the graph: it has a
    * tag that is not a `<br/>`. A `<br/>` is only the line break of Mermaid, thus it does not
    * count.
    */
  def isMarkup(mermaidText: String): Boolean = HtmlLabels.isHtml(withRealLineBreaks(mermaidText))

  /** Mermaid label text -> stored (DOT-escaped) form. The content gives the form of the label (see
    * [[isMarkup]]).
    */
  def toStored(mermaidText: String): String = toStored(mermaidText, isMarkup(mermaidText))

  /** Mermaid label text -> stored (DOT-escaped) form, for a known form of the label. Each `<br/>`
    * variant (`<br>`, `<br />`, any case) and each real line break becomes `<br/>` in an HTML-like
    * label, and the `\n` escape in a string. Literal backslashes are escaped so text like a
    * verbatim `\n` in Mermaid source stays verbatim.
    */
  def toStored(mermaidText: String, html: Boolean): String =
    val lineEnd = if html then "<br/>" else "\\n"
    withRealLineBreaks(mermaidText).split("\n", -1).map(TextUtils.escape).mkString(lineEnd)

  /** `mermaidText` with a real line break for each `<br/>` variant. */
  private def withRealLineBreaks(mermaidText: String): String =
    LineBreakTag.replaceAllIn(mermaidText, "\n")
