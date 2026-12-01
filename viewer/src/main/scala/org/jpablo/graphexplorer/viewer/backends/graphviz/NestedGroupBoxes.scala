package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.BendPath.Vec
import org.jpablo.graphexplorer.gxcore.layout.FreeLayout
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.viewer.backends.LocalImages
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Attributes, GroupId}
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** The box of each nested group in the SVG of a free layout (ADR 0004).
  *
  * `neato` draws the free layout, and it draws only the top groups: a group in a group gets no box. `fdp` draws the
  * nested groups, but it does not keep the pinned places. Thus the renderer lets `neato` draw the boxes of each depth
  * of groups in one more pass:
  *   - The pass for the depth `d` removes each group above the depth `d`. Thus the groups of the depth `d` are top
  *     groups, and `neato` draws them, with their style and their label.
  *   - Each node of the pass is pinned at its place in the main drawing, and the pass has no arrows. The box of a
  *     group is then a tight box around its nodes, as in the main drawing.
  *   - The boxes of the pass go into the main SVG after the boxes that it has: a parent box comes before its child
  *     boxes, and the boxes come before the nodes, as in `dot`. A pinned node gives the move from the frame of the
  *     pass to the frame of the main drawing.
  *
  * Then [[ClusterLabelRoom]] gives each box its margin and the room for its label. A drawing with no nested group
  * needs no pass. An automatic diagram does not come here.
  */
