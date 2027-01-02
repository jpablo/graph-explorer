package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.DrawnArrow
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Crossings
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.scalajs.dom

/** The look of the crossings of the arrows (the attribute `crossings` of the diagram).
  *
  * This object reads the arrows from the SVG, and it writes the pieces back. `ArrowCrossings` makes each decision.
  *
  * The lines of an arrow are its drawn curves. Each line gets its own gaps:
  *   - A color list gives one line for each color, one beside the other.
  *   - `concentrate=true` gives one line for each part of a merged arrow.
  *   - `style=tapered` draws the arrow as one filled shape. The step cannot cut it, so the arrow is always above.
  *   - An arrow with no visible stroke is not there for the other arrows.
  *
  * The input has the arrows in the order of the SVG: a later arrow is painted over an earlier arrow.
  */
object CrossingStep extends FinishStep:

  def applyTo(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions =
    Crossings.of(graph.elements.graphAttributes) match
      case Crossings.none => drawn
      case Crossings.gap =>
        drawGaps(drawn, graph)
        drawn

  /** One line of an arrow: its element in the SVG, and its curve. */
  private final case class Line(element: dom.Element, path: Vector[Cubic])

  private def drawGaps(drawn: SvgWithPositions, graph: ViewerGraph): Unit =
    val arrows =
      for
        (id, edge) <- BendRender.edgesInOrder(drawn.svg.ref)
        arrow      <- graph.arrows.get(id)
        position = drawn.edgePositions.get(id.value)
        lines    = linesOf(edge, position)
        // An arrow with no line is a tapered arrow, or it is not visible.
        shape = if lines.isEmpty then position.flatMap(filledShape(edge, _)) else None
        if lines.nonEmpty || shape.isDefined
      yield
        val geometry = DrawnArrow(
          source = arrow.source,
          target = arrow.target,
          lines = if lines.nonEmpty then lines.map(_.path) else shape.toVector,
          width = lines.map(l => strokeWidth(l.element)).maxOption.getOrElse(1.0),
          canCut = lines.nonEmpty
        )
        (geometry, lines)
    val gaps = ArrowCrossings.gaps(arrows.map(_._1))
    for
      ((_, lines), cuts) <- arrows.zip(gaps)
      (line, lineCuts)   <- lines.zip(cuts)
      if lineCuts.nonEmpty
    do ArrowPath.showPieces(line.element, ArrowCrossings.keep(line.path, lineCuts))

  /** The lines of the arrow `edge`: its open curves with a visible stroke and no fill. A path of an arrowhead (for
    * example `curve`) and a closed border of a label are not lines.
    */
  private def linesOf(edge: dom.Element, position: Option[ArrowPosition]): Vector[Line] =
    val curves = edge
      .querySelectorAll(SelectableElement.splineSelector)
      .toVector
      .filter(e => isOpen(e) && isVisible(e))
      .map(e => Line(e, ArrowPath.segments(e)))
      .filter(l => l.path.nonEmpty && (l.path.head.p0 - l.path.last.p1).length > 0.01)
    // Most arrows have one curve. A second curve can be a second line, or a decoration at a tip. A decoration is near
    // the tip, and its size is about the distance from the tip to the nearest end of a curve.
    if curves.size <= 1 then curves
    else
      val tips = position.toVector.flatMap(p => Vector(p.startPoint, p.endPoint)).map(svgPoint)
      val ends = curves.flatMap(c => Vector(c.path.head.p0, c.path.last.p1))
      curves.filterNot(c => tips.exists(tip => BendRender.isNearTip(c.element, tip, ends.minBy(p => (p - tip).length))))

  /** The curve under the filled shape of a tapered arrow. None for an arrow that is not tapered (the SVG of each other
    * arrow has a path), and for an arrow with no color.
    */
  private def filledShape(edge: dom.Element, position: ArrowPosition): Option[Vector[Cubic]] =
    val controls     = position.controlPoints.map(svgPoint).toVector
    val (start, end) = (svgPoint(position.startPoint), svgPoint(position.endPoint))
    // `ArrowPosition` has the tips of the decorations. At an end with no decoration, the tip is the end of the curve,
    // and it can be missing in the control points. A curve has `3 n + 1` points, so the count tells what is missing.
    // With one missing end, the tip that is nearer to the control points has the decoration.
    def atTip(tip: Vec, near: Option[Vec]) = near.fold(0.0)(p => (p - tip).length)
    val points = controls.size % 3 match
      case 1                                                                       => controls
      case 2                                                                       => (start +: controls) :+ end
      case _ if atTip(end, controls.lastOption) <= atTip(start, controls.headOption) => start +: controls
      case _                                                                       => controls :+ end
    val isFilled  = edge.querySelectorAll("polygon").exists(p => isColor(p.getAttribute("fill")))
    val isTapered = isFilled && edge.querySelector(SelectableElement.splineSelector) == null
    Option.when(isTapered && points.size >= 4):
      points.init.grouped(3).zip(points.tail.grouped(3)).map((a, b) => Cubic(a(0), b(0), b(1), b(2))).toVector

  /** The place `p` of the drawing (the y axis up) in the SVG. */
  private def svgPoint(p: Point): Vec = Vec(p.x, -p.y)

  private def isOpen(e: dom.Element): Boolean =
    Option(e.getAttribute("fill")).forall(_ == "none")

  private def isVisible(e: dom.Element): Boolean = isColor(e.getAttribute("stroke"))

  /** True when the value of a `fill` or of a `stroke` draws something. Graphviz always writes the two on an arrow. */
  private def isColor(value: String): Boolean = value != null && value != "none" && value != "transparent"

  private def strokeWidth(e: dom.Element): Double =
    Option(e.getAttribute("stroke-width")).flatMap(_.trim.stripSuffix("px").toDoubleOption).getOrElse(1.0)

end CrossingStep
