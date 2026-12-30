package org.jpablo.graphexplorer.viewer.components.labelEditor

import org.jpablo.graphexplorer.graphviz.html.*
import org.jpablo.graphexplorer.viewer.components.labelEditor.LabelSchema.*
import org.jpablo.graphexplorer.viewer.components.proseMirror.{Mark, Node}
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelText}

import scala.annotation.tailrec
import scala.scalajs.js

/** The converters between a label and a document of [[LabelSchema]].
  *
  * A label is the text of a label dialog for a Graphviz label: HTML-like
  * markup, or plain text with real line breaks and with each other escape as it
  * is in the source (see `LabelSyntax`). `LabelText` tells which. The document
  * of a plain text shows each escape as text.
  */
object ProseLabel:

  // ---- HtmlText and documents ------------------------------------------------

  /** The document of a text label. Each line of the label gives a line. Each
    * run gives a text node with the marks of its font. The `font` mark holds
    * the attributes of the run itself: FACE, POINT-SIZE and COLOR.
    *
    * A run with `sub` and `sup` keeps `sub`, because the canvas draws it as
    * `sub`. An empty run gives no text node. A label with no lines gives one
    * empty line.
    */
  def toDoc(text: HtmlText): Node =
    schema.node(Doc, null, linesOf(text), js.Array())

  /** The line nodes of a text, as [[toDoc]] gives them. */
  private def linesOf(text: HtmlText): js.Array[Node] =
    val spans = if text.spans.isEmpty then List(HtmlSpan(Nil, None)) else text.spans
    js.Array(spans.map(lineNode)*)

  private def lineNode(span: HtmlSpan): Node =
    val texts = span.items.filter(_.str.nonEmpty).map(item => schema.text(item.str, marksOf(item.font)))
    val align = stringOrNull(span.align.map(alignValue))
    schema.node(Line, js.Dictionary[js.Any](AlignName -> align), js.Array(texts*), js.Array())

  private def marksOf(f: HtmlFont): js.Array[Mark] =
    val font =
      Option.when(f.name.isDefined || f.size.isDefined || f.color.isDefined):
        schema.mark(
          Font,
          js.Dictionary[js.Any](
            "face"  -> stringOrNull(f.name),
            "size"  -> numberOrNull(f.size),
            "color" -> stringOrNull(f.color)
          )
        )
    val flags = List(
      f.bold      -> Bold,
      f.italic    -> Italic,
      f.underline -> Underline,
      f.overline  -> Overline,
      f.strike    -> Strike,
      f.sub       -> Sub,
      (f.sup && !f.sub) -> Sup
    ).collect { case (true, name) => schema.mark(name, null) }
    js.Array((font.toList ++ flags)*)

  /** The text label of a document. Adjacent runs of the same font are one run.
    * The result is in the form of [[normalize]].
    */
  def fromDoc(doc: Node): HtmlText =
    val spans = children(doc).map: line =>
      val items = children(line).flatMap(n => n.text.toOption.map(s => HtmlItem(s, fontOf(n.marks))))
      HtmlSpan(items, stringAttr(line.attrs, AlignName).flatMap(alignOf))
    normalize(HtmlText(spans))

  private def children(node: Node): List[Node] =
    (0 until node.childCount).toList.map(node.child)

  private def fontOf(marks: js.Array[Mark]): HtmlFont =
    def has(name: String) = marks.exists(_.`type`.name == name)
    val font = marks.find(_.`type`.name == Font)
    HtmlFont(
      size      = font.flatMap(m => numberAttr(m.attrs, "size")),
      name      = font.flatMap(m => stringAttr(m.attrs, "face")),
      color     = font.flatMap(m => stringAttr(m.attrs, "color")),
      bold      = has(Bold),
      italic    = has(Italic),
      underline = has(Underline),
      strike    = has(Strike),
      sub       = has(Sub),
      sup       = has(Sup),
      overline  = has(Overline)
    )

  private def alignValue(a: HtmlAlign): String = a match
    case HtmlAlign.Left   => AlignLeft
    case HtmlAlign.Center => AlignCenter
    case HtmlAlign.Right  => AlignRight
    case HtmlAlign.Text_  => AlignText

  private def alignOf(value: String): Option[HtmlAlign] = value match
    case AlignLeft   => Some(HtmlAlign.Left)
    case AlignCenter => Some(HtmlAlign.Center)
    case AlignRight  => Some(HtmlAlign.Right)
    case AlignText   => Some(HtmlAlign.Text_)
    case _           => None

  /** The text with the empty runs removed and the adjacent runs of the same
    * font joined. `HtmlParser.parse` gives this form for the markup of
    * `HtmlWriter.write`.
    */
  def normalize(text: HtmlText): HtmlText =
    HtmlText(text.spans.map(span => span.copy(items = joinRuns(span.items))))

  private def joinRuns(items: List[HtmlItem]): List[HtmlItem] =
    items
      .filter(_.str.nonEmpty)
      .foldLeft(List.empty[HtmlItem]):
        case (prev :: rest, item) if prev.font == item.font => prev.copy(str = prev.str + item.str) :: rest
        case (acc, item)                                     => item :: acc
      .reverse

  // ---- label texts -----------------------------------------------------------

  /** The document of a plain text. Each "\n" starts a new line. */
  def fromPlain(text: String): Node =
    toDoc(HtmlText(text.split("\n", -1).toList.map(l => HtmlSpan(List(HtmlItem(l, HtmlFont())), None))))

  /** The document of markup that is a text label. None for a table, an image
    * or markup that does not parse.
    */
  def fromMarkup(markup: String): Option[Node] =
    HtmlParser.parse(markup).collect { case HtmlLabel.Text(text) => toDoc(text) }

  /** The document of the text of a label dialog, or None when the formatted
    * editor cannot edit it (see [[canEdit]]).
    */
  def fromLabelText(original: LabelText): Option[Node] =
    if !original.html then Some(fromPlain(original.text))
    else if canEdit(original) then fromMarkup(original.text).orElse(tableDoc(original.text))
    else None

  /** True when the formatted editor can edit the text of a label dialog: plain
    * text, valid markup of a text label, or valid markup of a table whose
    * cells [[TableMarkup]] finds.
    *
    * A table and an image give false. Markup with an error gives false, also
    * when `HtmlParser.parse` reads it: the dialog shows the error, and the
    * user corrects the source. A text label with an `<IMG>` gives false,
    * because the document has no image and an edit removes it.
    */
  def canEdit(original: LabelText): Boolean =
    if !original.html then true
    else
      HtmlParser.parseOrError(original.text) match
        case Right(HtmlLabel.Text(_))  => !original.text.toLowerCase.contains("<img")
        case Right(HtmlLabel.Table(_)) => tableDoc(original.text).isDefined
        case _                         => false

  /** The text for the label dialog after an edit of `doc`, with its form. The
    * editor knows the form of its result, so it does not read it from the text.
    *
    *   - When `doc` is equal to the document of `original`, the result is
    *     `original`. Thus an open and a save do not write hand-written markup
    *     again.
    *   - When `doc` is a table, the result is `original` with the content of
    *     each changed cell written again (see [[tableText]]).
    *   - When `doc` has a mark or an alignment, the result is the markup of
    *     `HtmlWriter.write`. When `original` is a string, the escapes of `doc`
    *     are escapes of a plain label, and the markup draws the same (see
    *     [[plainToMarkup]]). In the document of markup, `\l` is text, so it
    *     stays.
    *   - Else `doc` is only text. When [[staysMarkup]] is false, the result is a
    *     string: the lines with "\n" between them. The string of `a <b>c</b>`
    *     shows the tags, so it needs no markup.
    */
  def toLabelText(doc: Node, original: LabelText): LabelText =
    if fromLabelText(original).exists(_.eq(doc)) then original
    else if isTable(doc) then LabelText(tableText(doc, original.text), html = true)
    else
      val text      = fromDoc(doc)
      val formatted = text.spans.exists(span => span.align.isDefined || span.items.exists(_.font != HtmlFont()))
      val plain     = text.spans.map(_.items.map(_.str).mkString).mkString("\n")
      if formatted || staysMarkup(plain, original) then
        val markup = HtmlWriter.write(if original.html then text else plainToMarkup(text))
        // An alignment of an empty last line can give no markup. An empty label is a string.
        LabelText(markup, html = markup.nonEmpty)
      else LabelText(plain, html = false)

  /** True when the text `plain`, which has no marks and no alignment, stays an
    * HTML-like label:
    *   - `original` is an HTML-like label with no tag, for example `<hello>`.
    *     The person did not remove a format, so the form does not change.
    *   - `original` is an HTML-like label, and `plain` has the text of a tag. A
    *     string can draw another label, because it reads `\l` as an escape and
    *     the `<b>` of a record as a port.
    *
    * A blank text is a string, as in `LabelSyntax.typed`.
    */
  private def staysMarkup(plain: String, original: LabelText): Boolean =
    original.html && !plain.isBlank && (!HtmlLabels.isHtml(original.text) || HtmlLabels.isHtml(plain))

  /** The lines of a plain text, with the escapes of a plain label in the form
    * of markup. Graphviz then draws the same lines:
    *   - `\l` and `\r` end an aligned line, and `\n` ends a line. Markup has only
    *     `<BR/>` for them.
    *   - `\N`, `\G`, `\E`, `\T`, `\H`, `\L` and `\\` have the same meaning in
    *     markup, so they stay. Graphviz reads them in one run at a time, so the
    *     two characters go into one run.
    *   - Each other pair becomes its character. Markup shows the backslash.
    *   - A backslash with no character to escape is one backslash, as in
    *     `LabelSyntax.toLabel`.
    *   - An empty last line goes away. Graphviz draws no line after the last
    *     line break of a plain label, but `HtmlWriter.write` writes a `<BR/>`
    *     for such a line.
    *
    * The font of a pair is the font of its second character.
    *
    * One difference stays. Graphviz does not replace each name escape in each
    * label, for example `\E` of a node and `\N` of an arrow. A plain label then
    * shows `E` or `N`, and markup shows `\E` or `\N`.
    */
  private def plainToMarkup(text: HtmlText): HtmlText =
    val lines = text.spans.flatMap(splitAtEscapes)
    HtmlText(if lines.size > 1 && lines.last.items.isEmpty then lines.init else lines)

  /** The lines that Graphviz makes from one line of a plain text. An escape that gives no alignment keeps the
    * alignment of `line`.
    */
  private def splitAtEscapes(line: HtmlSpan): List[HtmlSpan] =
    @tailrec
    def loop(rest: List[HtmlItem], current: List[HtmlItem], done: List[HtmlSpan]): List[HtmlSpan] =
      def ended(align: Option[HtmlAlign]) = HtmlSpan(current.reverse, align) :: done
      rest match
        case HtmlItem("\\", _) :: (second @ HtmlItem(c, font)) :: after =>
          c match
            case "l"                                      => loop(after, Nil, ended(Some(HtmlAlign.Left)))
            case "r"                                      => loop(after, Nil, ended(Some(HtmlAlign.Right)))
            case "n"                                      => loop(after, Nil, ended(line.align))
            case "N" | "G" | "E" | "T" | "H" | "L" | "\\" => loop(after, HtmlItem(s"\\$c", font) :: current, done)
            case _                                        => loop(after, second :: current, done)
        case HtmlItem("\\", font) :: Nil => loop(Nil, HtmlItem("\\\\", font) :: current, done)
        case character :: after          => loop(after, character :: current, done)
        case Nil                         => ended(line.align).reverse
    // One item for each character: a pair can have two runs. `HtmlWriter.write` joins the items of one font.
    loop(line.items.flatMap(run => run.str.map(c => HtmlItem(c.toString, run.font))), Nil, Nil)

  // ---- tables ------------------------------------------------------------------

  private def isTable(doc: Node): Boolean =
    doc.childCount == 1 && doc.child(0).`type`.name == Table

  /** The document of a table label: one cell node for each `<TD>` of the table.
    * None when the markup is not a table, or when [[TableMarkup]] does not find
    * the same cells as `HtmlParser`.
    */
  def tableDoc(markup: String): Option[Node] =
    (HtmlParser.parse(markup), TableMarkup.cellRanges(markup)) match
      case (Some(HtmlLabel.Table(tbl)), Some(ranges)) if ranges.map(_.size) == tbl.rows.map(_.size) =>
        val rows = tbl.rows.zip(ranges).map: (cells, places) =>
          val cellNodes = cells.zip(places).map((c, place) => cellNode(c, markup.substring(place._1, place._2)))
          schema.node(Row, null, js.Array(cellNodes*), js.Array())
        val tableAttrs = js.Dictionary[js.Any]("bgcolor" -> stringOrNull(tbl.attrs.get("bgcolor")))
        val table      = schema.node(Table, tableAttrs, js.Array(rows*), js.Array())
        Some(schema.node(Doc, null, js.Array(table), js.Array()))
      case _ => None

  /** The node of a cell. `source` is the content of the cell in the markup. A
    * cell with a nested table or an image is a fixed cell.
    */
  private def cellNode(cell: HtmlCell, source: String): Node =
    def int(key: String): Double = cell.attrs.get(key).flatMap(_.trim.toIntOption).filter(_ > 0).getOrElse(1).toDouble
    val attrs = js.Dictionary[js.Any](
      "colspan" -> int("colspan"),
      "rowspan" -> int("rowspan"),
      "align"   -> stringOrNull(cell.attrs.get("align").map(_.trim.toLowerCase)),
      "bgcolor" -> stringOrNull(cell.attrs.get("bgcolor"))
    )
    def fixed(kind: String) = js.Array(schema.node(Fixed, js.Dictionary[js.Any](FixedKind -> kind), js.Array(), js.Array()))
    val content = cell.content match
      case HtmlLabel.Text(text) if !source.toLowerCase.contains("<img") => linesOf(text)
      case HtmlLabel.Table(_)                                            => fixed("table")
      case _                                                             => fixed("image")
    schema.node(Cell, attrs, content, js.Array())

  /** The label of an edited table: `original` with the content of each cell
    * that changed written again with `HtmlWriter.write`. The tags of the table,
    * the white space between them and the cells that did not change keep their
    * bytes. The structure of `doc` is the structure of `original`: the editor
    * does not change it.
    */
  private def tableText(doc: Node, original: String): String =
    (tableDoc(original), TableMarkup.cellRanges(original)) match
      case (Some(before), Some(ranges)) =>
        val oldTable = before.child(0)
        val newTable = doc.child(0)
        val changes =
          for
            (places, r) <- ranges.zipWithIndex
            ((from, to), c) <- places.zipWithIndex
            newCell = newTable.child(r).child(c)
            if !newCell.eq(oldTable.child(r).child(c)) && newCell.child(0).`type`.name == Line
          yield (from, to, HtmlWriter.write(fromDoc(newCell)))
        changes.sortBy(-_._1).foldLeft(original):
          case (text, (from, to, markup)) => text.substring(0, from) + markup + text.substring(to)
      case _ => original

end ProseLabel