object NestedGroupBoxes:

  /** Add to `svg` the box of each nested group of `graph`. `graph` is the graph of the render: the pins and the
    * engine of the free layout are in it. A pass that fails adds no box.
    */
  def addTo(
      draw:   GraphvizRenderer.DrawText,
      graph:  ViewerGraph,
      svg:    SvgWithPositions,
      images: LocalImages
  ): Future[SvgWithPositions] =
    given ExecutionContext = Graphviz.sameTask
    val parent = graph.memberships
    // The groups of the source: the root group of the graph is not a member and holds no member in the map.
    val subgraphs = graph.groupIds.filter(g => parent.contains(g) || parent.valuesIterator.contains(g))
    def depth(g: GroupId): Int =
      Iterator.iterate(parent.get(g))(_.flatMap(parent.get)).take(64).takeWhile(_.isDefined).size
    val depths   = subgraphs.map(g => g -> depth(g)).toMap
    val maxDepth = depths.values.maxOption.getOrElse(0)
    // One pass after the other: each pass adds its boxes to the drawing of the pass before it.
    (1 to maxDepth).foldLeft(Future.successful(svg)): (drawn, d) =>
      drawn.flatMap(withDepth(draw, graph, depths, d, _, images))

  /** Add the boxes of the groups of the depth `d` to `drawn`. */
  private def withDepth(
      draw:   GraphvizRenderer.DrawText,
      graph:  ViewerGraph,
      depths: Map[GroupId, Int],
      d:      Int,
      drawn:  SvgWithPositions,
      images: LocalImages
  ): Future[SvgWithPositions] =
    val above    = depths.collect { case (g, k) if k < d => g }.toSet
    val elements = graph.elements
    val nodes = elements.nodes.map: (id, node) =>
      drawn.nodePositions.get(id.value) match
        case Some(p) => id -> node.modifyAttrs.using(_ ++ Attributes.of("pos" -> FreeLayout.posValue(LayoutPoint(p.x, p.y))))
        case None    => id -> node
    val pass = graph.copy(elements =
      elements.copy(
        nodes = nodes,
        arrows = Map.empty,
        arrowMemberships = Map.empty,
        // A member of a group above the depth `d` goes to the top graph. The parent of a group above the depth `d`
        // is also above it, so that group is a member of no group here.
        memberships = elements.memberships.filter((_, p) => !above.contains(p)),
        groups = elements.groups.filter((g, _) => !above.contains(g))
      )
    )
    val text = DotText(DotPrinter.graphToText(pass, omitInternal = false))
    // A pass that fails adds no box. A superseded pass stops the drawing (see LayoutConsumer).
    val passed: Try[SvgWithPositions] => Try[SvgWithPositions] =
      case Failure(e: LayoutService.Superseded) => Failure(e)
      case Failure(_)                           => Success(drawn)
      case Success(result)                      => Try(withBoxesOf(result, drawn))
    draw(text, images.table).transform(passed)(using Graphviz.sameTask)

  /** `drawn` with the boxes of the pass `result` that it does not have. */
  private def withBoxesOf(result: SvgWithPositions, drawn: SvgWithPositions): SvgWithPositions =
    val shift =
      drawn.nodePositions.iterator
        .flatMap((name, p) => result.nodePositions.get(name).map(q => Vec(p.x - q.x, p.y - q.y)))
        .nextOption()
    (shift, Option(drawn.svg.ref.querySelector(":scope > g.graph"))) match
      case (Some(delta), Some(main)) =>
        val have  = main.querySelectorAll(":scope > g.cluster").toSeq.collect { case e: dom.Element => e.id }.toSet
        // An empty group draws no box (see ClusterLabelRoom). Its box in the pass has no size, at the corner.
        def isEmpty(e: dom.Element) =
          Option(e.querySelector("title")).flatMap(t => result.groupLabels.get(t.textContent)).exists(_.empty)
        val boxes = result.svg.ref.querySelectorAll("g.graph > g.cluster").toSeq.collect { case e: dom.Element => e }
          .filterNot(e => have.contains(e.id) || isEmpty(e))
        // The copies go after the last box, or else after the sheet (also in the link of the graph).
        val anchor = main.querySelectorAll(":scope > g.cluster").toSeq.lastOption.orElse(Graphviz.sheetBlockOf(main))
        var after  = anchor.orNull
        boxes.foreach: box =>
          val copy = main.ownerDocument.importNode(box, true).asInstanceOf[dom.Element]
          // The frame of an SVG has its y axis down: a move up in the layout is a move down in the numbers.
          shiftAll(copy, Vec(delta.x, -delta.y))
          main.insertBefore(copy, if after == null then main.firstChild else after.nextSibling)
          after = copy
        val names = boxes.flatMap(e => Option(e.querySelector("title")).map(_.textContent)).toSet
        val labels = result.groupLabels.collect:
          case (name, label) if names.contains(name) =>
            name -> label.moved(delta.x, delta.y).copy(children = drawn.groupLabels.get(name).fold(label.children)(_.children))
        drawn.copy(groupLabels = drawn.groupLabels ++ labels)
      case _ => drawn

  /** Move each shape and each text of `e` by `d`, in the frame of the SVG. */
  private def shiftAll(e: dom.Element, d: Vec): Unit =
    def move(p: Vec) = p + d
    def num(el: dom.Element, name: String) = Option(el.getAttribute(name)).flatMap(_.trim.toDoubleOption)
    def shiftAttr(el: dom.Element, name: String, by: Double): Unit =
      num(el, name).foreach(v => el.setAttribute(name, BendRender.fmt(v + by)))
    (e +: e.querySelectorAll("*").toSeq.collect { case c: dom.Element => c }).foreach: el =>
      el.tagName.toLowerCase match
        case "polygon" | "polyline" =>
          Option(el.getAttribute("points")).foreach: pts =>
            el.setAttribute("points", BendRender.pointsOf(pts).map(move).map(p => s"${BendRender.fmt(p.x)},${BendRender.fmt(p.y)}").mkString(" "))
        case "path" =>
          Option(el.getAttribute("d")).foreach(path => el.setAttribute("d", BendRender.mapPathPoints(path, move)))
        case "ellipse" | "circle" =>
          shiftAttr(el, "cx", d.x)
          shiftAttr(el, "cy", d.y)
        case "text" | "image" | "rect" =>
          shiftAttr(el, "x", d.x)
          shiftAttr(el, "y", d.y)
        case _ => ()

end NestedGroupBoxes
