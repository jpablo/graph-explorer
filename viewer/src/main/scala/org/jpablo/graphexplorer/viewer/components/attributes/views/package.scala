package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.color.ColorFormat.{RGB, toHex}
import org.jpablo.graphexplorer.viewer.color.TailWindColors.ColorName.*
import com.raquo.laminar.nodes.ReactiveElement
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidLinks, MermaidShapes}
import org.jpablo.graphexplorer.viewer.settings.MermaidReads
import org.jpablo.graphexplorer.viewer.color.{ColorFormat, TailWindColors}
import org.jpablo.graphexplorer.viewer.components.attributes.previews.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.RowOption
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttrStatus
import org.jpablo.graphexplorer.viewer.models.AttrStatus.Single
import org.jpablo.graphexplorer.viewer.widgets.MenuLayout

import scala.collection.immutable.VectorMap

package object views:
  val twColorOptions: VectorMap[String, RowOption] =
    TailWindColors.rgbColors.transform(rgbColorRowOption)

  def missingColorHandler(attrStr: String) =
    val cssColor =
      if attrStr == "none" then "unset"
      else
        toHex(ColorFormat.fromString(attrStr)).value
    cssColorRowElement(attrStr, cssColor)

  def cssColorRowElement(name: String, cssColor: String) =
    if name == "none" then
      div(cls := "w-5 h-5 bi bi-ban none-color-icon")
    else
      div(
        cls       := s"w-5 h-5 regular-color-icon",
        styleAttr := s"background-color: $cssColor"
      )

  private def rgbColorRowOption(name: String, rgb: RGB) =
    // Special "invisible" color
    val (cssColor, dotColor) =
      if name == "none" then ("unset", "none") else (s"rgb(${rgb.r} ${rgb.g} ${rgb.b})", toHex(rgb).value)
    RowOption(
      name = name,
      value = Single(AttrValue(dotColor)),
      elem = Some(() => cssColorRowElement(name, cssColor))
    )

  private val colorNoneRow = rgbColorRowOption("none", RGB(0, 0, 0))

  private val basic4  = List(red, yellow, green, blue)
  private val basic7  = List(red, yellow, green, blue, indigo, sky, slate)
  private val basic10 = List(red, yellow, green, blue, indigo, sky, slate, purple, pink, rose)

  val lightRows5  = colorNoneRow :: basic4.map(c => s"$c-200").map(twColorOptions)
  val lightRows8  = colorNoneRow :: basic7.map(c => s"$c-200").map(twColorOptions)
  val lightRows11 = colorNoneRow :: basic10.map(c => s"$c-200").map(twColorOptions)

  val mediumRows5  = colorNoneRow :: basic4.map(c => s"$c-500").map(twColorOptions)
  val mediumRows8  = colorNoneRow :: basic7.map(c => s"$c-500").map(twColorOptions)
  val mediumRows11 = colorNoneRow :: basic10.map(c => s"$c-500").map(twColorOptions)

  /** The palette: one line for each shade, with one color of each hue ([[MenuLayout.Colors]]). Thus the shades of a hue are
    * one below the other. `TailWindColors` has the colors of a hue one after the other.
    */
  val colorOptions = twColorOptions.values.toSeq.grouped(twColorOptions.size / MenuLayout.hues).toSeq.transpose.flatten

  /** The list of a color row: a line with the 11 colors of `lightRows11` or `mediumRows11`, and the palette. */
  val colorsWithSuggestions = MenuLayout.Colors(suggested = 11)

  /** The number of shapes on one line of the list of a Shape row. */
  val shapeColumns = 8

  /** The number of arrow ends on one line of the list of a Tail row or a Head row. */
  val arrowTypeColumns = 5

  // The options of the Graphviz Shape row. The rules of the registry say which ones show (`RowBuilder.offered`).
  val shapesOptions = shapesOptionsDrawnBy(Signal.fromValue(false))

  /** The options of the Graphviz Shape row, as the drawer draws them (ADR 0005, the shape palette). When `mermaid` is
    * true, Mermaid draws the diagram: a shape with an exact Mermaid figure shows the preview of that figure, and its
    * tooltip names the figure. The value of the option stays the DOT shape, because the source keeps it.
    */
  def shapesOptionsDrawnBy(mermaid: Signal[Boolean]): List[RowOption] =
    Shape.palette.map: shape =>
      val name   = shape.toString
      val figure = Option.when(MermaidReads.exact(name))(MermaidShapes.shownShape(Some(name), rounded = false, None)).flatten
      figure match
        case None => RowOption(name, Single(AttrValue(name)), ShapePreview(shape, 20, 20))
        case Some(f) =>
          val graphviz = ShapePreview(shape, 20, 20)
          val drawn    = MermaidShapePreview(f.name, 20, 20)
          def preview(m: Boolean): ReactiveElement.Base =
            (if m then drawn else graphviz).fold(span(if m then f.name else name))(_())
          RowOption(
            name,
            Single(AttrValue(name)),
            Some(() => span(cls := "gx-shape-option", child <-- mermaid.map(preview))),
            title = Some(mermaid.map(m => if m then s"$name (Mermaid draws ${f.name})" else name))
          )

  // The options of the Mermaid Shape row: one for each figure of Mermaid, with the preview of real Mermaid.
  val mermaidShapesOptions =
    MermaidShapes.palette.map: p =>
      RowOption(p.name, Single(AttrValue(p.name)), MermaidShapePreview(p.name, 20, 20))

  val borderStyleOptions =
    BorderStyle.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), BorderStylePreview(style, 20))

  val cornerStyleOptions =
    CornerStyle.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), CornerPreview(style))

  val nodeLabelLocIcons = Map(
    NodeLabelLoc.t -> "bi-align-top",
    NodeLabelLoc.c -> "bi-align-middle",
    NodeLabelLoc.b -> "bi-align-bottom"
  )

  val nodeLabelVerticalAlignOptions =
    NodeLabelLoc.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), Some(() => i(cls := s"bi ${nodeLabelLocIcons(style)}")))

  // Which ends of an edge carry an arrowhead. Drawn rather than named, like every other
  // picker in the bar: the glyph IS the answer, and four words would cost more width than
  // the whole Ends cluster has.
  val edgeDirIcons = Map(
    DirType.forward -> "bi-arrow-right",
    DirType.back    -> "bi-arrow-left",
    DirType.both    -> "bi-arrow-left-right",
    DirType.none    -> "bi-dash-lg"
  )

  val edgeDirOptions =
    Dir.valuesWithLabel
      .toSeq.map: (label, dir) =>
        RowOption(label, Single(AttrValue(dir.toString)), Some(() => i(cls := s"bi ${edgeDirIcons(dir)}")))

  val arrowStyleOptions =
    EdgeStyle.valuesWithLabel.toSeq.map: (label, style) =>
      val elem =
        if style == EdgeStyle.invis then
          Some(() => div(cls := "w-5 h-5 bi bi-ban none-color-icon"))
        else
          ArrowStylePreview(style, 18)

      RowOption(
        name = label,
        value = Single(AttrValue(style.toString)),
        elem = elem
      )

  def arrowTypeOptions(angle: Double = 0) =
    ArrowType.values.toSeq.map: arrowType =>
      RowOption(arrowType.toString, Single(AttrValue(arrowType.toString)), ArrowPreview(arrowType, 20, angle = angle))

  /** The options of the Style row of an arrow, as the drawer draws them (ADR 0005). When `mermaid` is true, Mermaid
    * draws the diagram: each option shows the stroke that Mermaid draws for it (`MermaidLinks.strokeOf`), and its
    * tooltip names the Mermaid stroke. The value stays the DOT style.
    */
  def arrowStyleOptionsDrawnBy(mermaid: Signal[Boolean]): Seq[RowOption] =
    arrowStyleOptions.map: o =>
      val value  = rawValue(o)
      val stroke = MermaidLinks.strokeOf(value)
      MermaidArrowPreview.stroke(stroke, 18, 18) match
        case None => o
        case Some(drawn) =>
          val graphviz = o.elem
          def preview(m: Boolean): ReactiveElement.Base =
            (if m then Some(drawn) else graphviz).fold(span(o.name))(_())
          o.copy(
            elem = Some(() => span(cls := "gx-drawn-option", child <-- mermaid.map(preview))),
            title = Some(mermaid.map(m => if m then s"${o.name} (Mermaid draws ${strokeName(stroke)})" else o.name))
          )

  /** The options of the Head row (`atStart = false`) or the Tail row (`atStart = true`) of an arrow, as the drawer draws
    * them (ADR 0005). When `mermaid` is true, each option shows the end that Mermaid draws for it
    * (`MermaidLinks.endOf`), and its tooltip names that end. The value stays the DOT arrow type.
    */
  def arrowTypeOptionsDrawnBy(mermaid: Signal[Boolean], atStart: Boolean): Seq[RowOption] =
    arrowTypeOptions(angle = if atStart then 180 else 0).map: o =>
      val end      = MermaidLinks.endOf(rawValue(o))
      val drawn    = MermaidArrowPreview.end(end, atStart, 20, 20)
      val graphviz = o.elem
      def preview(m: Boolean): ReactiveElement.Base =
        (if m then Some(drawn) else graphviz).fold(span(o.name))(_())
      o.copy(
        elem = Some(() => span(cls := "gx-drawn-option", child <-- mermaid.map(preview))),
        title = Some(mermaid.map(m => if m then s"${o.name} (Mermaid draws ${endName(end)})" else o.name))
      )

  /** The DOT value of an option, for example `vee`. */
  private def rawValue(o: RowOption): String = o.value match
    case Single(v) => v.toString
    case _         => ""

  private def strokeName(stroke: MermaidLinks.Stroke): String = stroke match
    case MermaidLinks.Stroke.normal    => "a solid line"
    case MermaidLinks.Stroke.thick     => "a thick line"
    case MermaidLinks.Stroke.dotted    => "a dotted line"
    case MermaidLinks.Stroke.invisible => "no line"

  private def endName(end: MermaidLinks.End): String = end match
    case MermaidLinks.End.NoEnd  => "no end"
    case MermaidLinks.End.Point  => "a point"
    case MermaidLinks.End.Circle => "a circle"
    case MermaidLinks.End.Cross  => "a cross"

  val validCornerStyle = Set(CornerStyle.normal, CornerStyle.rounded)

  val graphCornerStyleOptions = CornerStyle.valuesWithLabel.filter((_, s) => validCornerStyle(s))
    .toSeq.map: (label, style) =>
      RowOption(label, Single(AttrValue(style.toString)), CornerPreview(style))

  val groupVAlignIcons = Map(
    GroupLabelLoc.t -> "bi-align-top",
    GroupLabelLoc.b -> "bi-align-bottom"
  )
  val hAlignIcons = Map(
    LabelJust.l -> "bi-align-start",
    LabelJust.c -> "bi-align-center",
    LabelJust.r -> "bi-align-end"
  )
  val clusterVerticalAlignmentOptions =
    ClusterLabelLoc.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), Some(() => i(cls := s"bi ${groupVAlignIcons(style)}")))

  val horizontalAlignmentOptions =
    LabelJust.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), Some(() => i(cls := s"bi ${hAlignIcons(style)}")))

  def buildDirectedVar(graphType: Var[GraphType]): Var[AttrStatus[AttrValue]] =
    graphType.zoomLazy(tpe =>
      AttrStatus.Single(AttrValue((tpe == GraphType.digraph).toString))
    ): (_, status) =>
      status match
        case AttrStatus.Single(value) => if value.isTrue then GraphType.digraph else GraphType.graph
        case AttrStatus.Multiple      => GraphType.default
        case AttrStatus.Missing       => GraphType.default

  // ---- diagram attributes ----

  val vAlignIcons = Map(
    GroupLabelLoc.t -> "bi-align-top",
    GroupLabelLoc.b -> "bi-align-bottom"
  )

  val directionIcons = Map(
    Rankdir.TB -> "bi-arrow-down",
    Rankdir.LR -> "bi-arrow-right",
    Rankdir.BT -> "bi-arrow-up",
    Rankdir.RL -> "bi-arrow-left"
  )

  val directionOptions =
    Rankdir.valuesWithLabel
      .toSeq.map: (label, style) =>
        RowOption(label, Single(AttrValue(style.toString)), Some(() => i(cls := s"bi ${directionIcons(style)}")))
