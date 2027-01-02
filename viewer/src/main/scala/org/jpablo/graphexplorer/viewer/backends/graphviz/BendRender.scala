package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.{ArrowFans, BendPath}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{ArrowEnd, Cubic, NodeShape, Vec}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{ArrowPosition, Point}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, AttributeId, NodeId}
import org.scalajs.dom

/** The arrows with bend points in the SVG of a free layout (ADR 0004, part 4).
  *
  * neato honours the `pos` of an arrow only in its `-n2` mode, and viz-js does not give that mode. Thus neato routes
  * each arrow, and this object draws the path of an arrow with bend points again, in the SVG:
  *   - The path is a smooth curve through the bends ([[BendPath.route]]). It goes from the boundary of the source node
  *     to the base of the arrowhead. The boundary comes from the shape of the node in the SVG: an ellipse, a polygon,
  *     or the hull of a path.
  *   - The arrowhead (and the tail decoration) turns and moves to the new end. Its shape stays.
  *   - Each path of a color list gets the new route.
  *   - Each label moves as one group (its texts and the shapes of an HTML label), with its anchor: the middle of the
  *     path, or a tip for a head label and a tail label. It keeps its side and its distance from the path, and it does
  *     not lie on the path.
  *
  * The canvas uses the same function for the look of a drag of a bend ([[reroute]]), so the drag shows the final
  * path with no new render.
  *
  * The SVG of Graphviz has the place `(x, y)` of the drawing at the point `(x, -y)`. A place of the layout is a place
  * of the drawing plus the offset of a pinned node.
  */
