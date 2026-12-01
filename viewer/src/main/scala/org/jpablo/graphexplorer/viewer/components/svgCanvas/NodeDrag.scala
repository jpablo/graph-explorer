package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.viewer.backends.graphviz.{BendRender, Graphviz}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.components.selection.{SelectableElement, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.components.toSvgPoint
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ArrowPort, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.ManualLayoutOps
import org.jpablo.graphexplorer.viewer.state.ManualLayoutOps.NodeDragPlan
import org.jpablo.graphexplorer.viewer.utils.ClientPoint
import org.scalajs.dom

/** The look of a drag of nodes on the canvas (manual layout, ADR 0004).
  *
  * A drag does not render the diagram again for each move of the pointer. It writes a `translate` on the group of
  * each moved node, directly in the SVG. The release stores one move in the layout, and the next render routes the
  * arrows again.
  *
  * During the drag:
  *   - An arrow between two moved nodes moves with them: it gets the same `translate`.
  *   - An arrow with one moved end goes away, and a stand-in shows in its place. The stand-in is a copy of the arrow
  *     with a different style: it has no id, no hit area, no label, and it takes no pointer events. Each move routes
  *     the stand-in again with [[BendRender.reroute]], from the border of the source to the border of the target.
  *     The shape of the moved node moves by the delta of the drag. The path goes through the stored bends of the
  *     arrow: when a move takes one end only, the bends stay. With no bends, the path is straight. The head turns
  *     to the new direction, and its tip is on the border of the target. The next render gives the true route.
  *     An end at a port (`d:w`, a field of a record) stays at its port: its tip at the start moves with its node.
  *     Thus the stand-ins of `a -> d` and `a -> d:w` have two different routes.
  *     When the canvas cannot route a copy (the arrow has no Graphviz path), the arrow goes away with no stand-in.
  *   - The box of a group moves with its nodes when the drag moves all the drawn nodes of the group
  *     ([[NodeDragPlan.groups]]). The box of a nested group moves in the same way. The next render draws each box
  *     around its nodes again.
  *   - Without Alt, the canvas shows the snap grid under the drawing, in layout points.
  *   - The move is the move of the point of the drawing under the pointer. Each move reads the screen matrix of the
  *     drawing group again, so that a zoom or a pan during the drag (a pinch, the wheel) keeps the node under the
  *     pointer.
  *
  * The SVG of a free layout comes from Graphviz: the nodes and the arrows are children of the root group, and a
  * place `(x, y)` of the drawing is the point `(x, -y)` of the SVG.
  */
final class NodeDrag private (
    plan:      NodeDragPlan,
    mainGroup: dom.svg.G,
    /** The node groups, the group boxes and the arrows that move as one. */
    rigid: Seq[dom.Element],
    /** Each arrow with one moved end, and its stand-in, if the canvas can route one. */
    stretched: Seq[(dom.Element, Option[NodeDrag.StandIn])],
    /** The point of the drawing group under the press, in SVG units (the y axis down). */
    pressAt: (Double, Double),
    /** Client pixels for one SVG unit at the start, for the size of the dots of the grid. */
    pxAtStart: Double
):
  private val originalTransforms = rigid.map(e => e -> Option(e.getAttribute("transform")))
  private var grid               = Option.empty[dom.Element]
  private var current            = (0.0, 0.0)

  /** The move of the drag in layout points (the y axis goes up). */
  def delta: (Double, Double) = current

  /** The nodes that the drag moves. */
  def nodes: Set[NodeId] = plan.nodes

  /** Follow the pointer at the client point `at`. Without `alt`, the move snaps to the grid. With no screen matrix
    * (the svg is not in the document), the drag keeps its last move.
    */
  def update(at: ClientPoint, alt: Boolean): Unit =
    NodeDrag.localPoint(mainGroup, at).foreach: (x, y) =>
      // The SVG y axis goes down, and the y axis of the layout goes up.
      val raw = (x - pressAt._1, -(y - pressAt._2))
      current = ManualLayoutOps.dragDelta(plan.from, raw._1, raw._2, snap = !alt)
    move(alt)

  private def move(alt: Boolean): Unit =
    val (sx, sy) = (current._1, -current._2)
    for (e, original) <- originalTransforms do
      e.setAttribute("transform", s"translate(${fmt(sx)} ${fmt(sy)})" + original.fold("")(" " + _))
    for (_, standIn) <- stretched; s <- standIn do s.route(Vec(sx, sy))
    showGrid(!alt)

  /** Put back the drawing as it was before the drag. */
  def cancel(): Unit =
    for (e, original) <- originalTransforms do
      original match
        case Some(t) => e.setAttribute("transform", t)
        case None    => e.removeAttribute("transform")
    for (edge, standIn) <- stretched do
      edge.asInstanceOf[dom.html.Element].style.removeProperty("visibility")
      standIn.foreach(_.element.remove())
    showGrid(false)
    mainGroup.ownerSVGElement.classList.remove(NodeDrag.DraggingClass)

  /** The release stored the move: keep the nodes at their new places until the new render replaces this SVG. The
    * grid goes away.
    */
  def hold(): Unit =
    showGrid(false)
    mainGroup.ownerSVGElement.classList.remove(NodeDrag.DraggingClass)

  private def showGrid(on: Boolean): Unit =
    (on, grid) match
      case (true, None) =>
        val layer = NodeDrag.gridLayer(mainGroup, plan.offset, pxAtStart)
        grid = Some(layer)
      case (false, Some(layer)) =>
        layer.remove()
        grid = None
      case _ => ()

  private def fmt(v: Double): String = (math.round(v * 1000).toDouble / 1000).toString

end NodeDrag

object NodeDrag:

  private val SvgNs = "http://www.w3.org/2000/svg"

  /** On the svg while nodes follow the pointer (see style.scss). */
  val DraggingClass = "gx-node-dragging"

  /** The class of the stand-in of an arrow with one moved end. */
  val LinkClass = "gx-drag-link"

  /** The class of the layer of the snap grid. */
  val GridClass = "gx-snap-grid"

  /** The point of the drawing group `mainGroup` under the client point `at`, in SVG units, with the screen matrix of
    * now. None with no usable matrix.
    */
  private def localPoint(mainGroup: dom.svg.G, at: ClientPoint): Option[(Double, Double)] =
    Option(mainGroup.getScreenCTM()).filter(m => m.a > 0 && m.d > 0).map: ctm =>
      val local = at.toSvgPoint(ctm)
      (local.x, local.y)

  /** The stand-in of an arrow with one moved end: a copy of the arrow, routed again at each move.
    *
    * @param element   the copy, in the SVG after the arrow
    * @param start     the position of the copy at the start (the position of the arrow)
    * @param fixed     the shape of the end that stays, in SVG units
    * @param moving    the shape of the end that moves, at the start
    * @param sourceMoves true when the moved node is the source of the arrow
    * @param bends     the stored bends of the arrow, in SVG units
    * @param tailAtPort true when the tail of the arrow is at a port of the source
    * @param headAtPort true when the head of the arrow is at a port of the target
    */
  final class StandIn(
      val element: dom.Element,
      start:       ArrowPosition,
      fixed:       NodeShape,
      moving:      NodeShape,
      sourceMoves: Boolean,
      bends:       Vector[Vec],
      tailAtPort:  Boolean,
      headAtPort:  Boolean
  ):
    private var position = start

    /** Route the copy for the move `d` of the moved node (SVG units). False when the copy has no Graphviz path.
      *
      * An end at a port keeps its tip of the start: the port of the moved node moves by `d`, and the port of the
      * fixed node stays.
      */
    def route(d: Vec): Boolean =
      val moved = shifted(moving, d)
      val (source, target) = if sourceMoves then (moved, fixed) else (fixed, moved)
      // The SVG point of a tip of the drawing (the y axis goes up in the drawing).
      def tip(p: Point, moves: Boolean) =
        Vec(p.x, -p.y) + (if moves then d else Vec(0, 0))
      val tailAt = Option.when(tailAtPort)(tip(start.startPoint, sourceMoves))
      val headAt = Option.when(headAtPort)(tip(start.endPoint, !sourceMoves))
      BendRender.reroute(element, position, source, target, bends, tailAt, headAt) match
        case Some(next) =>
          position = next
          true
        case None => false

  private def shifted(shape: NodeShape, d: Vec): NodeShape =
    shape match
      case NodeShape.Ellipse(c, rx, ry) => NodeShape.Ellipse(c + d, rx, ry)
      case NodeShape.Polygon(ps)        => NodeShape.Polygon(ps.map(_ + d))

  /** True when an arrow end at `port` has its tip at the port, and not on the border of the node on the ray from its
    * center. A bare `c` is the center: Graphviz then cuts the arrow at the border, as with no port.
    */
  private def atPort(port: ArrowPort): Boolean = !port.isEmpty && port != ArrowPort(None, Some("c"))

  /** A copy of the arrow `edge` for a stand-in: with no ids, no hit area, no labels and no tooltip, so that the
    * selection and the hit tests do not see it. The copy goes after the arrow.
    */
  private def copyOf(edge: dom.Element): dom.Element =
    val copy = edge.cloneNode(true).asInstanceOf[dom.Element]
    copy.querySelectorAll(s".${SelectableElement.hitAreaClass}, text, title, foreignObject").foreach(_.remove())
    (copy +: copy.querySelectorAll("[id]").toSeq.collect { case e: dom.Element => e }).foreach(_.removeAttribute("id"))
    copy.setAttribute("class", LinkClass)
    copy.setAttribute("pointer-events", "none")
    edge.parentNode.insertBefore(copy, edge.nextSibling)
    copy

  /** Start the look of a drag. `pressAt` is the client point of the press. `arrows` gives the visible arrows, with
    * their two ends and their ports. `positions` gives the position of each arrow in the SVG, by the value of its id. `shapes` gives
    * the shape of a node in the SVG, and `bends` the stored bends of an arrow, in layout points. None when the SVG has
    * no group for the pressed node, or when the drawing group has no screen matrix.
    *
    * The drag measures the drawing group, not the pressed node: a transform of the node (a frame of a layout
    * transition) is not a part of the map from the screen to the drawing.
    */
  def begin(
      svg:       dom.svg.SVG,
      mainGroup: dom.svg.G,
      strategy:  SelectableElementStrategy,
      plan:      NodeDragPlan,
      pressAt:   ClientPoint,
      arrows:    Iterable[Arrow],
      positions: Map[String, ArrowPosition],
      shapes:    NodeId => Option[NodeShape],
      bends:     ArrowId => Vector[LayoutPoint]
  ): Option[NodeDrag] =
    val groups = SelectableElement.query(svg, ElementIds(plan.nodes), strategy).flatMap(e => e.nodeId.map(_ -> e.ref)).toMap
    for
      _     <- groups.get(plan.pressed)
      start <- localPoint(mainGroup, pressAt)
      ctm   <- Option(mainGroup.getScreenCTM())
    yield
      val touched     = arrows.filter(a => plan.nodes.contains(a.source) || plan.nodes.contains(a.target)).toVector
      val edgeOf      = SelectableElement.query(svg, ElementIds(touched.map(_.id).toSet), strategy).flatMap(e => e.arrowId.map(_ -> e.ref)).toMap
      val (both, one) = touched.partition(a => plan.nodes.contains(a.source) && plan.nodes.contains(a.target))
      val stretched =
        one.flatMap: arrow =>
          val id = arrow.id
          edgeOf.get(id).map: edge =>
            val sourceMoves = plan.nodes.contains(arrow.source)
            val (fixedId, movingId) = if sourceMoves then (arrow.target, arrow.source) else (arrow.source, arrow.target)
            val standIn =
              for
                position <- positions.get(id.value)
                fixed    <- shapes(fixedId)
                moving   <- shapes(movingId)
              yield
                val copy = copyOf(edge)
                StandIn(
                  copy,
                  BendRender.drawnTips(copy, position),
                  fixed,
                  moving,
                  sourceMoves,
                  bends(id).map(BendRender.toSvg(_, plan.offset)),
                  atPort(arrow.drawnSourceArrowPort),
                  atPort(arrow.drawnTargetArrowPort)
                )
            // A copy with no Graphviz path cannot follow the node: it goes away.
            val routed = standIn.filter: s =>
              val ok = s.route(Vec(0, 0))
              if !ok then s.element.remove()
              ok
            edge.asInstanceOf[dom.html.Element].style.setProperty("visibility", "hidden")
            (edge, routed)
      val boxes = SelectableElement.query(svg, ElementIds(plan.groups), strategy).filter(_.groupId.isDefined).map(_.ref)
      svg.classList.add(DraggingClass)
      NodeDrag(plan, mainGroup, groups.values.toSeq ++ boxes ++ both.flatMap(a => edgeOf.get(a.id)), stretched, start, ctm.a)

  /** The snap grid under the drawing: a dot at each point of the grid of the layout.
    *
    * A place `(x, y)` of the layout is the point `(x - ox, oy - y)` of the SVG, for the offset `(ox, oy)` of the
    * layout. The layer goes after the background of the graph and before the first element, so that the background
    * does not hide it. The group of the link of the graph holds the background (see `Graphviz.sheetSelector`), so the
    * layer goes after that group.
    */
  private def gridLayer(mainGroup: dom.svg.G, offset: (Double, Double), pxPerUnit: Double): dom.Element =
    val g       = ManualLayoutOps.GridPt
    val (ox, oy) = offset
    val layer   = dom.document.createElementNS(SvgNs, "g")
    layer.setAttribute("class", GridClass)
    layer.setAttribute("pointer-events", "none")
    val defs    = dom.document.createElementNS(SvgNs, "defs")
    val pattern = dom.document.createElementNS(SvgNs, "pattern")
    val patternId = "gx-snap-grid-pattern"
    pattern.setAttribute("id", patternId)
    pattern.setAttribute("patternUnits", "userSpaceOnUse")
    pattern.setAttribute("width", g.toString)
    pattern.setAttribute("height", g.toString)
    // The dot is at the center of a tile, so the tile starts half a step before a point of the grid.
    pattern.setAttribute("x", (-ox - g / 2).toString)
    pattern.setAttribute("y", (oy - g / 2).toString)
    val dot = dom.document.createElementNS(SvgNs, "circle")
    dot.setAttribute("cx", (g / 2).toString)
    dot.setAttribute("cy", (g / 2).toString)
    // About one client pixel at the zoom of the start.
    dot.setAttribute("r", (1.1 / pxPerUnit).min(g / 4).toString)
    pattern.appendChild(dot)
    defs.appendChild(pattern)
    layer.appendChild(defs)
    val box  = mainGroup.getBBox()
    val rect = dom.document.createElementNS(SvgNs, "rect")
    val margin = 4000.0
    rect.setAttribute("x", (box.x - margin).toString)
    rect.setAttribute("y", (box.y - margin).toString)
    rect.setAttribute("width", (box.width + 2 * margin).toString)
    rect.setAttribute("height", (box.height + 2 * margin).toString)
    rect.setAttribute("fill", s"url(#$patternId)")
    layer.appendChild(rect)
    val sheetBlock   = Graphviz.sheetBlockOf(mainGroup)
    val firstElement = (0 until mainGroup.children.length).map(mainGroup.children.item)
      .find(c => c.tagName.equalsIgnoreCase("g") && !sheetBlock.exists(_ eq c))
    mainGroup.insertBefore(layer, firstElement.orNull)
    layer

end NodeDrag
