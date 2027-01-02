package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.Point
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, Rankdir}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.{Columns, Notation}
import org.scalajs.dom

/** The detours of the selected functions, as curves in a drawing with columns ([[Columns]]).
  *
  * The drawing does not hold the detours, and they move no node. This layer draws them from the places of the nodes. It
  * is under the nodes, because a curve has no route around them, and a name must stay readable. A curve takes no pointer
  * events, because it is not an element of the drawing.
  */
object DetourArrows:
  val layerClass = "gx-detours"

  /** One curve, in the coordinates of the SVG.
    *
    * @param line the path of the line
    * @param head the points of the arrowhead, at the callee
    * @param dash the dashes of the line. They keep the meaning that the line style has in the notation.
    */
  final case class Curve(id: ArrowId, line: String, head: String, dash: Option[String]) derives CanEqual

  /** The detours to draw: each detour with a selected end, and each detour that is selected itself.
    *
    * @param view     the graph that the canvas shows, with the detours ([[Notation.view]])
    * @param selected the selection, as the model or as the canvas names its elements
    */
  def shown(view: ViewerGraph, columns: Columns, selected: ElementIds): Vector[Arrow] =
    if selected.isEmpty || columns.hidden.isEmpty then Vector.empty
    else
      val drawn = selected.ids.toSet.map(view.renderedId)
      columns.hidden.toVector
        .flatMap(view.arrows.get)
        .filter(a => drawn.contains(a.id) || drawn.contains(a.source) || drawn.contains(a.target))
        .sortBy(_.id.value)

  private val HeadLength = 8.0
  private val HeadHalf   = 3.5

  /** The curves of `arrows`. An arrow with an end that has no place in the drawing has no curve.
    *
    * A detour to a later column leaves a function on the side of its callees, as each arrow of the drawing does. A detour
    * to an earlier column leaves on the other side, so that it goes straight back. A detour in one column leaves and
    * arrives on the side of the callees, and it goes around the functions between its ends.
    *
    * @param positions the centers of the nodes, in the coordinates of Graphviz (positive y up)
    */
  def plan(
      arrows:    Vector[Arrow],
      view:      ViewerGraph,
      columns:   Columns,
      positions: Map[String, Point],
      sizes:     Map[String, (Double, Double)],
      direction: Rankdir
  ): Vector[Curve] =
    val notation = Notation.of(view)
    // `along` grows from the callers to the callees, and `across` is the other axis.
    val (sideways, sign) = direction match
      case Rankdir.LR => (true, 1.0)
      case Rankdir.RL => (true, -1.0)
      case Rankdir.TB => (false, 1.0)
      case Rankdir.BT => (false, -1.0)
    def xy(along: Double, across: Double): String =
      val a = along * sign
      if sideways then f"$a%.2f,$across%.2f" else f"$across%.2f,$a%.2f"
    /** The place along, the place across, and the half of the size along. */
    def placeOf(id: NodeId): Option[(Double, Double, Double)] =
      positions.get(id.value).map: p =>
        val (w, h) = sizes.getOrElse(id.value, (0.0, 0.0))
        // `0 - y`, because the text of `-0.0` is "-0.00".
        val y = 0 - p.y
        if sideways then (p.x * sign, y, w / 2) else (y * sign, p.x, h / 2)
    for
      a                  <- arrows
      (from, v0, half0) <- placeOf(a.source)
      (to, v1, half1)   <- placeOf(a.target)
      c0                 <- columns.columnOf.get(a.source)
      c1                 <- columns.columnOf.get(a.target)
    yield
      // The side of each end: 1 is the side of the callees.
      val (out, in) = if c0 < c1 then (1, -1) else if c0 > c1 then (-1, 1) else (1, 1)
      val (u0, tip) = (from + out * half0, to + in * half1)
      val neck      = tip + in * HeadLength
      val (k0, k1) =
        if c0 == c1 then
          val turn = u0.max(neck) + 16 + (v1 - v0).abs.min(400) * 0.12
          (turn, turn)
        else
          val reach = ((neck - u0).abs / 2).max(24)
          (u0 + out * reach, neck + in * reach)
      Curve(
        a.id,
        s"M${xy(u0, v0)} C${xy(k0, v0)} ${xy(k1, v1)} ${xy(neck, v1)}",
        Seq(xy(tip, v1), xy(neck, v1 - HeadHalf), xy(neck, v1 + HeadHalf)).mkString(" "),
        notation.flatMap(n => dashOf(n.arrows.lookOf(a.attributes) ++ a.attributes))
      )

  private def dashOf(attrs: Attributes): Option[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).border.toOption.collect:
      case BorderStyle.dashed => "7 4"
      case BorderStyle.dotted => "1.5 4"

  def paint(mainGroup: dom.svg.G, curves: Vector[Curve]): Unit =
    Option(mainGroup.querySelector(s":scope > .$layerClass")).foreach(_.remove())
    if curves.nonEmpty then
      def svgElement(name: String, attrs: (String, String)*): dom.Element =
        val element = mainGroup.ownerDocument.createElementNS(mainGroup.namespaceURI, name)
        attrs.foreach((key, value) => element.setAttribute(key, value))
        element
      val layer = svgElement("g", "class" -> layerClass, "aria-hidden" -> "true", "pointer-events" -> "none")
      for c <- curves do
        val line = svgElement("path", "class" -> "gx-detour", "d" -> c.line)
        c.dash.foreach(line.setAttribute("stroke-dasharray", _))
        layer.appendChild(line)
        layer.appendChild(svgElement("polygon", "class" -> "gx-detour-head", "points" -> c.head))
      mainGroup.insertBefore(layer, mainGroup.querySelector(":scope > g.node, :scope > g.edge"))
