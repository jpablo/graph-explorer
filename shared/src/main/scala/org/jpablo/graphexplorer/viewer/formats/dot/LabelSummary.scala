package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.graphviz.html.{HtmlCell, HtmlLabel}
import org.jpablo.graphexplorer.graphviz.html.HtmlParser
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue

/** Turning a label VALUE into text for lists, rows and search.
  *
  * A structured label is markup, and printing it raw makes every table node
  * read as `<table border="1" cellborder="0" cellsp…` — long, identical to its
  * neighbours, and mostly boilerplate. [[short]] gives the one line a row
  * wants; [[full]] gives every character the label renders, which is what
  * search must match against (searching the RAW form matches attribute names
  * like `cellborder` in every node, and misses nothing only by accident).
  * The text of an HTML-like label has the backslashes that Graphviz draws (see
  * [[HtmlLabelOps.drawnText]]).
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
    truncate(collapse(headline(label, isRecord)), maxLen)

  /** Every character of text the label renders, markup gone (for search). */
  def full(label: AttrValue, isRecord: Boolean = false): String =
    collapse(parts(label, isRecord).mkString(" "))

  /** The text that the cell `cell` of an HTML table renders, markup gone, on one
    * line.
    */
  def cell(cell: HtmlCell): String =
    collapse(HtmlLabelOps.plainText(cell.content))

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
      else if isRecord then RecordTree.leaves(RecordTree.parse(label.toString)).map(l => RecordTree.displayText(l.text))
      else
        // unescape resolves \n; \l and \r (justified breaks) survive it as
        // literal backslash pairs and split here.
        TextUtils.unescape(label.toString).split('\n').toVector.flatMap(_.split("""\\[lr]""").toVector)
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
    * the lines of a plain/text label.
    */
  private def parts(label: AttrValue, isRecord: Boolean): Vector[String] =
    if HtmlLabels.isHtml(label) then
      HtmlParser.parse(label.toString) match
        case Some(HtmlLabel.Table(tbl)) => HtmlLabelOps.cellTexts(tbl)
        case Some(other)                => Vector(HtmlLabelOps.plainText(other))
        // markup the engine will not render either — show the markup rather than
        // inventing text for it
        case None => Vector(HtmlLabelOps.drawnText(label.toString))
    else if isRecord then RecordTree.leaves(RecordTree.parse(label.toString)).map(l => RecordTree.displayText(l.text))
    else Vector(TextUtils.unescape(label.toString))

  private def collapse(s: String): String =
    s.replaceAll("\\s+", " ").trim

  private def truncate(s: String, maxLen: Int): String =
    if s.length <= maxLen then s else s.take((maxLen - 1).max(1)).trim + "…"

end LabelSummary
