package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.{FakeDesktopShell, LoggedChecks}
import org.jpablo.graphexplorer.viewer.components.selection.{GraphvizSelectionStrategy, MermaidSelectionStrategy, SelectableElement}
import org.jpablo.graphexplorer.viewer.domUtils.elementsFromPoint
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, NodeId}
import org.jpablo.graphexplorer.viewer.state.DiagramSelectionOps.pressedElement
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, ClientPoint, MouseActionRect, Platform, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** A press on a small node selects the node, and not an arrow near it.
  *
  * Bug: each arrow has an invisible band of 14 screen px for the hit test (`SelectableElement.hitHaloStyle`), at each
  * zoom. The band of an arrow paints after the nodes that come before it in the svg. In a view of a whole big diagram a
  * node is 10 to 20 px high, so the band covers a large part of it. A press there selected the arrow. Found on
  * 2027-01-02.
  *
  * The rule is in `DiagramSelectionOps.pressedElement`: a halo is a near miss, and not a hit.
  */
class SmallNodePickSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SmallNodePickSpec"
  def canvasDiagramId = "small-node-pick"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")

  private val dot = "digraph { rankdir=LR; node [shape=box]; a -> b }"

  /** The canvas with the styles of the app, at a zoom that makes the node `a` about 12 px high. */
  private def withSmallNodes(source: String)(body: TestCanvas => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands")):
      withCanvas(source, a): canvas =>
        shrink(canvas, shapeBox(canvas, a).height)(body)

  /** Zoom out until `height`, the height of a node, is at most 12 px. Then run `body`. */
  private def shrink(canvas: TestCanvas, height: => Double)(body: TestCanvas => Future[Unit]): Future[Unit] =
    canvas.box.id = "top-level"
    def loop(left: Int): Future[Unit] =
      if height <= 12 || left == 0 then Future.unit
      else
        canvas.state.zoomOut()
        Waits.after(0).flatMap(_ => loop(left - 1))
    Waits.after(50).flatMap(_ => loop(60)).flatMap(_ => Waits.after(50)).flatMap: _ =>
      check(height > 6 && height <= 12, s"precondition: the node is $height px high")
      body(canvas)

  /** The client box of the shape of the node `id`. */
  private def shapeBox(canvas: TestCanvas, id: NodeId): dom.DOMRect =
    canvas.nodeGroup(id).get.querySelector("polygon, ellipse, path").getBoundingClientRect()

  private def mouse(kind: String, x: Double, y: Double, buttons: Int): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  /** A click as the browser does it: the press goes to the top element at the point. */
  private def click(x: Double, y: Double): Unit =
    val target = dom.document.elementFromPoint(x, y)
    target.dispatchEvent(mouse("mousedown", x, y, buttons = 1))
    target.dispatchEvent(mouse("mouseup", x, y, buttons = 0))

  private def isHalo(e: dom.Element): Boolean = e.classList.contains(SelectableElement.hitAreaClass)

  /** True when an element of a node is at the point, under any other element. */
  private def isOverNode(x: Double, y: Double): Boolean =
    dom.document.elementsFromPoint(x, y).exists(_.closest("g.node") != null)

  /** A point in the node `a`, 2 px from the side where the arrow starts. The band of the arrow covers it. */
  private def coveredPoint(canvas: TestCanvas): (Double, Double) =
    val box    = shapeBox(canvas, a)
    val (x, y) = (box.right - 2, box.top + box.height / 2)
    check(isHalo(dom.document.elementFromPoint(x, y)), "precondition: the band of the arrow does not cover this point")
    (x, y)

  private def expectSelected(canvas: TestCanvas, what: String)(expected: PartialFunction[Seq[ElementId], Unit]): Unit =
    val ids = canvas.state.selection.now().ids.toSeq
    check(expected.isDefinedAt(ids), s"$what selected $ids")

  test("a click in a small node, near the arrow that leaves it, selects the node"):
    withSmallNodes(dot): canvas =>
      val box = shapeBox(canvas, a)
      // Inside the node, 2 px from the side where the arrow starts.
      val (x, y) = (box.right - 2, box.top + box.height / 2)
      check(isHalo(dom.document.elementFromPoint(x, y)), "precondition: the band of the arrow does not cover this point")
      click(x, y)
      Waits.after(50).map: _ =>
        val ids = canvas.state.selection.now().ids
        check(ids.toSeq.map(_.toSvg) == Seq(a.toSvg), s"the click selected $ids, and not the node a")

  test("a click near a thin arrow, away from the nodes, selects the arrow"):
    withSmallNodes(dot): canvas =>
      val (left, right) = (shapeBox(canvas, a), shapeBox(canvas, b))
      val (x, y)        = ((left.right + right.left) / 2, left.top + left.height / 2 + 4)
      check(isHalo(dom.document.elementFromPoint(x, y)), "precondition: the band of the arrow does not cover this point")
      click(x, y)
      Waits.after(50).map: _ =>
        val ids     = canvas.state.selection.now().ids
        val isArrow = ids.toSeq match
          case Seq(_: ArrowId) => true
          case _               => false
        check(isArrow, s"the click selected $ids, and not the arrow")

  test("a click 2 px outside a small node selects the node, and a click 6 px outside it selects the arrow"):
    withSmallNodes(dot): canvas =>
      val box = shapeBox(canvas, a)
      // Below the painted line of the arrow, and in its band.
      val y = box.top + box.height / 2 + 4
      for dx <- Seq(2, 6) do
        check(isHalo(dom.document.elementFromPoint(box.right + dx, y)), s"precondition: the band does not cover the point at $dx px")
        check(!isOverNode(box.right + dx, y), s"precondition: the point at $dx px is on a node")
      click(box.right + 2, y)
      Waits.after(50).flatMap: _ =>
        expectSelected(canvas, "the click at 2 px from the node a") { case Seq(`a`) => }
        canvas.state.selection.clear()
        Waits.after(400).flatMap: _ =>
          click(box.right + 6, y)
          Waits.after(50).map: _ =>
            expectSelected(canvas, "the click at 6 px from the node a") { case Seq(_: ArrowId) => }

  test("a click on the painted line of an arrow over a node selects the arrow, and a click next to the line selects the node"):
    val c = NodeId("c")
    // Graphviz writes an arrow after its two nodes. The node c comes first, so the arrow paints on top of it.
    val crossed =
      """digraph {
        |  layout=neato; node [shape=box]; edge [penwidth=8]
        |  c [pos="2,0!"]; a [pos="0,0!"]; b [pos="4,0!"]
        |  a -> b
        |}""".stripMargin
    withSmallNodes(crossed): canvas =>
      val box    = shapeBox(canvas, c)
      val (x, y) = (box.left + box.width / 4, box.top + box.height / 2)
      val line   = dom.document.elementFromPoint(x, y)
      check(!isHalo(line) && line.closest("g.edge") != null, s"precondition: the line is not at the point: ${line.outerHTML}")
      check(isOverNode(x, y), "precondition: the line is not over the node c")
      check(isHalo(dom.document.elementFromPoint(x, y + 4)), "precondition: the band does not cover the point next to the line")
      check(isOverNode(x, y + 4), "precondition: the point next to the line is not on the node c")
      click(x, y)
      Waits.after(50).flatMap: _ =>
        expectSelected(canvas, "the click on the painted line") { case Seq(_: ArrowId) => }
        canvas.state.selection.clear()
        Waits.after(400).flatMap: _ =>
          click(x, y + 4)
          Waits.after(50).map: _ =>
            expectSelected(canvas, "the click next to the painted line") { case Seq(`c`) => }

  test("a click near a thin arrow in a filled group box selects the arrow"):
    val grouped =
      "digraph { rankdir=LR; node [shape=box]; subgraph cluster_g { style=filled; fillcolor=lightyellow; a -> b } }"
    withSmallNodes(grouped): canvas =>
      val (left, right) = (shapeBox(canvas, a), shapeBox(canvas, b))
      val (x, y)        = ((left.right + right.left) / 2, left.top + left.height / 2 + 4)
      check(isHalo(dom.document.elementFromPoint(x, y)), "precondition: the band of the arrow does not cover this point")
      val inGroup = dom.document.elementsFromPoint(x, y).exists(_.closest("g.cluster") != null)
      check(inGroup, "precondition: the fill of the group is not under the band")
      click(x, y)
      Waits.after(50).map(_ => expectSelected(canvas, "the click near the arrow") { case Seq(_: ArrowId) => })

  test("a drag that starts on the covered part of a small node is a press on the node, and not a selection rectangle"):
    withSmallNodes(dot): canvas =>
      val (x, y) = coveredPoint(canvas)
      val end    = shapeBox(canvas, b).right + 5
      dom.document.elementFromPoint(x, y).dispatchEvent(mouse("mousedown", x, y, buttons = 1))
      val pressed = canvas.state.mouseAction.now() match
        case press: MouseAction.MoveNodesAction => press.pressed == a
        case _                                  => false
      check(pressed, s"the press is not a press on the node a: ${canvas.state.mouseAction.now()}")
      for i <- 1 to 4 do canvas.svg.dispatchEvent(mouse("mousemove", x + (end - x) * i / 4, y + i * 2, buttons = 1))
      val isRectangle = canvas.state.mouseAction.now() match
        case _: MouseAction.ExtendSelectionAction => true
        case _                                    => false
      check(!isRectangle, "the drag draws a selection rectangle")
      canvas.svg.dispatchEvent(mouse("mouseup", end, y + 8, buttons = 0))
      // A selection rectangle to this point selects the node b too.
      Waits.after(50).map(_ => expectSelected(canvas, "the drag from the node a") { case Seq(`a`) => })

  test("a double-click on the covered part of a small node edits the label of the node"):
    withSmallNodes(dot): canvas =>
      val (x, y) = coveredPoint(canvas)
      click(x, y)
      click(x, y)
      val editing = canvas.state.editingElementV.now()
      canvas.state.selection.clearEditing()
      check(editing == Some(a), s"the double-click edits $editing, and not the node a")
      Future.unit

  test("an empty selection rectangle on the covered part of a small node selects the node, as the press does"):
    withSmallNodes(dot): canvas =>
      val (x, y) = coveredPoint(canvas)
      val at     = ClientPoint(x, y)
      canvas.state.onExtendSelectionAction(Nil)(MouseAction.ExtendSelectionAction(MouseActionRect(at, at, shift = false)))
      expectSelected(canvas, "the empty rectangle") { case Seq(`a`) => }
      Future.unit

  test("a command-click on the covered part of a small node opens the link of the node"):
    val nodeLink = "https://example.com/node"
    val linked =
      s"""digraph { rankdir=LR; node [shape=box]; a [URL="$nodeLink"]; a -> b [URL="https://example.com/arrow"] }"""
    withSmallNodes(linked): canvas =>
      val (x, y) = coveredPoint(canvas)
      val init = new dom.MouseEventInit {}
      init.clientX = x
      init.clientY = y
      init.bubbles = true
      init.cancelable = true
      init.metaKey = Platform.isMac
      init.ctrlKey = !Platform.isMac
      val ev    = dom.MouseEvent("click", init)
      val shell = FakeDesktopShell()
      shell.install()
      try dom.document.elementFromPoint(x, y).dispatchEvent(ev)
      finally shell.uninstall()
      val opened = shell.calls.toVector.collect { case ("open_external", args) => args.url.asInstanceOf[String] }
      check(ev.defaultPrevented, "the browser follows the link of the arrow")
      check(opened == Vector(nodeLink), s"the command-click opened $opened, and not the link of the node")
      Future.unit

  test("in a Mermaid flowchart, a click in a small node or 2 px outside it selects the node"):
    def shape(canvas: TestCanvas, id: NodeId): Option[dom.Element] =
      canvas.svg
        .querySelectorAll(MermaidSelectionStrategy.nodeSelector)
        .toSeq
        .find(e => MermaidSelectionStrategy.extractNodeId(e) == id)
        .flatMap(e => Option(e.querySelector("rect")))
    AppStyles.withTheme(Some("islands")):
      withCanvasWhen("flowchart LR\n  a --> b\n", "the Mermaid drawing shows the node b")(shape(_, b).isDefined): canvas =>
        def box = shape(canvas, a).get.getBoundingClientRect()
        shrink(canvas, box.height): _ =>
          val (x, y) = (box.right, box.top + box.height / 2)
          val at     = (x + 2, y + 4)
          check(isHalo(dom.document.elementFromPoint(at._1, at._2)), "precondition: the band does not cover the point at 2 px")
          check(!isOverNode(at._1, at._2), "precondition: the point at 2 px is on a node")
          click(at._1, at._2)
          Waits.after(50).flatMap: _ =>
            expectSelected(canvas, "the click at 2 px from the node a") { case Seq(`a`) => }
            canvas.state.selection.clear()
            Waits.after(400).flatMap: _ =>
              click(x - 2, y)
              Waits.after(50).map(_ => expectSelected(canvas, "the click in the node a") { case Seq(`a`) => })

  // ---------------------------------------------------------------------------
  // The decision, with lists of elements and no layout.
  // ---------------------------------------------------------------------------

  /** The svg with `content`, out of the document. */
  private def drawing(content: String): dom.Element =
    val root = dom.document.createElementNS("http://www.w3.org/2000/svg", "svg")
    root.innerHTML = content
    root

  private val origin = ClientPoint(100, 100)

  /** A hit test that gives `here` at the point of the press, and `around` at each other point. */
  private def hits(here: dom.Element*)(around: dom.Element*): ClientPoint => js.Array[dom.Element] =
    p => if p.x == origin.x && p.y == origin.y then js.Array(here*) else js.Array(around*)

  private val halo = SelectableElement.hitAreaClass

  private val parts = drawing(
    s"""<g class="cluster"><path id="group"/></g>
       |<g class="node"><path id="node"/></g>
       |<g class="edge"><path id="halo1" class="$halo"/><path id="line1"/></g>
       |<g class="edge"><path id="halo2" class="$halo"/><path id="line2"/></g>
       |<g class="${SelectableElement.exitGhostClass}"><g class="node"><path id="ghostNode"/></g></g>
       |<g class="${SelectableElement.exitGhostClass}"><g class="edge"><path id="ghostLine"/></g></g>""".stripMargin
  )

  private def part(id: String): dom.Element = parts.querySelector(s"[id=$id]")

  private def expectPressed(what: String, hitsAt: ClientPoint => js.Array[dom.Element], expected: String): Unit =
    val winner = pressedElement(hitsAt(origin).head, origin, GraphvizSelectionStrategy, hitsAt)
    check(winner.id == expected, s"$what: the press is on ${winner.id}, and not on $expected")

  test("the painted line of an arrow under the halo of a different arrow keeps the press, and the node below it does not get it"):
    expectPressed("halo, line, node", hits(part("halo2"), part("line1"), part("node"))(part("node")), "line1")

  test("the painted line of an arrow over a near node hides the node"):
    expectPressed("a near line over a near node", hits(part("halo2"))(part("line1"), part("node")), "halo2")
    expectPressed("a near halo over a near node", hits(part("halo2"))(part("halo1"), part("node")), "node")

  test("an exit ghost of a layout transition never wins"):
    expectPressed("a ghost node under the halo", hits(part("halo2"), part("ghostNode"))(part("ghostNode")), "halo2")
    expectPressed("a ghost line over a node", hits(part("halo2"), part("ghostLine"), part("node"))(), "node")

  test("a press that is not on a halo does no more hit tests"):
    for id <- Seq("node", "line1", "group") do
      val winner = pressedElement(part(id), origin, GraphvizSelectionStrategy, _ => throw AssertionError("a hit test ran"))
      check(winner eq part(id), s"a press on $id gives ${winner.id}")

  test("the rect over the label of a Mermaid arrow is not a halo, and the HTML label of a Mermaid node gives an svg element"):
    val mermaid = drawing(
      s"""<path id="link" class="flowchart-link $halo"/>
         |<rect id="label" class="${SelectableElement.edgeLabelHitClass} $halo"/>
         |<g id="box" class="node"><foreignObject><div xmlns="http://www.w3.org/1999/xhtml" id="text">a</div></foreignObject></g>""".stripMargin
    )
    def at(id: String)                    = mermaid.querySelector(s"[id=$id]")
    def winner(elements: dom.Element*)    = pressedElement(elements.head, origin, MermaidSelectionStrategy, hits(elements*)()).id
    check(winner(at("label"), at("text")) == "label", s"a press on the label of an arrow gives ${winner(at("label"), at("text"))}")
    check(winner(at("link"), at("text")) == "box", s"a press on a halo over the text of a node gives ${winner(at("link"), at("text"))}")
