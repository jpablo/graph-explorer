package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.graphviz.html.{HtmlCell, HtmlLabel}
import org.jpablo.graphexplorer.graphviz.html.HtmlParser
import org.jpablo.graphexplorer.graphviz.layout.{NodeSize, RecordLabel}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue

/** Turning a label VALUE into text for lists, rows and search.
  *
  * A structured label is markup, and printing it raw makes every table node
  * read as `<table border="1" cellborder="0" cellsp…` — long, identical to its
  * neighbours, and mostly boilerplate. [[short]] gives the one line a row
  * wants; [[full]] gives every character the label renders, which is what
  * search must match against (searching the RAW form matches attribute names
  * like `cellborder` in every node, and misses nothing only by accident).
  * The text has the backslashes and the line ends that Graphviz draws. An
  * HTML-like label and a string have different rules: see
  * [[HtmlLabelOps.drawnText]] and [[drawnLines]].
  *
  * Each function gets the stored value and not only its text, because the value
  * has the form of the label (see [[HtmlLabels]]): `<a> x | <b> y` is a record
  * or markup.
  */
object LabelSummary:

  /** Generous on purpose: the lists that show summaries scroll sideways, so a
    * character cap here would hide what no amount of scrolling could reveal —
    * it exists only to bound a pathological label (a whole paragraph in a
    * cell), not to fit a column.
    */
  val DefaultMaxLen = 120

  /** A cell/field carries the summary on its own once it has a letter and a
    * little length; below that (`1`, `#`, `✓` — a numbering or icon column)
    * the next one is pulled in. */
  private val MinMeaningful = 3
  private val MaxParts      = 3

  /** One line of markup-free text for a row: the label's "header" — the first
    * meaningful cell of a table, field of a record, or line of plain text —
    * collapsed to a single line and truncated.
    */
  def short(label: AttrValue, isRecord: Boolean = false, maxLen: Int = DefaultMaxLen): String =
    shortText(headline(label, isRecord), maxLen)

  /** `text` on one line, truncated as [[short]] does it. `text` is plain text: it
    * has no escape, no entity and no markup. The title of a Mermaid diagram is
    * such a text.
    */
  def shortText(text: String, maxLen: Int = DefaultMaxLen): String =
    truncate(collapse(text), maxLen)

  /** Every character of text the label renders, markup gone (for search). */
  def full(label: AttrValue, isRecord: Boolean = false): String =
    collapse(parts(label, isRecord).mkString(" "))

  /** The text that the cell `cell` of an HTML table renders, markup gone, on one
    * line.
    */
  def cell(cell: HtmlCell): String =
    collapse(HtmlLabelOps.plainText(cell.content))

  /** The text that a record field renders, on one line. `text` is the stored text
    * of the field, with its escapes: the text of a [[RecordTree.Leaf]].
    */
  def field(text: String): String =
    collapse(drawnLines(text).mkString(" "))

  /** The label's text as display LINES, for a renderer that stacks them (the
    * 3D pill): the BR-separated spans of an HTML text label, the cells of a
    * table, the fields of a record, or a plain label's \n/\l/\r lines. Where
    * [[short]] joins the first meaningful parts into one line, this keeps
    * the label's own line structure.
    */
  def lines(label: AttrValue, isRecord: Boolean = false, maxLen: Int = DefaultMaxLen, maxLines: Int = 8): Vector[String] =
    val raw: Vector[String] =
      if HtmlLabels.isHtml(label) then
        HtmlParser.parse(label.toString) match
          // The one case parts() flattens: a text label's spans ARE its lines.
          case Some(HtmlLabel.Text(t))    => HtmlLabelOps.drawnLines(t).toVector
          case Some(HtmlLabel.Table(tbl)) => HtmlLabelOps.cellTexts(tbl)
          case Some(other)                => Vector(HtmlLabelOps.plainText(other))
          case None                       => Vector(HtmlLabelOps.drawnText(label.toString))
      else if isRecord then recordFields(label.toString)
      else drawnLines(label.toString)
    val cleaned = raw.map(collapse).filter(_.nonEmpty).map(truncate(_, maxLen))
    if cleaned.size <= maxLines then cleaned
    else cleaned.take(maxLines - 1) :+ "…"

  private def headline(label: AttrValue, isRecord: Boolean): String =
    val ps = parts(label, isRecord).filter(_.trim.nonEmpty)
    if ps.isEmpty then ""
    else
      // Take the first part, then keep pulling while what we have is too weak
      // to identify the node. Length alone is the WRONG test: "Task 1" is a
      // perfect summary at 6 characters, and appending to it ("Task 1 1
      // Choose Menu") is strictly worse — so the trigger is having no letter
      // at all, or being shorter than a couple of characters.
      var taken = Vector(ps.head)
      while taken.length < MaxParts && ps.length > taken.length && isWeak(taken.mkString(" ")) do
        taken = taken :+ ps(taken.length)
      taken.mkString(" ")

  private def isWeak(s: String): Boolean =
    val t = s.trim
    t.length < MinMeaningful || !t.exists(_.isLetter)

  /** The label's text pieces in reading order: table cells, record fields, or
    * the whole text of a plain/text label.
    */
  private def parts(label: AttrValue, isRecord: Boolean): Vector[String] =
    if HtmlLabels.isHtml(label) then
      HtmlParser.parse(label.toString) match
        case Some(HtmlLabel.Table(tbl)) => HtmlLabelOps.cellTexts(tbl)
        case Some(other)                => Vector(HtmlLabelOps.plainText(other))
        // markup the engine will not render either — show the markup rather than
        // inventing text for it
        case None => Vector(HtmlLabelOps.drawnText(label.toString))
    else if isRecord then recordFields(label.toString)
    else Vector(drawnLines(label.toString).mkString(" "))

  /** The drawn text of each field of a record label, in field order.
    *
    * The fields come from the parser of the engine and not from [[RecordTree]].
    * The text of a [[RecordTree.Leaf]] has the canonical form for an edit: it has
    * no control character and no single backslash at its end. The engine reads
    * the two. For example, it draws `a\` + a tab + `b` with the tab.
    */
  private def recordFields(label: String): Vector[String] =
    def texts(f: RecordLabel.Field): Vector[String] =
      if f.isLeaf then f.text.toVector.map(field) else f.flds.flatMap(texts)
    texts(RecordLabel.parse(label, topLR = true))

  /** The lines of a string label, or of one record field, as Graphviz draws
    * them. The engine has the rule ([[NodeSize.labelLinesJust]]): `\n`, `\l` and
    * `\r` end a line, each other pair `\c` gives `c`, and an entity gives its
    * character.
    *
    * An escape for a name stays as it is in the source (see
    * [[keepNameEscapes]]).
    */
  private def drawnLines(text: String): Vector[String] =
    NodeSize.labelLinesJust(keepNameEscapes(text), NodeSize.LabelCtx.Plain).map(_._1).toVector

  /** `text` with `\\N` for `\N`, and the same for `\G`, `\E`, `\T`, `\H` and
    * `\L`. The names of the element and of the graph are not known here. Thus
    * the list shows the escape, and not a wrong text.
    *
    * The pattern also reads the pair `\\`, and that pair does not change. Thus
    * the second backslash of `\\N` does not start an escape.
    */
  private def keepNameEscapes(text: String): String =
    text.replaceAll("""\\\\|\\(?=[NGETHL])""", """\\\\""")

  private def collapse(s: String): String =
    s.replaceAll("\\s+", " ").trim

  private def truncate(s: String, maxLen: Int): String =
    if s.length <= maxLen then s else s.take((maxLen - 1).max(1)).trim + "…"

end LabelSummary
