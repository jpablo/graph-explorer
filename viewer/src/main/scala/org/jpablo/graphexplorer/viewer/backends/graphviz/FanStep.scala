package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.ArrowFans.{Box, FanArrow, FanNode, Flow, Obstacle}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{ArrowEnd, Vec}
import org.jpablo.graphexplorer.gxcore.layout.{ArrowFans, BendPath}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Fan, Rankdir}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId

/** New paths for the arrows of a node that cross each other (the attribute `fan` of the diagram).
  *
  * This object reads the nodes, the groups and the arrows of a drawing of the `dot` engine, and it writes the new paths.
  * `ArrowFans` makes each decision. A free layout has no ranks, so it has no fans.
  *
  * An arrow with a label keeps its path, because the label has its place at the path. So does an arrow with more than one
  * line (a color list, a merged arrow), and a tapered arrow.
  */
object FanStep extends FinishStep:

  def applyTo(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions =
    val attributes = graph.elements.graphAttributes
    if !Fan.of(attributes) || drawn.layout.exists(_.isManual) then drawn
    else spread(drawn, graph, flowOf(attributes.getAs(Rankdir)))

  private def flowOf(rankdir: Rankdir): Flow =
    rankdir match
      case Rankdir.LR => Flow.Right
      case Rankdir.RL => Flow.Left
      case Rankdir.TB => Flow.Down
      case Rankdir.BT => Flow.Up

  private def spread(drawn: SvgWithPositions, graph: ViewerGraph, flow: Flow): SvgWithPositions =
    val arrows =
      for
        (id, edge) <- BendRender.edgesInOrder(drawn.svg.ref)
        arrow      <- graph.arrows.get(id)
        position   <- drawn.edgePositions.get(id.value)
        lines = ArrowLines.linesOf(edge, Some(position))
        if lines.nonEmpty
      yield
        val parts = BendRender.partsOf(edge, position)
        val tips  = BendRender.drawnTips(edge, position)
        val geometry = FanArrow(
          source = arrow.source,
          target = arrow.target,
          lines = lines.map(_.path),
          free = parts.exists(p => p.splines.size == 1 && p.labels.isEmpty),
          tail = Option.when(parts.exists(_.tail.nonEmpty))(ArrowLines.svgPoint(tips.startPoint)),
          head = Option.when(parts.exists(_.head.nonEmpty))(ArrowLines.svgPoint(tips.endPoint))
        )
        (id, position, parts, geometry)
    val paths = ArrowFans.spread(nodesOf(drawn), arrows.map(_._4), obstaclesOf(drawn), flow)
    val moved =
      for
        ((id, position, parts, arrow), change) <- arrows.zip(paths)
        path                                   <- change
        p                                      <- parts
      yield
        val d = BendPath.pathData(path)
        (p.splines ++ p.halos).foreach(ArrowPath.draw(_, d))
        val turnTail = arrow.tail.fold(identity[Vec])(turn(_, arrow.lines.head.head.p0, path.head.p0))
        val turnHead = arrow.head.fold(identity[Vec])(turn(_, arrow.lines.head.last.p1, path.last.p1))
        p.tail.foreach(BendRender.mapShape(_, turnTail))
        p.head.foreach(BendRender.mapShape(_, turnHead))
        val controls = path.head.p0 +: path.flatMap(s => Vector(s.c1, s.c2, s.p1))
        id.value -> ArrowPosition(
          drawingPoint(turnTail(ArrowLines.svgPoint(position.startPoint))),
          drawingPoint(turnHead(ArrowLines.svgPoint(position.endPoint))),
          controls.map(drawingPoint).toList
        )
    if moved.isEmpty then drawn else drawn.copy(edgePositions = drawn.edgePositions ++ moved)

  /** The place `v` of the SVG in the drawing (the y axis up). */
  private def drawingPoint(v: Vec): Point = Point(v.x, -v.y)

  /** The turn of a decoration around its tip, when the end of its path goes from `old` to `now`. */
  private def turn(tip: Vec, old: Vec, now: Vec): Vec => Vec =
    (tip - old).unit.zip((tip - now).unit).fold(identity[Vec]): (a, b) =>
      BendPath.endMove(ArrowEnd(tip, a), ArrowEnd(tip, b))

  /** The drawn nodes, in the frame of the SVG (the y axis down). */
  private def nodesOf(drawn: SvgWithPositions): Vector[FanNode] =
    for
      (id, p) <- drawn.nodePositions.toVector.sortBy(_._1)
      (w, h)  <- drawn.nodeSizes.get(id)
    yield FanNode(NodeId(id), Box(p.x - w / 2, -p.y - h / 2, p.x + w / 2, -p.y + h / 2))

  /** The groups, and each text that is not in a node. */
  private def obstaclesOf(drawn: SvgWithPositions): Vector[Obstacle] =
    val groups =
      for
        group            <- drawn.groupLabels.values.toVector.sortBy(_.name) if group.cluster && !group.empty
        (x0, y0, x1, y1) <- group.bounds
      yield Obstacle(Box.of(Vec(x0, -y0), Vec(x1, -y1)), group.nodes.map(NodeId(_)))
    val texts = drawn.svg.ref
      .querySelectorAll("g.edge text, g.cluster text, g.graph > text")
      .toVector
      .flatMap(BendRender.boxOfText)
      .map(Obstacle(_))
    groups ++ texts

end FanStep
