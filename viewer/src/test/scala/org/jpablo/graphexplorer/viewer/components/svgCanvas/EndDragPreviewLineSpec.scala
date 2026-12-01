package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.selection.{
  EdgeElement,
  GraphvizSelectionStrategy,
  MermaidSelectionStrategy
}
import org.jpablo.graphexplorer.viewer.formats.svg.PreviewBox
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.DropSpot
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction.MoveArrowEndpointAction
import org.jpablo.graphexplorer.viewer.utils.{ClientPoint, MouseActionRect}
import org.scalajs.dom

/** The preview line of an arrow end drag has the same look in a Mermaid drawing and in a Graphviz drawing.
  *
  * A Mermaid edge is a `path` with classes (`transition`, `edge-thickness-normal`, ...), and the Mermaid `<style>`
  * gives these classes a `stroke-width` of 1px. The dragged Mermaid edge is the path itself, thus during the drag it
  * also has the classes `selected` and `end-drag-origin` (the original arrow fades). The preview line is a copy of the
  * edge path, but the classes of the edge must not change its look: else the line is 1px wide and faded.
  */
class EndDragPreviewLineSpec extends FunSuite:

  private val SvgNS = "http://www.w3.org/2000/svg"

  /** A page with one svg: a Mermaid edge, a Graphviz edge, and a `<style>` like the Mermaid style and the app sheet. */
  private def fixture(): (dom.svg.G, dom.svg.Path, dom.svg.G) =
    val svg = dom.document.createElementNS(SvgNS, "svg").asInstanceOf[dom.svg.SVG]
    svg.setAttribute("width", "400")
    svg.setAttribute("height", "400")
    val style = dom.document.createElementNS(SvgNS, "style")
    style.textContent =
      """.edge-thickness-normal { stroke-width: 1px; }
        |.transition { stroke-width: 1; fill: none; }
        |.end-drag-origin { opacity: 0.3; }
        |""".stripMargin
    svg.appendChild(style)
    val root = dom.document.createElementNS(SvgNS, "g").asInstanceOf[dom.svg.G]
    root.setAttribute("class", "gx-canvas-root")
    svg.appendChild(root)

    val mermaidEdge = dom.document.createElementNS(SvgNS, "path").asInstanceOf[dom.svg.Path]
    mermaidEdge.setAttribute("id", "L_A_B_0")
    mermaidEdge.setAttribute("d", "M10,10L20,20C30,30,40,40,50,50L60,60")
    // The classes of a dragged Mermaid edge: its own classes, the selection, and the fade of the drag.
    mermaidEdge.setAttribute("class", "edge-thickness-normal edge-pattern-solid transition selected end-drag-origin")
    root.appendChild(mermaidEdge)

    val graphvizEdge = dom.document.createElementNS(SvgNS, "g").asInstanceOf[dom.svg.G]
    graphvizEdge.setAttribute("class", "edge")
    val gvPath = dom.document.createElementNS(SvgNS, "path")
    gvPath.setAttribute("d", "M10,10C20,20 40,40 60,60")
    gvPath.setAttribute("fill", "none")
    graphvizEdge.appendChild(gvPath)
    root.appendChild(graphvizEdge)

    dom.document.body.appendChild(svg)
    (root, mermaidEdge, graphvizEdge)

  private def cleanup(root: dom.svg.G): Unit = root.ownerSVGElement.remove()

  private def drag(originator: EdgeElement): MoveArrowEndpointAction =
    MoveArrowEndpointAction(
      MouseActionRect(start = ClientPoint(60, 60), end = ClientPoint(200, 120), shift = false),
      originator,
      ArrowEndpoint.target
    )

  /** The preview line of a drag, in the page. */
  private def previewLine(root: dom.svg.G, action: MoveArrowEndpointAction): dom.svg.Path =
    val group = ArrowBetweenPointerAndEndpoint(action, root, snap = None).ref
    root.appendChild(group)
    group.querySelector("#dragging-arrow-line").asInstanceOf[dom.svg.Path]

  private def width(p: dom.Element): Double =
    dom.window.getComputedStyle(p).getPropertyValue("stroke-width").stripSuffix("px").toDouble

  private def opacity(p: dom.Element): Double =
    dom.window.getComputedStyle(p).getPropertyValue("opacity").toDouble

  test("the preview line of a Mermaid edge does not keep the classes of the edge"):
    val (root, mermaidEdge, _) = fixture()
    try
      val line    = previewLine(root, drag(EdgeElement(mermaidEdge, MermaidSelectionStrategy)))
      val classes = Option(line.getAttribute("class")).getOrElse("").split("\\s+").filter(_.nonEmpty).toSet
      val kept    = classes.intersect(Set("edge-thickness-normal", "edge-pattern-solid", "transition", "selected", "end-drag-origin"))
      assert(kept.isEmpty, s"the preview line keeps the classes $kept of the edge")
    finally cleanup(root)

  test("the preview line of a Mermaid edge is as wide as the preview line of a Graphviz edge"):
    val (root, mermaidEdge, graphvizEdge) = fixture()
    try
      val gv = width(previewLine(root, drag(EdgeElement(graphvizEdge, GraphvizSelectionStrategy))))
      val mm = width(previewLine(root, drag(EdgeElement(mermaidEdge, MermaidSelectionStrategy))))
      assert(gv > 1.5, s"the Graphviz preview line is $gv wide")
      assertEqualsDouble(mm, gv, 1e-6, "the Mermaid preview line has a different width")
    finally cleanup(root)

  test("the preview line of a Mermaid edge does not fade with the original arrow"):
    val (root, mermaidEdge, _) = fixture()
    try
      val line = previewLine(root, drag(EdgeElement(mermaidEdge, MermaidSelectionStrategy)))
      assertEqualsDouble(opacity(line), 1.0, 1e-6, "the preview line fades")
      assertEqualsDouble(opacity(mermaidEdge), 0.3, 1e-6, "the original arrow does not fade")
    finally cleanup(root)

  // --- the fade of the original arrow --------------------------------------------------------------------------------

  /** A Mermaid drawing with one edge: the halo (a sibling path before the edge), the edge path, and its label in a
    * separate `g.edgeLabel` (Mermaid finds the label by `data-id`).
    */
  private def mermaidEdgeWithParts(): (dom.svg.G, dom.svg.Path, dom.Element, dom.Element) =
    val svg = dom.document.createElementNS(SvgNS, "svg").asInstanceOf[dom.svg.SVG]
    val root = dom.document.createElementNS(SvgNS, "g").asInstanceOf[dom.svg.G]
    svg.appendChild(root)
    val paths = dom.document.createElementNS(SvgNS, "g")
    paths.setAttribute("class", "edgePaths")
    root.appendChild(paths)
    val halo = dom.document.createElementNS(SvgNS, "path")
    halo.setAttribute("class", "edge-thickness-normal transition edge-hit-area gx-casing-on")
    halo.setAttribute("d", "M10,10L60,60")
    paths.appendChild(halo)
    val edge = dom.document.createElementNS(SvgNS, "path").asInstanceOf[dom.svg.Path]
    edge.setAttribute("id", "L_A_B_0")
    edge.setAttribute("class", "edge-thickness-normal transition selected")
    edge.setAttribute("d", "M10,10L60,60")
    paths.appendChild(edge)
    val labels = dom.document.createElementNS(SvgNS, "g")
    labels.setAttribute("class", "edgeLabels")
    root.appendChild(labels)
    val labelGroup = dom.document.createElementNS(SvgNS, "g")
    labelGroup.setAttribute("class", "edgeLabel selected")
    labels.appendChild(labelGroup)
    val inner = dom.document.createElementNS(SvgNS, "g")
    inner.setAttribute("class", "label")
    inner.setAttribute("data-id", "L_A_B_0")
    labelGroup.appendChild(inner)
    dom.document.body.appendChild(svg)
    (root, edge, halo, labelGroup)

  private def faded(e: dom.Element): Boolean = e.classList.contains(EndDragOriginClass)

  test("a Graphviz drag fades the edge group, and the group holds the halo and the label"):
    val (root, _, graphvizEdge) = fixture()
    try
      EndDragFade.mark(EdgeElement(graphvizEdge, GraphvizSelectionStrategy))
      assert(faded(graphvizEdge))
      EndDragFade.clear(root)
      assert(!faded(graphvizEdge))
    finally cleanup(root)

  test("a Mermaid drag fades the edge path, its halo (the selection band), and its label"):
    val (root, edge, halo, label) = mermaidEdgeWithParts()
    try
      EndDragFade.mark(EdgeElement(edge, MermaidSelectionStrategy))
      assert(faded(edge), "the edge path does not fade")
      assert(faded(halo), "the halo of the edge (the selection band) does not fade")
      assert(faded(label), "the label of the edge does not fade")
    finally cleanup(root)

  test("the end of a Mermaid drag removes each fade"):
    val (root, edge, halo, label) = mermaidEdgeWithParts()
    try
      EndDragFade.mark(EdgeElement(edge, MermaidSelectionStrategy))
      EndDragFade.clear(root.ownerSVGElement)
      assert(!faded(edge) && !faded(halo) && !faded(label))
    finally cleanup(root)

  test("a Mermaid drag does not fade the parts of another edge"):
    val (root, edge, _, _) = mermaidEdgeWithParts()
    try
      // A second edge with its own halo, after the first edge.
      val paths     = edge.parentNode
      val otherHalo = dom.document.createElementNS(SvgNS, "path")
      otherHalo.setAttribute("class", "edge-hit-area")
      paths.appendChild(otherHalo)
      val other = dom.document.createElementNS(SvgNS, "path")
      other.setAttribute("id", "L_B_C_0")
      paths.appendChild(other)
      EndDragFade.mark(EdgeElement(edge, MermaidSelectionStrategy))
      assert(!faded(otherHalo) && !faded(other), "the parts of another edge fade")
    finally cleanup(root)

  // --- the box of a drop target --------------------------------------------------------------------------------------

  /** A canvas root with one node group `B`. The group has the transform `transform` (Mermaid places each node with a
    * `translate`, Graphviz uses none), and holds a rect at `x, y` of size 40×20 in its own frame.
    */
  private def nodeIn(transform: Option[String], x: Double, y: Double): (dom.svg.G, NodeId) =
    val svg  = dom.document.createElementNS(SvgNS, "svg").asInstanceOf[dom.svg.SVG]
    svg.setAttribute("width", "400")
    svg.setAttribute("height", "400")
    val root = dom.document.createElementNS(SvgNS, "g").asInstanceOf[dom.svg.G]
    svg.appendChild(root)
    val id   = NodeId("B")
    val node = dom.document.createElementNS(SvgNS, "g")
    node.setAttribute("class", "node")
    node.setAttribute("id", id.toSvg)
    transform.foreach(node.setAttribute("transform", _))
    val rect = dom.document.createElementNS(SvgNS, "rect")
    rect.setAttribute("x", x.toString)
    rect.setAttribute("y", y.toString)
    rect.setAttribute("width", "40")
    rect.setAttribute("height", "20")
    node.appendChild(rect)
    root.appendChild(node)
    dom.document.body.appendChild(svg)
    (root, id)

  private def assertBox(obtained: Option[PreviewBox], expected: PreviewBox)(using munit.Location): Unit =
    val b = obtained.getOrElse(fail("no drop box"))
    val near = Seq(b.left - expected.left, b.top - expected.top, b.right - expected.right, b.bottom - expected.bottom)
    assert(near.forall(d => math.abs(d) < 1e-6), s"the drop box is $b, not $expected")

  test("the drop box of a node with no transform is the box of the node in the canvas frame"):
    val (root, id) = nodeIn(None, 10, 10)
    try assertBox(RecordCellOverlay.dropBox(root, GraphvizSelectionStrategy, id, DropSpot.none), PreviewBox(10, 10, 50, 30))
    finally cleanup(root)

  test("the drop box of a node with a translate (a Mermaid node) is in the canvas frame, not in the frame of the node"):
    val (root, id) = nodeIn(Some("translate(100,50)"), -20, -10)
    try assertBox(RecordCellOverlay.dropBox(root, GraphvizSelectionStrategy, id, DropSpot.none), PreviewBox(80, 40, 120, 60))
    finally cleanup(root)
