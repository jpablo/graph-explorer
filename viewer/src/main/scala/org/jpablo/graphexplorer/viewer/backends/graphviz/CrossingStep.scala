package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.{DrawnArrow, GapRules, Head}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Crossings, GapLook}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

/** The look of the crossings of the arrows (the attribute `crossings` of the diagram).
  *
  * This object reads the arrows from the SVG, and it writes the pieces back. `ArrowCrossings` makes each decision.
  *
  * Each line of an arrow gets its own gaps (see [[ArrowLines]]). The step cannot cut a tapered arrow, which is a filled
  * shape, so such an arrow is always above. An arrow with no visible stroke is not there for the other arrows.
  *
  * The input has the arrows in the order of the SVG: a later arrow is painted over an earlier arrow.
  */
object CrossingStep extends FinishStep:

  def applyTo(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions =
    val attributes = graph.elements.graphAttributes
    Crossings.of(attributes) match
      case Crossings.none => drawn
      case Crossings.gap =>
        drawGaps(drawn, graph, GapLook.of(attributes))
        drawn

  private def drawGaps(drawn: SvgWithPositions, graph: ViewerGraph, look: GapLook): Unit =
    val arrows =
      for
        (id, edge) <- BendRender.edgesInOrder(drawn.svg.ref)
        arrow      <- graph.arrows.get(id)
        position = drawn.edgePositions.get(id.value)
        lines    = ArrowLines.linesOf(edge, position)
        // An arrow with no line is a tapered arrow, or it is not visible.
        shape = if lines.isEmpty then position.flatMap(ArrowLines.filledShape(edge, _)) else None
        if lines.nonEmpty || shape.isDefined
      yield
        val geometry = DrawnArrow(
          source = arrow.source,
          target = arrow.target,
          lines = if lines.nonEmpty then lines.map(_.path) else shape.toVector,
          width = lines.map(l => ArrowLines.strokeWidth(l.element)).maxOption.getOrElse(1.0),
          canCut = lines.nonEmpty,
          heads = if look.groups && lines.nonEmpty then position.fold(Vector.empty[Head])(ArrowLines.headsOf(edge, _)) else Vector.empty
        )
        (geometry, lines)
    val borders = if look.groups then GroupBorders.of(drawn.svg.ref) else Vector.empty
    val gaps    = ArrowCrossings.gapsWithBorders(arrows.map(_._1), borders.map(_.path), GapRules(clearSpace = look.width))
    for
      ((_, lines), cuts) <- arrows.zip(gaps.arrows)
      (line, lineCuts)   <- lines.zip(cuts)
      if lineCuts.nonEmpty
    do
      ArrowPath.showPieces(
        line.element,
        pieces = ArrowCrossings.keep(line.path, lineCuts),
        rest = lineCuts.map(c => ArrowCrossings.part(line.path, c.from, c.to)),
        restOpacity = look.opacity
      )
    for (border, found) <- borders.zip(gaps.borders) if found.hidden.nonEmpty do GroupBorders.hide(border, found, look.opacity)

end CrossingStep