object BendRender:

  /** Draw each arrow of `bends` through its bend points, in the SVG of `drawn`. The positions of these arrows change
    * to the new ends, so that the end controls of a selected arrow are at the new ends.
    *
    * An end at a port (`b:n`, a field of a record) keeps its tip at the port, and not on the border of its node toward
    * the nearest bend. Graphviz gives the place of that tip ([[portTips]]).
    */
  def applyTo(
      drawn:  SvgWithPositions,
      graph:  ViewerGraph,
      layout: DiagramLayout,
      bends:  Map[ArrowId, Vector[LayoutPoint]]
  ): SvgWithPositions =
    if bends.isEmpty then drawn
    else
      offset(drawn.nodePositions, layout).fold(drawn): off =>
        val svg   = drawn.svg.ref
        val edges = edgesById(svg)
        val shape = nodeShapes(svg, drawn.nodePositions, drawn.nodeSizes)
        val rerouted =
          for
            (id, points) <- bends
            arrow        <- graph.arrows.get(id)
            edge         <- edges.get(id)
            position     <- drawn.edgePositions.get(id.value)
            source       <- shape(arrow.source)
            target       <- shape(arrow.target)
            (tailAt, headAt) = portTips(arrow, position)
            next         <- reroute(edge, position, source, target, points.map(toSvg(_, off)), tailAt, headAt)
          yield id.value -> next
        drawn.copy(edgePositions = drawn.edgePositions ++ rerouted)

  /** The tips of the ends of `arrow` that are at a port, in the SVG: `(tailAt, headAt)` for [[reroute]]. Graphviz
    * draws an end at a port with its tip at the port, thus the tip comes from `position`. An end that is not at a port
    * gives None.
    */
  def portTips(arrow: Arrow, position: ArrowPosition): (Option[Vec], Option[Vec]) =
    def svgPoint(p: Point) = Vec(p.x, -p.y)
    (
      Option.when(arrow.drawnSourceArrowPort.holdsTip)(svgPoint(position.startPoint)),
      Option.when(arrow.drawnTargetArrowPort.holdsTip)(svgPoint(position.endPoint))
    )

  /** The offset from the frame of the drawing to the frame of the layout: a place of the layout is a place of the
    * drawing plus this offset. A pinned node gives it. With no pinned node, there is none.
    */
  def offset(nodePositions: Map[String, Point], layout: DiagramLayout): Option[(Double, Double)] =
    nodePositions.iterator.flatMap((id, p) => layout.point(id).map(s => (s.x - p.x, s.y - p.y))).nextOption()

  /** The point of the SVG for the layout point `p`, with the offset `off` of the layout. */
  def toSvg(p: LayoutPoint, off: (Double, Double)): Vec = Vec(p.x - off._1, -(p.y - off._2))

  /** The arrows of the SVG, by their ids. */
  def edgesById(root: dom.Element): Map[ArrowId, dom.Element] = edgesInOrder(root).toMap

  /** The arrows of the SVG with their ids, in the order of the SVG. */
  private[graphviz] def edgesInOrder(root: dom.Element): Vector[(ArrowId, dom.Element)] =
    root.querySelectorAll("g.edge").toVector.flatMap(e => ArrowId.fromSvg(e.id).map(_ -> e))

  /** The nodes of the SVG, by their ids. */
  def nodesById(root: dom.Element): Map[NodeId, dom.Element] =
    root.querySelectorAll("g.node").toSeq.collect { case e: dom.Element => e }.flatMap(e => NodeId.fromSvg(e.id).map(_ -> e)).toMap

  /** The shape of each node of `root`, by its id, for the ends of an arrow with bends. A node with no shape in the
    * SVG (the shape `none` or `plain`) uses its box from Graphviz: `nodePositions` (the y axis up) and `nodeSizes`.
    * The render and the drag of a bend use this same function.
    */
  def nodeShapes(root: dom.Element, nodePositions: Map[String, Point], nodeSizes: Map[String, (Double, Double)]): NodeId => Option[NodeShape] =
    val nodes = nodesById(root)
    id =>
      nodes.get(id).flatMap: g =>
        shapeOf(g).orElse:
          for
            p      <- nodePositions.get(id.value)
            (w, h) <- nodeSizes.get(id.value)
          yield NodeShape.box(Vec(p.x, -p.y), w, h)

  /** The shape of a Graphviz node: its largest ellipse, polygon or path, without the marks of the selection.
    * A node with more than one periphery, or a record with cells, has more than one. Graphviz draws some shapes as a path, for example a rounded box or a
    * cylinder: the shape is then the hull of the points of the path. None for a node with no such element (the shape
    * `none` or `plain`).
    */
  def shapeOf(node: dom.Element): Option[NodeShape] =
    val shapes =
      node.querySelectorAll("ellipse, polygon, path").toSeq.collect { case e: dom.Element if !SelectableElement.isMark(e) => e }.flatMap: e =>
        if e.tagName.equalsIgnoreCase("path") then NodeShape.ofPath(e.getAttribute("d"))
        else if e.tagName.equalsIgnoreCase("ellipse") then
          for
            cx <- num(e, "cx")
            cy <- num(e, "cy")
            rx <- num(e, "rx")
            ry <- num(e, "ry")
            if rx > 0 && ry > 0
          yield NodeShape.Ellipse(Vec(cx, cy), rx, ry)
        else
          val points = pointsOf(e.getAttribute("points"))
          Option.when(points.size >= 3)(NodeShape.Polygon(points))
    shapes.maxByOption(area).filter(area(_) > 0)

  private def area(shape: NodeShape): Double =
    shape match
      case NodeShape.Ellipse(_, rx, ry) => 4 * rx * ry
      case NodeShape.Polygon(ps)        => (ps.map(_.x).max - ps.map(_.x).min) * (ps.map(_.y).max - ps.map(_.y).min)

  /** The parts of an arrow in the SVG (see [[partsOf]]).
    *
    * @param splines the paths of the arrow: one path, or one path for each color of a color list (`color="red:blue"`)
    * @param halos   the invisible paths for the hit test (`SelectableElement.hitAreaClass`)
    * @param head    the shapes of the arrowhead at the target
    * @param tail    the shapes of the tail decoration at the source
    * @param labels  the elements of each label (a text, an image, or a shape of an HTML label), by the index of the
    *                label
    */
  final case class EdgeParts(
      splines: Vector[dom.Element],
      halos:   Vector[dom.Element],
      head:    Vector[dom.Element],
      tail:    Vector[dom.Element],
      labels:  Vector[Vector[dom.Element]]
  )

  /** The mark of a part on an element of an arrow: `spline`, `head`, `tail`, or `label:<index>`. The first reroute
    * puts the marks, and each later reroute reads them. Thus a part keeps its meaning during a drag, also when a
    * label moves near an other part.
    */
  private val PartAttr = "data-gx-part"

  /** The marks of the length of the arrowhead and of the tail decoration on the group of the arrow, in SVG units (see
    * [[reroute]]). A length does not change during a drag, so a cancel of the drag keeps the marks.
    */
  private val HeadLengthAttr = "data-gx-head-length"
  private val TailLengthAttr = "data-gx-tail-length"

  /** The mark of a label on the group of the arrow: `data-gx-label-<index>` holds its anchor (see [[LabelAnchor]]). */
  private def labelAttr(i: Int) = s"data-gx-label-$i"

  /** The part of an arrow that a label belongs to: the tail, the middle of the path, or the head. */
  private enum Anchor derives CanEqual:
    case Tail, Mid, Head

  /** The place of a label relative to its anchor: `along` the direction of the path at the anchor, and `across` it
    * (to the left of the direction). `halfW` and `halfH` are half of the size of the label.
    */
  private final case class LabelAnchor(anchor: Anchor, along: Double, across: Double, halfW: Double, halfH: Double):
    def text: String = s"$anchor ${fmt(along)} ${fmt(across)} ${fmt(halfW)} ${fmt(halfH)}"

  private object LabelAnchor:
    def parse(text: String): Option[LabelAnchor] =
      text.trim.split("\\s+") match
        case Array(a, al, ac, w, h) =>
          for
            anchor <- Anchor.values.find(_.toString == a)
            along  <- al.toDoubleOption
            across <- ac.toDoubleOption
            halfW  <- w.toDoubleOption
            halfH  <- h.toDoubleOption
          yield LabelAnchor(anchor, along, across, halfW, halfH)
        case _ => None

  /** A box in the frame of the SVG. */
  private final case class Rect(x0: Double, y0: Double, x1: Double, y1: Double):
    def grow(d: Double): Rect          = Rect(x0 - d, y0 - d, x1 + d, y1 + d)
    def union(o: Rect): Rect           = Rect(x0 min o.x0, y0 min o.y0, x1 max o.x1, y1 max o.y1)
    def intersects(o: Rect): Boolean   = x0 <= o.x1 && o.x0 <= x1 && y0 <= o.y1 && o.y0 <= y1
    def holds(p: Vec): Boolean         = x0 <= p.x && p.x <= x1 && y0 <= p.y && p.y <= y1
    def center: Vec                    = Vec((x0 + x1) / 2, (y0 + y1) / 2)

  private def rectOf(points: Seq[Vec]): Option[Rect] =
    Option.when(points.nonEmpty)(Rect(points.map(_.x).min, points.map(_.y).min, points.map(_.x).max, points.map(_.y).max))

  private def isText(e: dom.Element): Boolean = e.tagName.equalsIgnoreCase("text")

  /** The box of an element of a label. A text has no geometry in an SVG that is not on the page, so its box is an
    * estimate from its anchor, its font size and its number of letters.
    */
  private def rectOfElement(e: dom.Element): Option[Rect] =
    e.tagName.toLowerCase match
      case "text" =>
        for
          x <- num(e, "x")
          y <- num(e, "y")
        yield
          val size  = num(e, "font-size").getOrElse(14.0)
          val width = 0.55 * size * e.textContent.length
          val x0 = Option(e.getAttribute("text-anchor")).getOrElse("start") match
            case "middle" => x - width / 2
            case "end"    => x - width
            case _        => x
          Rect(x0, y - 0.75 * size, x0 + width, y + 0.25 * size)
      case "image" | "rect" =>
        for
          x <- num(e, "x")
          y <- num(e, "y")
        yield Rect(x, y, x + num(e, "width").getOrElse(0.0), y + num(e, "height").getOrElse(0.0))
      case "ellipse" =>
        for
          cx <- num(e, "cx")
          cy <- num(e, "cy")
        yield
          val (rx, ry) = (num(e, "rx").getOrElse(0.0), num(e, "ry").getOrElse(0.0))
          Rect(cx - rx, cy - ry, cx + rx, cy + ry)
      case "path" => rectOf(BendPath.pathPoints(e.getAttribute("d")))
      case _      => rectOf(pointsOf(e.getAttribute("points")))

  /** The box of the text `e` of the SVG (see [[rectOfElement]]), for the arrows that must not go through it. */
  private[graphviz] def boxOfText(e: dom.Element): Option[ArrowFans.Box] =
    rectOfElement(e).map(r => ArrowFans.Box(r.x0, r.y0, r.x1, r.y1))

  /** The points of a shape: the points of a polygon or of a path, or the four sides of an ellipse. */
  private[graphviz] def shapePoints(e: dom.Element): Vector[Vec] =
    if e.tagName.equalsIgnoreCase("ellipse") then
      (for
        cx <- num(e, "cx")
        cy <- num(e, "cy")
        rx <- num(e, "rx")
        ry <- num(e, "ry")
      yield Vector(Vec(cx - rx, cy), Vec(cx + rx, cy), Vec(cx, cy - ry), Vec(cx, cy + ry))).getOrElse(Vector.empty)
    else if e.tagName.equalsIgnoreCase("path") then BendPath.pathPoints(e.getAttribute("d"))
    else pointsOf(e.getAttribute("points"))

  /** The parts of the arrow `edge`, with the tips `current`. None when the arrow has no Graphviz path.
    *
    *   - A spline is a path that is not a halo and that goes from the start to the end of the first path. Each path of
    *     a color list is a spline.
    *   - A decoration is a shape near a tip: each of its points is less than about 1.6 lengths of the decoration from
    *     the tip. A shape of an HTML label is larger, so it is not a decoration.
    *   - Each other element (a text, an image, a shape) is a part of a label. The elements of one label touch each
    *     other: the lines of a text, and the cells and the texts of an HTML table.
    *
    * The first call marks each element ([[PartAttr]]), and each later call reads the marks.
    */
  def partsOf(edge: dom.Element, current: ArrowPosition): Option[EdgeParts] =
    val elements = edge.querySelectorAll("path, polygon, polyline, ellipse, text, image").toSeq.collect { case e: dom.Element => e }.toVector
      .filterNot(_.classList.contains(SelectableElement.gapPartClass))
    val halos    = elements.filter(_.classList.contains(SelectableElement.hitAreaClass))
    val rest     = elements.filterNot(_.classList.contains(SelectableElement.hitAreaClass))
    val marked   = rest.exists(_.hasAttribute(PartAttr))
    if marked then
      def part(name: String) = rest.filter(e => Option(e.getAttribute(PartAttr)).contains(name))
      val labels = rest
        .flatMap(e => Option(e.getAttribute(PartAttr)).filter(_.startsWith("label:")).flatMap(_.drop(6).toIntOption).map(_ -> e))
        .groupMap(_._1)(_._2)
      val count = labels.keys.maxOption.fold(0)(_ + 1)
      val splines = part("spline")
      Option.when(splines.nonEmpty)(EdgeParts(splines, halos, part("head"), part("tail"), Vector.tabulate(count)(i => labels.getOrElse(i, Vector.empty))))
    else
      val first = rest.find(e => e.tagName.equalsIgnoreCase("path") && ArrowPath.segments(e).nonEmpty)
      first.map: path =>
        val old = ArrowPath.segments(path)
        val (start, end) = (old.head.p0, old.last.p1)
        val splines = rest.filter: e =>
          (e eq path) || (e.tagName.equalsIgnoreCase("path") && !Option(e.getAttribute("fill")).exists(f => f != "none") && {
            val segs = ArrowPath.segments(e)
            segs.nonEmpty && (segs.head.p0 - start).length <= 12 && (segs.last.p1 - end).length <= 12
          })
        val headTip = Vec(current.endPoint.x, -current.endPoint.y)
        val tailTip = Vec(current.startPoint.x, -current.startPoint.y)
        def nearHead(e: dom.Element) = isNearTip(e, headTip, end)
        def nearTail(e: dom.Element) = isNearTip(e, tailTip, start)
        val others = rest.filterNot(e => splines.exists(_ eq e))
        val head   = others.filter(e => nearHead(e) && (!nearTail(e) || (centerOf(e).fold(0.0)(c => (c - headTip).length) <= centerOf(e).fold(0.0)(c => (c - tailTip).length))))
        val tail   = others.filter(e => !head.exists(_ eq e) && nearTail(e))
        val labels = groupLabels(others.filterNot(e => head.exists(_ eq e) || tail.exists(_ eq e)))
        splines.foreach(_.setAttribute(PartAttr, "spline"))
        head.foreach(_.setAttribute(PartAttr, "head"))
        tail.foreach(_.setAttribute(PartAttr, "tail"))
        labels.zipWithIndex.foreach((group, i) => group.foreach(_.setAttribute(PartAttr, s"label:$i")))
        EdgeParts(splines, halos, head, tail, labels)

  /** True when the shape `e` is a decoration at the tip `tip` of an arrow. The path of the arrow ends at `base`, so the
    * length of the decoration is the distance between the two. Each point of a decoration is less than about 1.6
    * lengths from the tip. With no distance, the arrow has no decoration there.
    */
  private[graphviz] def isNearTip(e: dom.Element, tip: Vec, base: Vec): Boolean =
    val length = (tip - base).length
    length > 0.5 && !isText(e) && !e.tagName.equalsIgnoreCase("image") && {
      val points = shapePoints(e)
      points.nonEmpty && points.forall(p => (p - tip).length <= (length max 4) * 1.6 + 3)
    }

  /** The labels of the elements `elements`: the elements that touch each other are one label. */
  private def groupLabels(elements: Vector[dom.Element]): Vector[Vector[dom.Element]] =
    val rects  = elements.map(rectOfElement)
    val parent = Array.tabulate(elements.size)(identity)
    def find(i: Int): Int = if parent(i) == i then i else { parent(i) = find(parent(i)); parent(i) }
    def join(i: Int, j: Int): Unit = parent(find(i)) = find(j)
    def size(e: dom.Element) = num(e, "font-size").getOrElse(14.0)
    for
      i <- elements.indices
      j <- (i + 1) until elements.size
      ri <- rects(i)
      rj <- rects(j)
    do
      val (ei, ej) = (elements(i), elements(j))
      val touch =
        if isText(ei) && isText(ej) then
          // Two lines of one text: one above the other, with less than one and a half lines between them.
          ri.x0 <= rj.x1 && rj.x0 <= ri.x1 && math.abs(num(ei, "y").getOrElse(0.0) - num(ej, "y").getOrElse(0.0)) <= 1.5 * (size(ei) max size(ej))
        else if isText(ei) || isText(ej) then ri.intersects(rj)
        else ri.grow(0.5).intersects(rj)
      if touch then join(i, j)
    elements.indices.groupBy(find).toVector.sortBy(_._2.min).map(_._2.sorted.map(elements).toVector)

  /** The point and the direction of the path `segments` at half of its length. */
  private def middle(segments: Vector[Cubic]): (Vec, Vec) =
    val mid  = BendPath.pointAtHalf(segments)
    val pts  = segments.flatMap(s => (0 to 16).map(i => s.at(i / 16.0)))
    val i    = pts.indices.minByOption(k => (pts(k) - mid).length).getOrElse(0)
    val dir  = (pts((i + 1) min (pts.size - 1)) - pts((i - 1) max 0)).unit.getOrElse(Vec(1, 0))
    (mid, dir)

  /** Draw the arrow `edge` again: from `source` through `bends` (points of the SVG) to `target`.
    *
    * `current` is the position of the arrow as the SVG draws it now: its end tips, in the frame of the drawing. The
    * decorations turn from these tips to the new tips. The result is the new position, in the same frame. None when
    * the path of the arrow is not a Graphviz path.
    *
    * Each path of the arrow gets the new route: also each path of a color list. Each label moves as one group, with
    * its anchor: the middle of the path for the main label and the external label, and the tip for the head label
    * and the tail label. A label keeps its side and its distance from the path at its anchor, and it moves off the
    * path when the new path goes through it.
    *
    * An end at a port has its tip at the point `tailAt` or `headAt` of the SVG, and not on the border of its node
    * (see [[BendPath.route]]).
    */
  def reroute(
      edge:    dom.Element,
      current: ArrowPosition,
      source:  NodeShape,
      target:  NodeShape,
      bends:   Vector[Vec],
      tailAt:  Option[Vec] = None,
      headAt:  Option[Vec] = None
  ): Option[ArrowPosition] =
    partsOf(edge, current).flatMap: parts =>
      val old = ArrowPath.segments(parts.splines.head)
      Option.when(old.nonEmpty):
        val headTip = Vec(current.endPoint.x, -current.endPoint.y)
        val tailTip = Vec(current.startPoint.x, -current.startPoint.y)
        val (oldStart, oldEnd) = (old.head.p0, old.last.p1)
        def decoration(tip: Vec, base: Vec, shapes: Vector[dom.Element]): Double =
          val l = (tip - base).length
          if l > 0.5 && shapes.nonEmpty then l else 0.0
        // The first reroute reads the length of each decoration from the path of Graphviz, and it marks the arrow.
        // Each later reroute reads the mark. Near a node, a route leaves less room for the arrowhead, and its path
        // ends nearer to the tip (see `BendPath.route`). A length read back from such a path was too short, and the
        // line then went under an open arrowhead.
        def lengthOf(attr: String, tip: Vec, base: Vec, shapes: Vector[dom.Element]): Double =
          Option(edge.getAttribute(attr)).flatMap(_.trim.toDoubleOption).getOrElse:
            val l = decoration(tip, base, shapes)
            edge.setAttribute(attr, fmt(l))
            l
        val headLength = lengthOf(HeadLengthAttr, headTip, oldEnd, parts.head)
        val tailLength = lengthOf(TailLengthAttr, tailTip, oldStart, parts.tail)
        // The frames of the old path, for the first mark of a label.
        val oldHead = ArrowEnd(headTip, (headTip - oldEnd).unit.getOrElse(Vec(1, 0)))
        val oldTail = ArrowEnd(tailTip, (tailTip - oldStart).unit.getOrElse(Vec(-1, 0)))
        val anchors = parts.labels.indices.map(i => i -> Option(edge.getAttribute(labelAttr(i))).flatMap(LabelAnchor.parse)).toMap
        val oldMid  = middle(old)
        val firstAnchors =
          parts.labels.zipWithIndex.collect:
            case (group, i) if anchors(i).isEmpty =>
              group.flatMap(rectOfElement).reduceOption(_.union(_)).map: box =>
                val c = box.center
                val anchor = labelAnchorOf(edge, c, tailTip, oldMid._1, headTip)
                val (p, u) = anchor match
                  case Anchor.Tail => (oldTail.tip, oldTail.direction)
                  case Anchor.Mid  => oldMid
                  case Anchor.Head => (oldHead.tip, oldHead.direction)
                val n = Vec(-u.y, u.x)
                val a = LabelAnchor(anchor, (c - p).dot(u), (c - p).dot(n), (box.x1 - box.x0) / 2, (box.y1 - box.y0) / 2)
                edge.setAttribute(labelAttr(i), a.text)
                i -> a
        val labelAnchors = anchors.collect { case (i, Some(a)) => i -> a } ++ firstAnchors.flatten
        val route = BendPath.route(source, target, bends, headLength, tailLength, tailAt, headAt)
        val d     = BendPath.pathData(route.segments)
        (parts.splines ++ parts.halos).foreach(ArrowPath.draw(_, d))
        // The decorations turn and move with their end.
        val moveHead = BendPath.endMove(oldHead, route.head)
        val moveTail = BendPath.endMove(oldTail, route.tail)
        if headLength > 0 then parts.head.foreach(mapShape(_, moveHead))
        if tailLength > 0 then parts.tail.foreach(mapShape(_, moveTail))
        // The labels: each label moves as one group, to its anchor on the new path.
        val newMid  = middle(route.segments)
        val samples = route.segments.flatMap(s => (0 to 24).map(i => s.at(i / 24.0)))
        parts.labels.zipWithIndex.foreach: (group, i) =>
          for
            a   <- labelAnchors.get(i)
            box <- group.flatMap(rectOfElement).reduceOption(_.union(_))
          do
            val (p, u) = a.anchor match
              case Anchor.Tail => (route.tail.tip, route.tail.direction)
              case Anchor.Mid  => newMid
              case Anchor.Head => (route.head.tip, route.head.direction)
            val n    = Vec(-u.y, u.x)
            val side = if a.across >= 0 then n else n * -1
            def onPath(c: Vec): Boolean =
              val r = Rect(c.x - a.halfW, c.y - a.halfH, c.x + a.halfW, c.y + a.halfH).grow(1)
              samples.exists(r.holds)
            val wanted = p + u * a.along + n * a.across
            val target = Iterator.iterate(wanted)(_ + side * 2).take(200).find(c => !onPath(c)).getOrElse(wanted)
            val delta  = target - box.center
            group.foreach(e => moveElement(e, delta))
        def drawing(v: Vec) = Point(v.x, -v.y)
        val controls = route.segments.headOption.map(_.p0).toList ++ route.segments.flatMap(s => List(s.c1, s.c2, s.p1))
        ArrowPosition(drawing(route.tail.tip), drawing(route.head.tip), controls.map(drawing))

  // ------------------------------------------------------------ an arrow to a group box (lhead, ltail)

  /** End each arrow with `lhead` at the border of the drawn box of that group, and start each arrow with `ltail` at
    * the border of its box, as `dot` does with `compound=true` (ADR 0004).
    *
    * `neato` ignores `compound`, `lhead` and `ltail`, so it ends such an arrow at the node. Thus this function cuts the
    * path of the drawing where it goes into the box: the arrowhead moves to that point, it turns to the direction of
    * the path there, and the path stops at the base of the arrowhead. The box is the box that the canvas draws, with
    * its margin and its label band (see [[ClusterLabelRoom]]), so this function comes after it.
    *
    *   - The graph must have `compound=true`, as for `dot`.
    *   - For `lhead`, the head of the arrow must be in the group, and the tail must not be in it. For `ltail`, the
    *     reverse. Else the arrow does not change, as in `dot`.
    *   - A group with no outline in the SVG (`peripheries=0` and no fill) does not change the arrow.
    *   - The labels of the arrow stay where `neato` put them.
    */
  def clipAtGroupBoxes(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions =
    def isTrue(v: String) = Set("true", "yes", "1").contains(v.trim.toLowerCase)
    val compound = graph.elements.graphAttributes.get(AttributeId("compound")).exists(v => isTrue(v.toString))
    val wanted = graph.arrows.values.toVector.flatMap: arrow =>
      def attr(name: String) = arrow.attributes.get(AttributeId(name)).map(_.toString.trim).filter(_.nonEmpty)
      val (head, tail) = (attr("lhead"), attr("ltail"))
      Option.when(head.isDefined || tail.isDefined)((arrow, head, tail))
    if !compound || wanted.isEmpty then drawn
    else
      val svg   = drawn.svg.ref
      val edges = edgesById(svg)
      // The outline of each drawn group: the largest polygon or path of its box.
      val boxes = svg.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }.flatMap: cluster =>
        val outline = cluster.querySelectorAll("polygon, path").toSeq.collect { case e: dom.Element => e }
          .flatMap(e => rectOf(shapePoints(e)))
          .maxByOption(r => (r.x1 - r.x0) * (r.y1 - r.y0))
        Option(cluster.querySelector("title")).map(_.textContent).zip(outline)
      .toMap
      def member(group: String, node: NodeId) = drawn.groupLabels.get(group).exists(_.nodes.contains(node.value))
      val clipped =
        for
          (arrow, head, tail) <- wanted
          edge                <- edges.get(arrow.id)
          position            <- drawn.edgePositions.get(arrow.id.value)
          headBox = head.filter(g => member(g, arrow.target) && !member(g, arrow.source)).flatMap(boxes.get)
          tailBox = tail.filter(g => member(g, arrow.source) && !member(g, arrow.target)).flatMap(boxes.get)
          if headBox.isDefined || tailBox.isDefined
          next <- clipEnds(edge, position, headBox, tailBox)
        yield arrow.id.value -> next
      drawn.copy(edgePositions = drawn.edgePositions ++ clipped)

  /** Cut the arrow `edge` at the box `headBox` (its head) and at the box `tailBox` (its tail), in the frame of the SVG. */
  private def clipEnds(edge: dom.Element, current: ArrowPosition, headBox: Option[Rect], tailBox: Option[Rect]): Option[ArrowPosition] =
    partsOf(edge, current).flatMap: parts =>
      val old = ArrowPath.segments(parts.splines.head)
      Option.when(old.nonEmpty):
        val headTip = Vec(current.endPoint.x, -current.endPoint.y)
        val tailTip = Vec(current.startPoint.x, -current.startPoint.y)
        def length(tip: Vec, base: Vec, shapes: Vector[dom.Element]): Double =
          val l = (tip - base).length
          if l > 0.5 && shapes.nonEmpty then l else 0.0
        val headLength = length(headTip, old.last.p1, parts.head)
        val tailLength = length(tailTip, old.head.p0, parts.tail)
        var segments   = old
        var (head, tail) = (headTip, tailTip)
        // The path ends at the base of the arrowhead, and the arrowhead can be the only part in the box. Thus the search
        // goes on the path and on the line of the decoration to its tip.
        def withLine(path: Vector[Cubic], to: Vec): Vector[Cubic] =
          path.lastOption.map(_.p1).filter(end => (to - end).length > 0.5).fold(path): end =>
            path :+ Cubic(end, end + (to - end) * (1.0 / 3), end + (to - end) * (2.0 / 3), to)
        headBox.foreach: box =>
          cutAtBox(withLine(segments, headTip), box, headLength).foreach: (cut, tip, direction) =>
            val from = ArrowEnd(headTip, (headTip - old.last.p1).unit.getOrElse(direction))
            if headLength > 0 then parts.head.foreach(mapShape(_, BendPath.endMove(from, ArrowEnd(tip, direction))))
            segments = cut
            head = tip
        tailBox.foreach: box =>
          // The tail is the head of the reversed path.
          cutAtBox(withLine(reversed(segments), tailTip), box, tailLength).foreach: (cut, tip, direction) =>
            val from = ArrowEnd(tailTip, (tailTip - old.head.p0).unit.getOrElse(direction))
            if tailLength > 0 then parts.tail.foreach(mapShape(_, BendPath.endMove(from, ArrowEnd(tip, direction))))
            segments = reversed(cut)
            tail = tip
        val d = BendPath.pathData(segments)
        (parts.splines ++ parts.halos).foreach(ArrowPath.draw(_, d))
        def drawing(v: Vec) = Point(v.x, -v.y)
        val controls = segments.headOption.map(_.p0).toList ++ segments.flatMap(s => List(s.c1, s.c2, s.p1))
        ArrowPosition(drawing(tail), drawing(head), controls.map(drawing))

  private def reversed(segments: Vector[Cubic]): Vector[Cubic] =
    segments.reverse.map(c => Cubic(c.p1, c.c2, c.c1, c.p0))

  /** The path `segments` up to the base of its arrowhead, when the path goes into `box`: the tip is the first point of
    * the path in the box, and the base is `headLength` before the tip, on the path. The result has the cut path, the
    * tip and the direction of the arrow at the tip. None when the path starts in the box, when it does not go into
    * the box, or when it is shorter than the arrowhead.
    */
  private def cutAtBox(segments: Vector[Cubic], box: Rect, headLength: Double): Option[(Vector[Cubic], Vec, Vec)] =
    val steps   = 64
    val samples = segments.indices.flatMap(i => (0 to steps).map(k => (i, k.toDouble / steps))).toVector
    def at(s: (Int, Double)): Vec = segments(s._1).at(s._2)
    // Bisect the parameter of one segment, from `t0` (where `test` is false) to `t1` (where it is true).
    def bisect(i: Int, t0: Double, t1: Double, test: Vec => Boolean): Double =
      (1 to 40).foldLeft((t0, t1)) { case ((lo, hi), _) =>
        val mid = (lo + hi) / 2
        if test(segments(i).at(mid)) then (lo, mid) else (mid, hi)
      }._2
    if samples.isEmpty || box.holds(at(samples.head)) then None
    else
      samples.indexWhere(s => box.holds(at(s))) match
        case j if j <= 0 => None
        case j =>
          val (i, t0) = samples(j - 1)
          val tc      = bisect(i, t0, samples(j)._2, box.holds)
          val tip     = segments(i).at(tc)
          if headLength <= 0 then
            val cut = segments.take(i) :+ segments(i).split(tc)._1
            Some((cut, tip, (tip - segments(i).at(t0)).unit.getOrElse(Vec(1, 0))))
          else
            // The base: back from the tip on the path, at the length of the arrowhead from the tip.
            val far = (j - 1 to 0 by -1).find(k => (at(samples(k)) - tip).length >= headLength)
            far.flatMap: m =>
              val (ib, tFar)  = samples(m)
              val tNear       = if samples(m + 1)._1 == ib then samples(m + 1)._2 else 1.0
              val tb          = bisect(ib, tNear, tFar, p => (p - tip).length >= headLength)
              val base        = segments(ib).at(tb)
              val cut         = segments.take(ib) :+ segments(ib).split(tb)._1
              (tip - base).unit.map(direction => (cut, tip, direction))

  /** The anchor of a label with its center at `c`: the part of the arrow of the nearest label center of Graphviz
    * (`lp` and `xlp` for the middle, `head_lp` and `tail_lp` for the tips, see `Graphviz.markLabelCenters`). With no
    * label center, the nearest of the tail tip, the middle of the path and the head tip.
    */
  private def labelAnchorOf(edge: dom.Element, c: Vec, tailTip: Vec, mid: Vec, headTip: Vec): Anchor =
    def at(name: String): Option[Vec] =
      Option(edge.getAttribute(s"data-gx-$name")).map(_.split(',').flatMap(_.trim.toDoubleOption)).collect { case Array(x, y) => Vec(x, y) }
    val marked = Seq("lp" -> Anchor.Mid, "xlp" -> Anchor.Mid, "head-lp" -> Anchor.Head, "tail-lp" -> Anchor.Tail).flatMap((n, a) => at(n).map(_ -> a))
    val choices = if marked.nonEmpty then marked else Seq(tailTip -> Anchor.Tail, mid -> Anchor.Mid, headTip -> Anchor.Head)
    choices.minBy((p, _) => (p - c).length)._2

  /** Move a text, an image or a shape by `delta`. */
  private def moveElement(e: dom.Element, delta: Vec): Unit =
    e.tagName.toLowerCase match
      case "text" | "image" | "rect" =>
        for
          x <- num(e, "x")
          y <- num(e, "y")
        do
          e.setAttribute("x", fmt(x + delta.x))
          e.setAttribute("y", fmt(y + delta.y))
      case _ => mapShape(e, _ + delta)

  /** The position `current` of the arrow `edge`, with each end at the drawn tip of its decoration.
    *
    * Graphviz stops an arrowhead a small distance before the end of the arrow, and the stroke of the head covers the
    * gap. A copy of the arrow with a thinner stroke shows the gap. Thus the tip here is the point of the decoration
    * that is farthest along the end of the path. An end with no decoration stays. A label is not a decoration (see
    * [[partsOf]]).
    */
  def drawnTips(edge: dom.Element, current: ArrowPosition): ArrowPosition =
    partsOf(edge, current).fold(current): parts =>
      val old = ArrowPath.segments(parts.splines.head)
      if old.isEmpty then current
      else
        val headTip = Vec(current.endPoint.x, -current.endPoint.y)
        val tailTip = Vec(current.startPoint.x, -current.startPoint.y)
        def tip(at: Vec, base: Vec, shapes: Vector[dom.Element]): Vec =
          (at - base).unit.filter(_ => (at - base).length > 0.5).fold(at): dir =>
            shapes.flatMap(shapePoints).map(p => (p - base).dot(dir)).maxOption.fold(at)(far => base + dir * far)
        val head = tip(headTip, old.last.p1, parts.head)
        val tail = tip(tailTip, old.head.p0, parts.tail)
        current.copy(startPoint = Point(tail.x, -tail.y), endPoint = Point(head.x, -head.y))

  /** The center of a decoration: the center of its box. */
  private def centerOf(e: dom.Element): Option[Vec] =
    val points =
      if e.tagName.equalsIgnoreCase("ellipse") then (num(e, "cx") zip num(e, "cy")).map((x, y) => Vec(x, y)).toVector
      else if e.tagName.equalsIgnoreCase("path") then BendPath.pathPoints(e.getAttribute("d"))
      else pointsOf(e.getAttribute("points"))
    Option.when(points.nonEmpty)(NodeShape.Polygon(points).center)

  /** Move each point of a decoration with `move`. */
  private[graphviz] def mapShape(e: dom.Element, move: Vec => Vec): Unit =
    if e.tagName.equalsIgnoreCase("ellipse") then
      for
        cx <- num(e, "cx")
        cy <- num(e, "cy")
      do
        val c = move(Vec(cx, cy))
        e.setAttribute("cx", fmt(c.x))
        e.setAttribute("cy", fmt(c.y))
    else if e.tagName.equalsIgnoreCase("path") then
      Option(e.getAttribute("d")).foreach(d => e.setAttribute("d", mapPathPoints(d, move)))
    else
      val points = pointsOf(e.getAttribute("points")).map(move)
      e.setAttribute("points", points.map(p => s"${fmt(p.x)},${fmt(p.y)}").mkString(" "))

  private val Number = """-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""".r

  /** The points of a `points` attribute: `x,y x,y ...`. */
  private[graphviz] def pointsOf(text: String): Vector[Vec] =
    Option(text).fold(Vector.empty): t =>
      val values = Number.findAllIn(t).flatMap(_.toDoubleOption).toVector
      values.grouped(2).collect { case Vector(x, y) => Vec(x, y) }.toVector


  /** The path data with each pair of numbers moved. Graphviz writes a decoration path with absolute `M` and `C`
    * commands, so each pair is a point.
    */
  private[graphviz] def mapPathPoints(d: String, move: Vec => Vec): String =
    val tokens = """[A-Za-z]|-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""".r.findAllIn(d).toVector
    val out    = Vector.newBuilder[String]
    var pending = Option.empty[Double]
    tokens.foreach: token =>
      token.toDoubleOption match
        case None => pending = None; out += token
        case Some(v) =>
          pending match
            case None => pending = Some(v)
            case Some(x) =>
              val p = move(Vec(x, v))
              out += s"${fmt(p.x)},${fmt(p.y)}"
              pending = None
    out.result().mkString(" ")

  private def num(e: dom.Element, name: String): Option[Double] = Option(e.getAttribute(name)).flatMap(_.trim.toDoubleOption)

  private[graphviz] def fmt(v: Double): String = (math.round(v * 1000).toDouble / 1000).toString

end BendRender
