package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, Color, DotAttribute, FillColor, FontColor, FontName, FontSize, PenColor, PenWidth, Style}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** The rows of a panel that read the CSS of a Mermaid text (`style a fill:#f9f`, `linkStyle 0 stroke:#f00`, `classDef`).
  *
  * There is one table for each kind of element. The read of a row (`AttributesOps.getAttributesUpdatesById`) and the
  * write of a row (`AttributesOps.updateAttributes`) use the same table. Thus a write removes the declaration that the
  * row reads. The printer (`FromViewerGraph`) has the inverse of the table.
  *
  * A table has only the rows that the printer can write. Thus a write never removes a declaration and then loses the new
  * value. The printer does not write the dash of a subgraph, so the table of a subgraph has no dash.
  */
object MermaidCssRows:

  /** A row that reads one CSS property.
    *
    * @param attribute the attribute of the row
    * @param property  the CSS property, in lower case
    * @param read      the value of the row for a value of the property. None when the row cannot show the value
    */
  final case class CssRow(attribute: AttributeId, property: String, read: String => Option[String])

  /** The rows of a node. */
  val node: Vector[CssRow] = row(FillColor, "fill") +: common(stroke = Color) :+ dash(BorderStyle)

  /** The rows of a subgraph. */
  val group: Vector[CssRow] = row(FillColor, "fill") +: common(stroke = PenColor)

  /** The rows of a link. */
  val arrow: Vector[CssRow] = common(stroke = Color) :+ dash(Style)

  /** The rows of the element `id`. */
  def of(id: ElementId): Vector[CssRow] = id match
    case _: NodeId  => node
    case _: ArrowId => arrow
    case _: GroupId => group

  /** The values that the CSS declarations `css` give to `rows`. A row shows a comma with no escape `\,`. */
  def values(rows: Vector[CssRow], css: VectorMap[String, String]): Map[AttributeId, AttrValue] =
    val values =
      for
        row   <- rows
        text  <- css.get(row.property)
        value <- row.read(MermaidStyleDeclarations.unescapeCommas(text))
      yield row.attribute -> AttrValue(value)
    values.toMap

  /** The dash pattern that the printer writes for the border style `style`. None for `solid`, which has no pattern. */
  def dashPattern(style: String): Option[String] = style match
    case "dashed" => Some("6 4")
    case "dotted" => Some(DottedPattern)
    case _        => None

  private val DottedPattern = "2 2"

  /** The border style of the dash pattern `pattern`: `dotted` for the pattern that the printer writes for it, `solid` for
    * `none` and for a pattern of zeros, and `dashed` for each other pattern. An empty text is not a pattern. CSS permits
    * spaces and commas between the lengths.
    */
  private def borderStyleOf(pattern: String): Option[String] =
    val lengths = pattern.split("[\\s,]+").toVector.filter(_.nonEmpty)
    val isSolid = lengths == Vector("none") || lengths.forall(cssNumber(_).exists(_.toDouble == 0))
    Option.when(lengths.nonEmpty):
      val style =
        if isSolid then BorderStyle.solid
        else if lengths.mkString(" ") == DottedPattern then BorderStyle.dotted
        else BorderStyle.dashed
      style.toString

  private def row(attribute: DotAttribute[?], property: String, read: String => Option[String] = Some(_)): CssRow =
    CssRow(attribute.attrId, property, read)

  private def dash(attribute: DotAttribute[?]): CssRow = row(attribute, "stroke-dasharray", borderStyleOf)

  /** The rows that each kind of element has. `stroke` is the attribute of the border color. */
  private def common(stroke: DotAttribute[?]): Vector[CssRow] = Vector(
    row(stroke, "stroke"),
    row(PenWidth, "stroke-width", cssNumber),
    row(FontColor, "color"),
    row(FontName, "font-family"),
    row(FontSize, "font-size", cssNumber)
  )

  private val CssNumberWithOptionalUnit = raw"""([+-]?\d*\.?\d+)(?:[a-zA-Z%]+)?""".r

  /** The number of a CSS length such as `4px`, without its unit. */
  private def cssNumber(rawValue: String): Option[String] =
    rawValue.trim match
      case CssNumberWithOptionalUnit(number) => Some(number)
      case _                                 => None

end MermaidCssRows
