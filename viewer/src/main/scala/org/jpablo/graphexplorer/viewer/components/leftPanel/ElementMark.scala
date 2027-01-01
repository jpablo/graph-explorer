package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.color.{Srgb, x11Colors}
import org.jpablo.graphexplorer.viewer.components.attributes.previews.{MermaidShapePreview, ShapePreview}
import org.jpablo.graphexplorer.viewer.components.labelEditor.LabelPreview
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, CornerStyle, FillColor, Shape, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** The figure of a mark. */
enum MarkFigure derives CanEqual:
  /** A shape of Graphviz. */
  case Dot(shape: Shape)

  /** A figure of Mermaid that Graphviz does not have. */
  case Mermaid(name: String)

  /** A box with round corners. */
  case RoundBox

  /** A record: a box with two fields. */
  case Record

  /** A node that is only text. */
  case Text

  /** A node that is only a table of HTML. */
  case Table

  /** A group of elements. */
  case Group

/** The small picture of a node or of a group in a list: what the drawing shows, in the size of a letter.
  *
  * @param fill the color that fills the element, as the source gives it, or None for no fill
  * @param line the color of its line, when the source gives one
  */
final case class ElementMark(figure: MarkFigure, fill: Option[String], line: Option[String]) derives CanEqual

object ElementMark:

  /** @param mermaid the values of the inspector rows of the node (see `ViewerGraph.rowValues`) when Mermaid draws the
    *                diagram, else None. They include the values of the CSS of the text.
    */
  def ofNode(graph: ViewerGraph, id: NodeId, mermaid: Option[Attributes] = None): ElementMark =
    val attributes               = LabelPreview.drawnNodeAttributes(graph, id)
    def value(name: AttributeId) = attributes.get(name).map(_.toString.trim).filter(_.nonEmpty)
    // The attributes of `drawnNodeAttributes` have no Mermaid names.
    val figure = ElementText.mermaidFigure(graph, id, isDrawnByMermaid = mermaid.isDefined)
    def css(name: AttributeId) = mermaid.flatMap(_.get(name)).map(_.toString.trim).filter(_.nonEmpty)
    val rounded =
      value(CornerStyle.attrId).contains(CornerStyle.rounded.toString) ||
        value(Style.attrId).exists(_.split(',').map(_.trim).contains(CornerStyle.rounded.toString))
    // Graphviz draws a box for a name that it does not know.
    val dot = value(Shape.attrId).flatMap(Shape.fromString).getOrElse(Shape.box) match
      case Shape.record                                        => MarkFigure.Record
      case Shape.none | Shape.plain | Shape.plaintext          => MarkFigure.Text
      case Shape.box | Shape.rect | Shape.rectangle if rounded => MarkFigure.RoundBox
      case shape                                               => MarkFigure.Dot(plainShape(shape))
    ElementMark(
      figure = figure.fold(dot)(p => MarkFigure.Mermaid(p.name)),
      fill = ElementText.nodeFill(graph, id).orElse(css(FillColor.attrId)),
      line = value(Color.attrId).orElse(css(Color.attrId))
    )

  /** The shape with no lines inside it. A mark has the size of a letter, and it has no room for these lines. */
  private def plainShape(shape: Shape): Shape = shape match
    case Shape.Mdiamond                                                        => Shape.diamond
    case Shape.Msquare                                                         => Shape.square
    case Shape.Mcircle | Shape.doublecircle                                    => Shape.circle
    case Shape.doubleoctagon | Shape.tripleoctagon                             => Shape.octagon
    case other                                                                 => other

  def ofGroup(graph: ViewerGraph, id: GroupId): ElementMark =
    ElementMark(MarkFigure.Group, ElementText.groupFill(graph, id), ElementText.groupLine(graph, id))

  /** The least contrast between the line of a mark and the panel. With less, the line gets the gray of the list: the
    * white line of a white node does not show on a white panel.
    */
  private val leastContrast = 1.35

  /** The colors of a mark on the page, for CSS. None for a part with no color of its own. */
  def colors(mark: ElementMark, page: DiagramColors.PageColors): (Option[String], Option[String]) =
    def onPage(color: String): Option[Srgb] =
      // The browser does not know each name of X11, for example `antiquewhite1`.
      val name = color.toLowerCase
      DiagramColors
        .resolve(name)
        .orElse(Option.when(name != "none")(name).flatMap(x11Colors.get).flatMap(DiagramColors.resolve))
        .map(c => page.remap.fold(c)(_(c)))
    val line = mark.line.flatMap(onPage).filter(c => page.paper.forall(Srgb.contrast(c, _) >= leastContrast))
    (mark.fill.flatMap(onPage).map(_.css), line.map(_.css))

/** The picture of `mark`. Its colors follow the theme, as the canvas does. */
def ElementMarkView(mark: ElementMark, page: Signal[DiagramColors.PageColors]): HtmlElement =
  def outline(viewBox: String, paths: String*): ReactiveSvgElement[org.scalajs.dom.svg.SVG] =
    svg.svg(svg.viewBox := viewBox, paths.map(d => svg.path(svg.cls := "node-preview", svg.d := d)))
  val box = "M2,2H22V14H2Z"
  val picture: HtmlElement | ReactiveSvgElement[org.scalajs.dom.svg.SVG] = mark.figure match
    case MarkFigure.Text          => i(cls := "bi bi-type")
    case MarkFigure.Table         => i(cls := "bi bi-table")
    case MarkFigure.Group         => outline("1 1 14 14", "M4,2H12A2,2 0 0 1 14,4V12A2,2 0 0 1 12,14H4A2,2 0 0 1 2,12V4A2,2 0 0 1 4,2Z")
    case MarkFigure.Record        => outline("0 0 24 16", box, "M12,2V14")
    case MarkFigure.RoundBox      => outline("0 0 24 16", "M6,2H18A4,4 0 0 1 22,6V10A4,4 0 0 1 18,14H6A4,4 0 0 1 2,10V6A4,4 0 0 1 6,2Z")
    case MarkFigure.Dot(shape)    => ShapePreview(shape, 16, 12).fold(outline("0 0 24 16", box))(_())
    case MarkFigure.Mermaid(name) => MermaidShapePreview(name, 16, 12).fold(outline("0 0 24 16", box))(_())
  span(
    cls         := "el-mark",
    aria.hidden := true,
    styleAttr <-- page.map: page =>
      val (fill, line) = ElementMark.colors(mark, page)
      (fill.map("--el-fill: " + _) ++ line.map("--el-line: " + _)).mkString("; "),
    picture
  )
