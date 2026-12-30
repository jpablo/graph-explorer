package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.{svg as _, *}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{CanvasBars, Commands, DiagramView, RouterCommands}
import org.jpablo.graphexplorer.viewer.state.{FitMode, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}

/** The bars float over the bottom of the canvas. They have one line, or more lines on a narrow canvas. Each fit keeps
  * the drawing above them.
  *
  * Before, a fit had a fixed bottom margin of 56 px, which is the space of one line. The bar of the actions then
  * covered the bottom of the drawing on a narrow canvas. Found on 2026-12-30.
  *
  * The tests show the real bars over the real canvas. The stylesheet of the app is not in the tests, so the styles here
  * give the position and the height of the bars.
  */
class FitClearOfBarsSpec extends FunSuite with TestHelpers with LoggedChecks:
  import FitTestCanvas.{Page, bottomMargin, near, sideMargin}

  def checkPrefix = "FitClearOfBarsSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** A tall drawing: its height sets the scale of a fit. */
  private val chain = (1 to 14).map(i => s"n$i").mkString("digraph { ", " -> ", " }")

  // One line of bars is 40 px high and 8 px above the bottom. Two lines are 88 px high.
  private val styles =
    ".gx-stage .gx-canvas-bars { position: absolute; left: 8px; right: 8px; bottom: 8px; height: 40px; overflow: hidden } " +
      ".gx-stage.two-lines .gx-canvas-bars { height: 88px }"
  private val twoLinesMargin = 8.0 + 88.0 + 8.0

  private def bars(lines: Var[Int])(state: ViewerState): Modifier[HtmlElement] =
    val view = DiagramView(state, Commands(state, RouterCommands(Router())))
    modSeq(
      cls := "gx-stage",
      cls("two-lines") <-- lines.signal.map(_ == 2),
      styleTag(styles),
      CanvasBars(Val(view), state.settings3D, state.rendererOption.available)
    )

  private def withBars(id: String, lines: Var[Int])(body: Page => Future[Unit]): Future[Unit] =
    withGraphvizAsync: graphviz =>
      FitTestCanvas.withCanvas(graphviz, id, chain, bars(lines))(FitTestCanvas.dotNodes(14)): p =>
        val height = p.box.querySelector(".gx-canvas-bars").getBoundingClientRect().height
        check(height == (if lines.now() == 2 then 88.0 else 40.0), s"precondition: the bars are $height px high")
        check(p.state.autoFit.now(), "precondition: Auto is off")
        body(p)

  /** The next frame, after the call of the observers of that frame. */
  private def nextFrame(): Future[Unit] =
    val done = Promise[Unit]()
    dom.window.requestAnimationFrame(_ => dom.window.setTimeout(() => done.success(()), 0)): Unit
    done.future

  private def transformNow(p: Page): String = CanvasRoot.mainGroup(p.svg).getAttribute("transform")

  /** The drawing fills the space between the top margin and the bottom margin `bottom`. */
  private def fills(p: Page, bottom: Double, when: String): Unit =
    val d = p.drawn
    check(near(d.top, sideMargin) && near(d.bottom, bottom), s"$when, the drawing does not end $bottom px above the bottom: $d")

  test("with one line of bars, a diagram opens with the plain fit"):
    withBars("bars-fit-one", Var(1)): p =>
      Future(fills(p, bottomMargin, "after the open"))

  test("with two lines of bars, a diagram opens above the bars"):
    withBars("bars-fit-two", Var(2)): p =>
      Future(fills(p, twoLinesMargin, "after the open"))

  test("with two lines of bars, Fit and Fit height keep the drawing above the bars"):
    withBars("bars-fit-buttons", Var(2)): p =>
      p.state.zoomIn()
      p.state.resetView()
      for
        _ <- nextFrame()
        _ = fills(p, twoLinesMargin, "after Fit")
        _ = CanvasFit.transform(p.svg, FitMode.Height).foreach(p.state.fitAxis)
        _ <- nextFrame()
      yield fills(p, twoLinesMargin, "after Fit height")

  test("with Auto on, the drawing follows a change of the number of lines"):
    val lines = Var(1)
    withBars("bars-fit-change", lines): p =>
      lines.set(2)
      for
        _ <- nextFrame()
        _ = fills(p, twoLinesMargin, "after the second line shows")
        _ = lines.set(1)
        _ <- nextFrame()
      yield fills(p, bottomMargin, "after the second line hides")

  test("with Auto off, a change of the number of lines does not move the view of the person"):
    val lines = Var(1)
    withBars("bars-fit-auto-off", lines): p =>
      p.state.zoomIn()
      val before = transformNow(p)
      lines.set(2)
      nextFrame().map(_ => check(transformNow(p) == before, "the second line moved the drawing"))

end FitClearOfBarsSpec
