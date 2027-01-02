package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.svg
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.RenderState
import org.jpablo.graphexplorer.viewer.backends.graphviz.SvgWithPositions
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, RightPanelSection}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The hint on a canvas that shows no element (`EmptyCanvas`).
  *
  * The rules:
  *   - A diagram with no node shows how to start. A diagram whose nodes are all hidden shows how to get them back.
  *   - A source with an error, and a diagram that shows a node, have no hint.
  *   - A correct source whose render gives no drawing shows the cause (see also `FailedRenderSpec`).
  *   - The hint takes no pointer events, so that a drop and a pan work under it. Its buttons do.
  *   - The text shows on the paper of the canvas, also in a dark theme with light paper.
  */
class EmptyCanvasSpec extends FunSuite, TestHelpers, LoggedChecks, CanvasFixture:

  def checkPrefix     = "EmptyCanvasSpec"
  def canvasDiagramId = "empty-canvas"

  override def munitFixtures = List(mockStorageFixture())

  private def hint(canvas: TestCanvas): Option[dom.html.Element] =
    Option(canvas.box.querySelector("#canvas-empty")).collect { case e: dom.html.Element => e }

  private def title(canvas: TestCanvas): String =
    hint(canvas).map(_.querySelector(".gx-empty-title").textContent).getOrElse("")

  private def steps(canvas: TestCanvas): Seq[dom.html.Element] =
    hint(canvas).toSeq.flatMap(_.querySelectorAll(".gx-empty-step").toSeq).collect { case e: dom.html.Element => e }

  private def step(canvas: TestCanvas, label: String): dom.html.Element =
    steps(canvas).find(_.textContent.contains(label)).getOrElse(throw AssertionError(s"[$checkPrefix] no step '$label'"))

  private def settled(what: String)(condition: => Boolean): Future[Unit] =
    Waits.settle(condition, timeoutMs = 5000).map(_ => check(condition, what))

  private def withEmptyDiagram(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvasWhen("digraph G {}", "the canvas shows the hint")(hint(_).isDefined)(body)

  test("an empty diagram shows how to start, and a first node removes the hint"):
    withEmptyDiagram: canvas =>
      check(title(canvas) == "This diagram is empty", s"the title is '${title(canvas)}'")
      check(step(canvas, "Add a node").textContent.contains("N"), "the step Add a node does not show its key")
      canvas.state.sourceText.set("digraph G { a }")
      for
        _ <- settled("the hint stays after the first node")(hint(canvas).isEmpty)
        _ = canvas.state.sourceText.set("digraph G {}")
        _ <- settled("the hint does not come back")(title(canvas) == "This diagram is empty")
      yield ()

  test("Write the source opens the source panel"):
    withEmptyDiagram: canvas =>
      canvas.state.rightPanelActiveSection.set(RightPanelSection.none)
      step(canvas, "Write the source").click()
      check(canvas.state.rightPanelActiveSection.now() == RightPanelSection.sources, "the source panel is not open")
      Future.unit

  test("a diagram whose nodes are all hidden shows how to get them back"):
    withCanvasWhen("digraph G { a -> b }", "the canvas shows two nodes")(_.box.querySelectorAll("g.node").length == 2): canvas =>
      check(hint(canvas).isEmpty, "a diagram with nodes has a hint")
      canvas.state.hideAllNodes()
      for
        _ <- settled("no hint for hidden nodes")(title(canvas) == "All the elements are hidden")
        _ = step(canvas, "Show all the elements").click()
        _ <- settled("the nodes do not come back")(hint(canvas).isEmpty && canvas.box.querySelectorAll("g.node").length == 2)
      yield ()

  test("a source with an error has no hint"):
    withEmptyDiagram: canvas =>
      canvas.state.sourceText.set("digraph G { a -> ")
      settled("a source with an error shows the hint")(hint(canvas).isEmpty)

  test("the hint takes no pointer events, and its buttons do"):
    AppStyles.withTheme(Some("islands")):
      withEmptyDiagram: canvas =>
        def events(e: dom.Element) = dom.window.getComputedStyle(e).getPropertyValue("pointer-events")
        check(hint(canvas).exists(events(_) == "none"), "the hint takes pointer events")
        steps(canvas).foreach(s => check(events(s) == "auto", s"the step '${s.textContent}' takes no pointer events"))
        Future.unit

  // Found in the pictures of the themes: the text of `workbench` is light, and its canvas is light paper.
  test("the text of the hint shows on the paper of the workbench theme"):
    AppStyles.withTheme(Some("workbench")):
      withEmptyDiagram: canvas =>
        val text = hint(canvas).map(e => dom.window.getComputedStyle(e.querySelector(".gx-empty-title")).color).getOrElse("")
        check(text == "rgb(43, 42, 38)", s"the color of the title is $text")
        Future.unit

  // ---- The decisions of CanvasGap ----

  private val noNodes    = ViewerGraph.minimalWithDirected
  private val graph      = noNodes.addNodeWithId(NodeId("a"))
  private val nothing    = ElementIds()
  private val renderOnly = DiagramLoadStatus.RenderOnly("a sequence diagram")
  private val failed     = RenderState.NoDrawing(Some("the cause"))
  private val didNotDraw = Some(CanvasGap.NoDrawing(Some("the cause")))
  private val pending    = RenderState.Pending(None)
  private def drawn      = SvgWithPositions(svg.svg(), edgePositions = Map.empty)

  test("a render with no drawing is a gap, for a graph and for a kind with no graph"):
    same(CanvasGap.of(DiagramLoadStatus.Ready, graph, nothing, failed), didNotDraw)
    same(CanvasGap.of(renderOnly, noNodes, nothing, failed), didNotDraw)
    same(
      CanvasGap.of(DiagramLoadStatus.Ready, graph, nothing, RenderState.NoDrawing(None)),
      Some(CanvasGap.NoDrawing(None))
    )

  test("a diagram with no node, or with hidden nodes only, keeps its own hint after a render with no drawing"):
    same(CanvasGap.of(DiagramLoadStatus.Ready, noNodes, nothing, failed), Some(CanvasGap.NoNodes))
    same(CanvasGap.of(DiagramLoadStatus.Ready, graph, ElementIds(graph.nodeIds), failed), Some(CanvasGap.AllHidden))

  test("a drawing, a render that runs, and a source with an error are not a gap"):
    for status <- List(DiagramLoadStatus.Ready, renderOnly); render <- List(RenderState.Drawn(drawn), pending) do
      same(CanvasGap.of(status, graph, nothing, render), None)
    same(CanvasGap.of(DiagramLoadStatus.Failed("an error"), graph, nothing, failed), None)

  test("the cause stays while the next parse and the next render run"):
    for status <- List(DiagramLoadStatus.Loading, DiagramLoadStatus.Ready, renderOnly) do
      same(CanvasGap.next(didNotDraw, status, graph, nothing, pending), didNotDraw, s"$status")
    same(CanvasGap.next(Some(CanvasGap.NoNodes), DiagramLoadStatus.Loading, graph, nothing, pending), Some(CanvasGap.NoNodes))

  test("the cause goes away with a drawing, with a source with an error, and with a hint of the elements"):
    same(CanvasGap.next(didNotDraw, DiagramLoadStatus.Ready, graph, nothing, RenderState.Drawn(drawn)), None)
    same(CanvasGap.next(didNotDraw, DiagramLoadStatus.Ready, graph, nothing, RenderState.Pending(Some(drawn))), None)
    same(CanvasGap.next(didNotDraw, DiagramLoadStatus.Failed("an error"), graph, nothing, pending), None)
    same(CanvasGap.next(didNotDraw, DiagramLoadStatus.Ready, noNodes, nothing, pending), Some(CanvasGap.NoNodes))

  test("only a render with no drawing keeps its hint while the next render runs"):
    for last <- List(None, Some(CanvasGap.NoNodes), Some(CanvasGap.AllHidden)) do
      same(CanvasGap.next(last, DiagramLoadStatus.Ready, graph, nothing, pending), None)

  test("the 3D scene shows no cause of a render, and it shows the other hints"):
    same(CanvasGap.shown(didNotDraw, in3D = true), None)
    same(CanvasGap.shown(didNotDraw, in3D = false), didNotDraw)
    for gap <- List(CanvasGap.NoNodes, CanvasGap.AllHidden); in3D <- List(true, false) do
      same(CanvasGap.shown(Some(gap), in3D), Some(gap))

  test("a render with no cause, or with a blank cause, has a general text"):
    for cause <- List(None, Some(" ")) do
      same(RenderState.noDrawingText(cause), "The renderer gave no drawing of this diagram.")
    same(RenderState.noDrawingText(Some("the cause")), "the cause")
