package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.graphviz.html.{HtmlAlign, HtmlCell, HtmlFont, HtmlLabel, HtmlTable, HtmlText}
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, Label}
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes, NodeId, ViewerNode}
import org.jpablo.graphexplorer.viewer.models.AttrStatus.Single

/** The table form of combined nodes: "Combine into Table" and the split of such a table.
  *
  * A record has one fill, one border and one font for all its fields, so a record loses the style of the nodes that
  * it combines. The table form keeps it. Each node goes into one cell of an HTML-like table:
  *
  *   - The outer table has no border. Its `cellspacing` is the gap between two nodes ([[Gap]]).
  *   - Each cell holds a table of one cell with the style of its node: the fill (`bgcolor`), the border (`color`,
  *     `border`), the corners and the line (`style`), and the font (`<font>`). Graphviz allows `rounded` only on a
  *     table, not on a cell, so each node needs a table of its own.
  *   - Graphviz gives each cell of a column (or of a row) the same size, so the nodes get one width with no width
  *     value. A fixed `width` misaligns the text, so the form has none.
  *   - The `port` of each cell is the id of its node, or `f<n>` when the id cannot be a port ([[portNames]]). The
  *     arrows of a node keep their end through that port.
  *
  * [[cells]] reads the same form back, so a split gives the nodes their ids, labels and styles again. A shape that is
  * not a box (an ellipse, a cylinder) has no table form: its cell is a box, as in a record.
  */
