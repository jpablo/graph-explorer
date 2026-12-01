package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.BendPath.Vec
import org.jpablo.graphexplorer.gxcore.layout.{BendPath, RoundedBorder}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.models.ArrowId
import org.scalajs.dom

/** Each arrow end at a node with rounded corners touches the drawn outline of the node.
  *
  * Graphviz clips an arrow at the plain polygon of a node, also with `style=rounded` (native dot does the same). An
  * arrow that leaves or enters near a corner then stops in the empty space outside the round corner. This pass moves
  * such an end, after the layout, in the SVG:
  *   - The node must draw its outline as a rounded path (see [[RoundedBorder.parseRounded]]). A node with
  *     `diagonals` draws a plain polygon, so its arrows touch it already. Other shapes do not change.
  *   - The end moves along the direction of the arrow at that end, until it meets the outline. The control point next
  *     to the end moves by the same vector, so the tangent stays the same.
  *   - The arrowhead (or the tail decoration) moves by the same vector.
  *   - Graphviz stops the drawn tip of an arrowhead before the node, so that the miter of its stroke touches the node
  *     (see [[RoundedBorder.miterReach]]). A head here stops at the same gap before the outline. Thus a head that
  *     Graphviz drew at a straight side does not move, and the miter of a head at a corner touches the outline.
  *   - The tail of the path, or the drawn tip of a tail decoration, touches the outline.
  *   - Only an end that is clearly short of its place moves. An end never moves into the node.
  *   - The position of the arrow moves too, so the end controls of a selected arrow sit on the outline.
  *
  * The layout itself does not change.
  */
