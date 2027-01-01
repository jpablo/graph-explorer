package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.layoutworker.{LayoutOutputs, LayoutRequest}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.RenderState
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.backends.graphviz.{Graphviz, LayoutService, LayoutTurn}
import org.jpablo.graphexplorer.viewer.state.RightPanelSection
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.collection.mutable.ListBuffer
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The message on a canvas whose layout failed.
  *
  * The source is correct, so the source panel shows no error. Without a message on the canvas, the person sees an empty
  * canvas and no cause. The desktop app did that for a diagram that was too deep for the stack of the layout worker.
  */
class FailedRenderSpec extends FunSuite, TestHelpers, LoggedChecks, CanvasFixture:

  def checkPrefix     = "FailedRenderSpec"
  def canvasDiagramId = "failed-render"

  override def munitFixtures = List(mockStorageFixture())

  /** The message of WebKit for a layout that is too deep for the stack. */
  private val cause = "RangeError: Maximum call stack size exceeded."

  /** The layouts of a worker that fails for each text with the node `boom`. It answers later, as the real worker. */
  private final class FailsForBoom(onPage: LayoutService, error: String = cause) extends LayoutService:
    def synchronous = false
    def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs] =
      Waits.after(5).flatMap: _ =>
        if request.dot.contains("boom") then Future.successful(LayoutOutputs("failure", Map.empty, error))
        else onPage.render(request, turn)

  private def graphviz: Future[Graphviz] = VizJS.instance().toFuture.map(viz => Graphviz(viz, FailsForBoom(_)))

  private def message(canvas: TestCanvas): Option[dom.html.Element] =
    Option(canvas.box.querySelector("#canvas-empty")).collect { case e: dom.html.Element => e }

  private def nodeCount(canvas: TestCanvas): Int = canvas.box.querySelectorAll("g.node").length

  private def showsCause(canvas: TestCanvas): Boolean = message(canvas).exists(_.textContent.contains(cause))

  private def settled(what: String)(condition: => Boolean): Future[Unit] =
    Waits.settle(condition, timeoutMs = 5000).map(_ => check(condition, what))

  test("a layout that fails shows its cause, and the next good layout removes the message"):
    withCanvasWhen("digraph G { a -> b }", "the canvas shows two nodes", graphviz)(nodeCount(_) == 2): canvas =>
      check(message(canvas).isEmpty, "a diagram with a drawing has a message")
      canvas.state.sourceText.set("digraph G { a -> boom }")
      for
        _ <- settled("the canvas does not show the cause of the failed layout")(showsCause(canvas))
        _ = check(nodeCount(canvas) == 0, "the canvas still shows the old drawing")
        _ = canvas.state.sourceText.set("digraph G { a -> b -> c }")
        _ <- settled("the message stays after a good layout")(message(canvas).isEmpty && nodeCount(canvas) == 3)
      yield ()

  test("a diagram that opens with a failed layout shows the cause, and the source is one click away"):
    withCanvasWhen("digraph G { a -> boom }", "the canvas shows the cause", graphviz, drawn = false)(showsCause): canvas =>
      canvas.state.rightPanelActiveSection.set(RightPanelSection.none)
      val step = message(canvas).flatMap(m => Option(m.querySelector(".gx-empty-step"))).collect { case e: dom.html.Element => e }
      check(step.isDefined, "the message has no step")
      step.foreach(_.click())
      check(canvas.state.rightPanelActiveSection.now() == RightPanelSection.sources, "the source panel is not open")
      Future.unit

  // The source panel shows the error of a source. A second message on the canvas would repeat it.
  test("a source with an error has no message on the canvas"):
    withCanvasWhen("digraph G { a -> boom }", "the canvas shows the cause", graphviz, drawn = false)(showsCause): canvas =>
      canvas.state.sourceText.set("digraph G { a -> ")
      settled("a source with an error shows the message of the layout")(message(canvas).isEmpty)

  test("the message does not flash at a change of a source whose layout fails"):
    withCanvasWhen("digraph G { a -> boom }", "the canvas shows the cause", graphviz, drawn = false)(showsCause): canvas =>
      val first   = message(canvas)
      val renders = ListBuffer.empty[RenderState]
      canvas.state.renderState.changes.foreach(renders += _)(using canvas.state.owner)
      canvas.state.sourceText.set("digraph G { a -> boom -> c }")
      settled("the second layout did not end")(renders.size >= 2 && !renders.last.isPending).map: _ =>
        check(renders.head.isPending, "precondition: the second layout was never pending")
        // A message that goes away for a moment comes back as a new element.
        check(message(canvas).exists(m => first.exists(_ eq m)), "the message went away while the second layout ran")

  test("the 3D scene does not show the cause, because it does not use the render"):
    withCanvasWhen("digraph G { a -> boom }", "the canvas shows the cause", graphviz, drawn = false)(showsCause): canvas =>
      // All the steps are in one task. With no style sheet, a 3D scene that stays has no fixed size, and its
      // ResizeObserver stops the test run (see SvgCanvasSpec).
      canvas.state.enable3D.set(true)
      canvas.state.view3D.set(true)
      val in3D = message(canvas)
      canvas.state.view3D.set(false)
      check(in3D.isEmpty, "the 3D scene shows the message of the layout")
      check(showsCause(canvas), "the message does not come back after the 3D scene")
      Future.unit

  test("a long cause with no space stays in the canvas"):
    val long     = "x" * 5000
    val graphviz = VizJS.instance().toFuture.map(viz => Graphviz(viz, FailsForBoom(_, long)))
    AppStyles.withTheme(Some("islands")):
      withCanvasWhen("digraph G { a -> boom }", "the canvas shows the cause", graphviz, drawn = false)(
        message(_).exists(_.textContent.contains(long))
      ): canvas =>
        // The page of the app gives the canvas its place. Here, the box of the test does that.
        canvas.box.style.position = "relative"
        val area = canvas.box.getBoundingClientRect()
        message(canvas).toSeq.flatMap(m => m +: m.querySelectorAll("*").toSeq).foreach: part =>
          val r = part.getBoundingClientRect()
          check(
            r.top >= area.top && r.bottom <= area.bottom && r.left >= area.left && r.right <= area.right,
            s"a <${part.tagName}> of the message goes out of the canvas: ${r.width} x ${r.height} at ${r.left}, ${r.top}"
          )
        // The box of the text can be small, and its letters can still go out. The browser rounds the two widths.
        val text = canvas.box.querySelector(".gx-empty-text")
        check(text.scrollWidth <= text.clientWidth + 1, s"the cause is ${text.scrollWidth}px wide in ${text.clientWidth}px")
        Future.unit