object TableStack:

  /** The space between two cells, in points. */
  val Gap = 6

  /** The space between the text of a cell and its border, in points. */
  val Padding = 5

  /** One node of a table: the port of its cell and the attributes of the node. */
  final case class Cell(port: Option[String], attributes: Attributes)

  /** The compass points: a port with one of these names is not a cell port, so a node id like `e` cannot be one. */
  private val Compass = Set("n", "ne", "e", "se", "s", "sw", "w", "nw", "c", "_")

  private val NoOutline = Set("plain", "plaintext", "none")

  // ── combine ───────────────────────────────────────────────────────────────

  /** The port of each node: its id when the id is a simple name that is not a compass point, else `f<index>`. */
  def portNames(ids: Seq[NodeId]): Map[NodeId, String] =
    ids.zipWithIndex.map: (id, i) =>
      id -> (if isSimplePort(id.value) then id.value else s"f$i")
    .toMap

  /** The end of an arrow at a cell: the port of the cell, with the compass point of the old end when it had one. */
  def cellEnd(cellPort: String, oldPort: Option[String]): String =
    oldPort.map(_.split(':').last).filter(p => Compass.contains(p.toLowerCase)).fold(cellPort)(c => s"$cellPort:$c")

  /** The port of a cell in the end of an arrow, with no compass point: `eufy` for `eufy:w`. */
  def cellPort(end: String): String =
    end.split(':') match
      case Array(port, compass) if Compass.contains(compass.toLowerCase) => port
      case _                                                             => end

  private def isSimplePort(name: String): Boolean =
    name.nonEmpty && name.forall(c => c.isLetterOrDigit || c == '_') && !Compass.contains(name.toLowerCase)

  /** The label of the combined node: a table with one cell for each node, in the order of `cells`. `vertical` puts
    * each cell in a row of its own, else all cells are in one row. `defaults` are the `node [...]` attributes of the
    * graph: a node with no value of its own takes theirs, as in Graphviz. The markup is in the canonical form of
    * [[HtmlLabelOps]].
    */
  def markup(cells: Seq[(String, ViewerNode)], vertical: Boolean, defaults: Attributes = Attributes.empty): String =
    val tds = cells.map: (port, node) =>
      val style = Style(node, defaults)
      val extra =
        style.attr("tooltip").map(t => s""" tooltip="${escAttr(t)}"""").getOrElse("") +
          style.attr("URL").orElse(style.attr("href")).map(u => s""" href="${escAttr(u)}"""").getOrElse("")
      s"""<td port="${escAttr(port)}"$extra>${innerTable(style)}</td>"""
    val rows = if vertical then tds.map(td => s"<tr>$td</tr>").mkString else s"<tr>${tds.mkString}</tr>"
    val raw  = s"""<table border="0" cellborder="0" cellspacing="$Gap" cellpadding="0">$rows</table>"""
    HtmlLabelOps.parseTable(raw).fold(raw)(HtmlLabelOps.printTable)

  /** The style of a plain node: no fill, no line style, no corners. The values are explicit, so the DOT printer writes
    * `style=""`, and a `filled` style of the `node [...]` defaults does not paint a box behind the table.
    */
  private val plainStyle =
    StyleSubAttributes(Single(false), Single(false), Single(false), Single(BorderStyle.default), Single(CornerStyle.default))

  /** The attributes of the combined node: a `plain` shape, so only the table draws. */
  def nodeAttributes(markup: String): Attributes =
    Attributes.of("shape" -> "plain") ++ plainStyle.toAttributes + (Label.attrId -> AttrValue(AttrEq(markup, html = true)))

  /** The values of a node that the table form reads: its own values, else the `node [...]` defaults.
    *
    * The viewer keeps `style` as sub-attributes (fill, corner, line: [[StyleSubAttributes]]). A graph from other code
    * can have a plain `style` value. Both count.
    */
  private final case class Style(node: ViewerNode, defaults: Attributes):
    def attr(key: String): Option[String] =
      def in(attrs: Attributes) = attrs.get(AttributeId(key)).map(_.toString.trim).filter(_.nonEmpty)
      in(node.attributes).orElse(in(defaults))

    val tokens: Set[String] =
      val sub = StyleSubAttributes.fromExpandedAttributes(node.attributes).combine(StyleSubAttributes.fromExpandedAttributes(defaults))
      (attr("style").toList.flatMap(_.split(',')) ++ sub.toStyleStrings.toList.flatMap(_.split(','))).map(_.trim).filter(_.nonEmpty).toSet

    def label: AttrValue = node.label
    def id: String       = node.id.value

  /** The table of one cell that keeps the style of a node. */
  private def innerTable(node: Style): String =
    val styles  = node.tokens
    val shape   = node.attr("shape").getOrElse("ellipse")
    val outline = !NoOutline.contains(shape) && !node.attr("peripheries").contains("0") && !styles.contains("invis")
    // Graphviz fills with `fillcolor`, else with `color`, else with light grey.
    val fill = Option.when(styles.contains("filled"))(node.attr("fillcolor").orElse(node.attr("color")).getOrElse("lightgrey"))
    val border =
      if !outline then 0 else node.attr("penwidth").flatMap(_.toDoubleOption).fold(1)(w => math.max(1, math.round(w).toInt))
    val lines   = List("dashed", "dotted").filter(styles.contains)
    val rounded = styles.contains("rounded") || shape == "Mrecord"
    val style   = ((if rounded then List("rounded") else Nil) ++ lines).mkString(",")
    val attrs = List(
      Some("border" -> border.toString),
      Some("cellborder" -> "0"),
      Some("cellpadding" -> Padding.toString),
      Some("cellspacing" -> "0"),
      fill.map("bgcolor" -> _),
      Option.when(outline)("color" -> node.attr("color").getOrElse("black")),
      Option.when(style.nonEmpty)("style" -> style)
    ).flatten
    s"<table${attrs.map((k, v) => s""" $k="${escAttr(v)}"""").mkString}><tr><td>${content(node)}</td></tr></table>"

  /** The label of a node as the content of a cell, in the font of the node. */
  private def content(node: Style): String =
    val body = node.label.value match
      case eq: AttrEq if eq.html => eq.value
      case _                     => plainToMarkup(labelText(node))
    val font =
      node.attr("fontname").map(f => s""" face="${escAttr(f)}"""").getOrElse("") +
        node.attr("fontsize").map(s => s""" point-size="${escAttr(s)}"""").getOrElse("") +
        node.attr("fontcolor").map(c => s""" color="${escAttr(c)}"""").getOrElse("")
    if font.isEmpty then body else s"<font$font>$body</font>"

  /** The text of a plain label. A node with no label shows its id, as `\N` does. */
  private def labelText(node: Style): String =
    val raw = node.label.toString
    if raw.isEmpty then node.id else raw.replace("\\N", node.id)

  /** A plain DOT label as markup: `\n`, `\l` and `\r` end a line (centred, left, right), `\\` is a backslash, and
    * `&`, `<`, `>` are escaped.
    */
  private def plainToMarkup(text: String): String =
    val sb = StringBuilder()
    var i  = 0
    while i < text.length do
      text(i) match
        case '\\' if i + 1 < text.length =>
          text(i + 1) match
            case 'n'   => sb ++= "<br/>"
            case 'l'   => sb ++= """<br align="left"/>"""
            case 'r'   => sb ++= """<br align="right"/>"""
            case other => sb ++= escText(other.toString)
          i += 2
        case '\n' =>
          sb ++= "<br/>"
          i += 1
        case c =>
          sb ++= escText(c.toString)
          i += 1
    sb.toString

  // ── order ─────────────────────────────────────────────────────────────────

  /** The order of the cells and the direction of the table, from the drawing.
    *
    * The table keeps what the person sees. Nodes that are spread more up and down than across become rows, from the
    * top down. Else they become one row, from left to right. `positions` has the center of each drawn node, with the
    * y axis up, as Graphviz gives it. With no position for a node, the order of `ids` stays, and the direction comes
    * from the rank direction: a left-to-right graph stacks its ranks up and down.
    */
  def order(ids: Seq[NodeId], positions: Map[String, (Double, Double)], leftToRight: Boolean): (Vector[NodeId], Boolean) =
    val placed = ids.flatMap(id => positions.get(id.value).map(id -> _))
    if placed.size != ids.size || placed.isEmpty then (ids.toVector, leftToRight)
    else
      val xs       = placed.map(_._2._1)
      val ys       = placed.map(_._2._2)
      val vertical = ys.max - ys.min >= xs.max - xs.min
      val sorted =
        if vertical then placed.sortBy((_, p) => (-p._2, p._1))
        else placed.sortBy((_, p) => (p._1, -p._2))
      (sorted.map(_._1).toVector, vertical)

  // ── split ─────────────────────────────────────────────────────────────────

  /** The nodes of a table of the combine form, when the label of `node` is one: an HTML table that is one column or
    * one row, with a `port` on each cell.
    */
  def cells(node: ViewerNode): Option[Vector[Cell]] =
    node.label.value match
      case eq: AttrEq if eq.html => HtmlLabelOps.parseTable(eq.value).flatMap(cellsOf)
      case _                     => None

  private def cellsOf(table: HtmlTable): Option[Vector[Cell]] =
    val flat  = table.rows.flatten
    val stack = flat.nonEmpty && (table.rows.size == 1 || table.rows.forall(_.size == 1)) && flat.forall(_.attrs.contains("port"))
    Option.when(stack)(flat.toVector.map(cell => Cell(cell.attrs.get("port"), cellAttributes(cell))))

  private def cellAttributes(cell: HtmlCell): Attributes =
    val links = cell.attrs.get("tooltip").map("tooltip" -> _).toList ++ cell.attrs.get("href").map("URL" -> _).toList
    cell.content match
      case HtmlLabel.Table(inner) if inner.rows.size == 1 && inner.rows.head.size == 1 =>
        Attributes.of((("shape" -> "box") :: boxAttributes(inner) ++ links)*) ++ styleOf(inner).toAttributes ++
          labelAttributes(inner.rows.head.head.content)
      case other =>
        Attributes.of((("shape" -> "plaintext") :: links)*) ++ plainStyle.toAttributes ++ labelAttributes(other)

  /** The colors and the line of a node from the table of its cell: the inverse of [[innerTable]]. */
  private def boxAttributes(inner: HtmlTable): List[(String, String)] =
    List(
      inner.attrs.get("bgcolor").map("fillcolor" -> _),
      inner.attrs.get("color").map("color" -> _),
      Option.when(inner.border == 0)("peripheries" -> "0"),
      Option.when(inner.border > 1)("penwidth" -> inner.border.toString)
    ).flatten

  /** The style of a node from the table of its cell, with each value explicit: a split node does not take the style
    * of the `node [...]` defaults. A fill goes with its `fillcolor`, as the DOT printer of the viewer requires.
    */
  private def styleOf(inner: HtmlTable): StyleSubAttributes =
    val tokens = inner.attrs.get("style").toList.flatMap(_.split(',')).map(_.trim.toLowerCase).toSet
    StyleSubAttributes(
      fill = Single(inner.attrs.contains("bgcolor")),
      bold = Single(false),
      invisible = Single(false),
      border = Single(if tokens("dashed") then BorderStyle.dashed else if tokens("dotted") then BorderStyle.dotted else BorderStyle.solid),
      corner = Single(if tokens("rounded") then CornerStyle.rounded else CornerStyle.normal)
    )

  /** The label of a node from the content of a cell. A text in one plain font becomes a plain label with that font;
    * any other content stays HTML.
    */
  private def labelAttributes(content: HtmlLabel): Attributes =
    def html(markup: String) = Attributes(Map(Label.attrId -> AttrValue(AttrEq(markup, html = true))))
    content match
      case HtmlLabel.Text(text) =>
        plainFont(text) match
          case Some(font) =>
            val fontAttrs = List(
              font.name.map("fontname" -> _),
              font.size.map(s => "fontsize" -> fmtNum(s)),
              font.color.map("fontcolor" -> _)
            ).flatten
            Attributes.of(fontAttrs*) + (Label.attrId -> AttrValue(plainText(text)))
          case None => html(HtmlLabelOps.printText(text))
      case HtmlLabel.Table(t) => html(HtmlLabelOps.printTable(t))
      case image              => html(HtmlLabelOps.printLabel(image))

  /** The one font of a text, when all its runs have it and none is bold, italic or another style. */
  private def plainFont(text: HtmlText): Option[HtmlFont] =
    val fonts = text.spans.flatMap(_.items).map(_.font).distinct
    fonts match
      case Nil => Some(HtmlFont())
      case List(f) if !(f.bold || f.italic || f.underline || f.overline || f.sup || f.sub || f.strike) => Some(f)
      case _ => None

  /** A text as a plain DOT label: the inverse of [[plainToMarkup]]. */
  private def plainText(text: HtmlText): String =
    val count = text.spans.size
    text.spans.zipWithIndex.map: (span, i) =>
      val line = span.items.map(_.str.replace("\\", "\\\\")).mkString
      val end = span.align match
        case Some(HtmlAlign.Left)  => "\\l"
        case Some(HtmlAlign.Right) => "\\r"
        case _                     => if i < count - 1 then "\\n" else ""
      line + end
    .mkString

  private def escText(s: String): String =
    s.flatMap:
      case '&' => "&amp;"
      case '<' => "&lt;"
      case '>' => "&gt;"
      case c   => c.toString

  private def escAttr(s: String): String =
    escText(s).replace("\"", "&quot;")

  private def fmtNum(d: Double): String =
    if d == d.toLong.toDouble then d.toLong.toString else d.toString
