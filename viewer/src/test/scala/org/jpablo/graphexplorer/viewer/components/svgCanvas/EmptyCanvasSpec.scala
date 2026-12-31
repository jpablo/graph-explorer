package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.state.RightPanelSection
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The hint on a canvas that shows no element (`EmptyCanvas`).
  *
  * The rules:
  *   - A diagram with no node shows how to start. A diagram whose nodes are all hidden shows how to get them back.
  *   - A source with an error, and a diagram that shows a node, have no hint.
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