object RoundedArrowEnds:

  /** The gap from an end to its place, in points, at or below which the end does not move. */
  private val Tolerance = 0.25

  /** The tolerance for an arrowhead. Graphviz clips an arrow with a precision of about half a point
    * (`bezier_clip` in lib/common/splines.c), so a head at a straight side can be that much short of its gap.
    */
  private val HeadTolerance = 0.5

  /** The rounded outline of a node: a closed line, and its box. */
  private final case class Outline(line: Vector[Vec], x0: Double, y0: Double, x1: Double, y1: Double):

    /** True when `p` is in the box, grown by `d`. */
    def near(p: Vec, d: Double): Boolean = x0 - d <= p.x && p.x <= x1 + d && y0 - d <= p.y && p.y <= y1 + d

    /** The distance from `p` to the nearest side of the box. */
    def boxGap(p: Vec): Double =
      Seq(math.abs(p.x - x0), math.abs(p.x - x1), math.abs(p.y - y0), math.abs(p.y - y1)).min

  /** [[applyTo]] for a drawing. */
  def applyTo(drawn: SvgWithPositions): SvgWithPositions =
    val next = applyTo(drawn.svg.ref, drawn.edgePositions)
    if next eq drawn.edgePositions then drawn else drawn.copy(edgePositions = next)

  /** Move the ends of each arrow of `root` to the rounded outlines. The result is `positions` with the new ends. */
  def applyTo(root: dom.Element, positions: Map[String, ArrowPosition]): Map[String, ArrowPosition] =
    val outlines = outlinesOf(root)
    if outlines.isEmpty || positions.isEmpty then positions
    else
      // A slack for an end that Graphviz clips a little outside the box, and for the length of a decoration.
      def nearAny(p: Point) = outlines.exists(_.near(Vec(p.x, -p.y), 2))
      val moved =
        for
          edge    <- root.querySelectorAllT[dom.Element]("g.edge")
          key     <- keyOf(edge, positions)
          current  = positions(key)
          if nearAny(current.startPoint) || nearAny(current.endPoint)
          next    <- touch(edge, current, outlines)
        yield key -> next
      if moved.isEmpty then positions else positions ++ moved

  /** The rounded outline of each node of `root`. The outline is the largest shape of the node: the outer periphery. */
  private def outlinesOf(root: dom.Element): Vector[Outline] =
    root.querySelectorAllT[dom.Element]("g.node").toVector.flatMap: node =>
      val shapes = node.querySelectorAllT[dom.Element]("ellipse, polygon, path").map(e => e -> boxOf(e))
      shapes.maxByOption((_, b) => b.fold(0.0)((x0, y0, x1, y1) => (x1 - x0) * (y1 - y0))).flatMap: (e, box) =>
        for
          _                <- Option.when(e.tagName.equalsIgnoreCase("path"))(())
          outline          <- RoundedBorder.parseRounded(e.getAttribute("d"))
          (x0, y0, x1, y1) <- box
        yield Outline(RoundedBorder.polyline(outline), x0, y0, x1, y1)

  /** The box of a shape of a node, from its points. */
  private def boxOf(e: dom.Element): Option[(Double, Double, Double, Double)] =
    val points =
      if e.tagName.equalsIgnoreCase("ellipse") then
        def num(name: String) = Option(e.getAttribute(name)).flatMap(_.trim.toDoubleOption).getOrElse(0.0)
        val (cx, cy, rx, ry) = (num("cx"), num("cy"), num("rx"), num("ry"))
        Vector(Vec(cx - rx, cy - ry), Vec(cx + rx, cy + ry))
      else if e.tagName.equalsIgnoreCase("path") then BendPath.pathPoints(e.getAttribute("d"))
      else BendRender.pointsOf(e.getAttribute("points"))
    Option.when(points.nonEmpty)((points.map(_.x).min, points.map(_.y).min, points.map(_.x).max, points.map(_.y).max))

  /** The key of the arrow `edge` in `positions` (see `simplegraph.getEdgePos`): the id of the arrow, or else its
    * title `tail->head`. The key must give the path of this arrow: two arrows with the same title share one key.
    */
  private def keyOf(edge: dom.Element, positions: Map[String, ArrowPosition]): Option[String] =
    val title = Option(edge.querySelector(":scope > title")).map(_.textContent)
    val keys  = ArrowId.fromSvg(edge.id).map(_.value).toSeq ++ Option(edge.id).filter(_.nonEmpty) ++ title ++ title.map(_.replace("--", "->"))
    val path  = Option(edge.querySelector(SelectableElement.splineSelector)).map(p => BendPath.parsePath(p.getAttribute("d"))).filter(_.nonEmpty)
    path.flatMap: segments =>
      def same(p: Point, v: Vec) = math.abs(p.x - v.x) <= 1 && math.abs(-p.y - v.y) <= 1
      keys.find: k =>
        positions.get(k).exists: pos =>
          (same(pos.startPoint, segments.head.p0) || pos.controlPoints.headOption.exists(same(_, segments.head.p0))) &&
          (same(pos.endPoint, segments.last.p1) || pos.controlPoints.lastOption.exists(same(_, segments.last.p1)))

  /** Move the ends of the arrow `edge` to the rounded `outlines`. None when no end moves. */
  private def touch(edge: dom.Element, current: ArrowPosition, outlines: Vector[Outline]): Option[ArrowPosition] =
    BendRender.partsOf(edge, current).flatMap: parts =>
      val old = BendPath.parsePath(parts.splines.head.getAttribute("d"))
      if old.isEmpty then None
      else
        val tips = BendRender.drawnTips(edge, current)
        // The tip and the direction into the node at one end. With a decoration, the tip is the drawn tip of the
        // decoration, and the direction goes from the end of the path to that tip. Else it is the end of the path and
        // its tangent.
        def end(tip: Point, base: Vec, shapes: Vector[dom.Element], tangent: Option[Vec]): Option[(Vec, Vec)] =
          val t = Vec(tip.x, -tip.y)
          if shapes.nonEmpty && (t - base).length > 0.5 then (t - base).unit.map(t -> _)
          else tangent.map(base -> _)
        def moveOf(at: Option[(Vec, Vec)], gap: (Vec, Vec) => Double, tolerance: Double): Option[Vec] =
          at.flatMap: (tip, dir) =>
            // The drawn tip of an arrowhead stops about 1.5 points before the box: its miter covers the gap.
            outlines
              .filter(_.near(tip, 2.5))
              .sortBy(_.boxGap(tip))
              .headOption
              .flatMap(o => RoundedBorder.endMove(o.line, tip, dir, gap = gap(tip, dir), tolerance = tolerance))
        val tailAt = end(tips.startPoint, old.head.p0, parts.tail, RoundedBorder.startDirection(old))
        val headAt = end(tips.endPoint, old.last.p1, parts.head, RoundedBorder.endDirection(old))
        val tail   = moveOf(tailAt, (_, _) => 0.0, Tolerance)
        val head =
          if headAt.exists((tip, _) => (tip - old.last.p1).length > 0.5) then
            moveOf(headAt, (tip, dir) => strokeReach(parts.head, tip, dir), HeadTolerance)
          else moveOf(headAt, (_, _) => 0.0, Tolerance)
        Option.when(tail.isDefined || head.isDefined):
          val (vTail, vHead) = (tail.getOrElse(Vec(0, 0)), head.getOrElse(Vec(0, 0)))
          // Each path of the arrow: also each path of a color list, and the hit halo.
          (parts.splines ++ parts.halos).foreach: p =>
            val segments = BendPath.parsePath(p.getAttribute("d"))
            if segments.nonEmpty then
              p.setAttribute("d", BendPath.pathData(RoundedBorder.moveEnd(RoundedBorder.moveStart(segments, vTail), vHead)))
          if head.isDefined then parts.head.foreach(BendRender.mapShape(_, _ + vHead))
          if tail.isDefined then parts.tail.foreach(BendRender.mapShape(_, _ + vTail))
          shifted(current, old.head.p0, old.head.c1, vTail, old.last.c2, old.last.p1, vHead)

  /** How far the stroke of the decoration `shapes` goes past its drawn tip `tip`, along the direction `dir`: the gap
    * that Graphviz leaves between the drawn tip and the node.
    *
    * At a sharp corner of a polygon (a normal arrowhead, a diamond), the stroke has a miter (see
    * [[RoundedBorder.miterReach]]). At an ellipse, a straight side (a tee, a box, an inverted head) or a curve, the
    * stroke goes half of its width past the tip.
    */
  private def strokeReach(shapes: Vector[dom.Element], tip: Vec, dir: Vec): Double =
    def far(p: Vec) = (p - tip).dot(dir)
    val candidates = shapes.map: e =>
      val penwidth = Option(e.getAttribute("stroke-width")).flatMap(_.trim.stripSuffix("px").toDoubleOption).getOrElse(1.0)
      val corner =
        if !e.tagName.equalsIgnoreCase("polygon") then None
        else
          // The corners of the polygon. Graphviz writes the first point again at the end.
          val raw = BendRender.pointsOf(e.getAttribute("points"))
          val ps  = raw.zipWithIndex.filter((p, i) => i == 0 || (p - raw(i - 1)).length > 1e-6).map(_._1) match
            case v if v.size > 1 && (v.last - v.head).length <= 1e-6 => v.init
            case v                                                   => v
          ps.indices.maxByOption(i => far(ps(i))).flatMap: i =>
            val (left, right) = (ps((i - 1 + ps.size) % ps.size), ps((i + 1) % ps.size))
            // A sharp corner: both of its neighbours are clearly behind it.
            Option.when(ps.size >= 3 && far(ps(i)) - far(left) > 0.01 && far(ps(i)) - far(right) > 0.01):
              (far(ps(i)), RoundedBorder.miterReach(left, ps(i), right, dir, penwidth))
      corner.getOrElse((shapePointsFar(e, far), penwidth / 2))
    candidates.maxByOption(_._1).fold(0.0)(_._2)

  /** The farthest point of the shape `e` along a direction, as the function `far` measures it. */
  private def shapePointsFar(e: dom.Element, far: Vec => Double): Double =
    val points =
      if e.tagName.equalsIgnoreCase("ellipse") then
        def num(name: String) = Option(e.getAttribute(name)).flatMap(_.trim.toDoubleOption).getOrElse(0.0)
        val (cx, cy, rx, ry) = (num("cx"), num("cy"), num("rx"), num("ry"))
        Vector(Vec(cx - rx, cy), Vec(cx + rx, cy), Vec(cx, cy - ry), Vec(cx, cy + ry))
      else if e.tagName.equalsIgnoreCase("path") then BendPath.pathPoints(e.getAttribute("d"))
      else BendRender.pointsOf(e.getAttribute("points"))
    points.map(far).maxOption.getOrElse(Double.NegativeInfinity)

  /** The position `current` with its tail moved by `vTail` and its head moved by `vHead` (vectors of the SVG, with
    * the y axis down). A control point of the path at an end moves with that end.
    */
  private def shifted(current: ArrowPosition, p0: Vec, c1: Vec, vTail: Vec, c2: Vec, p1: Vec, vHead: Vec): ArrowPosition =
    def move(p: Point, v: Vec) = Point(p.x + v.x, p.y - v.y)
    def at(p: Point, q: Vec)   = math.abs(p.x - q.x) <= 1 && math.abs(-p.y - q.y) <= 1
    val n = current.controlPoints.size
    val controls = current.controlPoints.zipWithIndex.map: (p, i) =>
      if i < 2 && (at(p, p0) || at(p, c1)) then move(p, vTail)
      else if i >= n - 2 && (at(p, c2) || at(p, p1)) then move(p, vHead)
      else p
    ArrowPosition(move(current.startPoint, vTail), move(current.endPoint, vHead), controls)

end RoundedArrowEnds
