package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.{svg as _, *}
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LoggedChecks}
import org.jpablo.graphexplorer.viewer.components.NotationLegend
import org.jpablo.graphexplorer.viewer.state.{CanvasTransform, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}

/** The legend card floats over the bottom-right corner of the canvas. Fit and Auto keep the drawing clear of it.
  *
  * The tests show the real legend next to the real canvas, as `DiagramParts` does. The stylesheet of the app is not in
  * the tests, so the styles here give the position of the card.
  */
class FitClearOfLegendSpec extends FunSuite with TestHelpers with LoggedChecks:
  import FitTestCanvas.{Drawn, Page, bottomMargin, canvasW, near, sideMargin}

  def checkPrefix = "FitClearOfLegendSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** A type hierarchy of `rows` x `columns` types. It fills the canvas, so the card covers its corner. */
  private def grid(rows: Int, columns: Int): String =
    val chains =
      for c <- 1 to columns yield (1 to rows).map(r => s"t${r}_$c").mkString("  ", " -> ", " [kind=\"extends\"]\n")
    s"""digraph G {
       |  notation="type-hierarchy"
       |  node [kind="trait"]
       |${chains.mkString}}""".stripMargin

  private val styles =
    ".gx-notation-legend { position: absolute; right: 8px; bottom: 8px; width: 288px; height: 48px } " +
      ".gx-legend-card { position: absolute; right: 0; bottom: 48px; width: 288px; height: 200px; overflow: hidden } " +
      ".gx-legend-card[hidden] { display: none }"

  private def legend(state: ViewerState): Modifier[HtmlElement] =
    modSeq(
      styleTag(styles),
      NotationLegend(state.legend, state.legendOpen, Val(false), state.detourCount, () => state.fitSpaceChanged())
    )

  /** Put the open legend into the stored settings. All the specs of a run share these settings. */
  private def storeOpenLegend(): Unit =
    Library.loadViewerSettings().update(_.copy(legendOpen = true))

  private def withLegend(id: String, source: String, nodes: Int)(body: Page => Future[Unit]): Future[Unit] =
    withGraphvizAsync: graphviz =>
      storeOpenLegend()
      FitTestCanvas
        .withCanvas(graphviz, id, source, legend)(FitTestCanvas.dotNodes(nodes)): p =>
          val card = Option(p.box.querySelector(".gx-legend-card")).map(_.getBoundingClientRect().height)
          check(card.exists(_ > 0), s"precondition: the page shows no open legend card: $card")
          check(p.state.autoFit.now(), "precondition: Auto is off")
          body(p)
        .andThen { case _ => storeOpenLegend() }

  /** The space between the drawing and the card, on the axis that separates them. It is negative when they overlap. */
  private def gapToCard(p: Page): Double =
    val c     = p.box.querySelector(".gx-legend-card").getBoundingClientRect()
    val s     = p.svg.getBoundingClientRect()
    val drawn = p.drawn
    Seq(c.left - s.left - (drawn.left + drawn.width), c.top - s.top - (drawn.top + drawn.height)).max

  private def isClear(p: Page, when: String): Unit =
    val gap = gapToCard(p)
    check(gap >= CanvasTransform.CardGapPx - 1, f"$when, the space between the drawing and the card is $gap%.1f px: ${p.drawn}")

  /** The drawing touches the two margins of the plain fit on one axis. */
  private def isPlainFit(d: Drawn): Boolean =
    (near(d.left, sideMargin) && near(d.right, sideMargin)) || (near(d.top, sideMargin) && near(d.bottom, bottomMargin))

  /** The next frame, after the call of the observers of that frame. */
  private def nextFrame(): Future[Unit] =
    val done = Promise[Unit]()
    dom.window.requestAnimationFrame(_ => dom.window.setTimeout(() => done.success(()), 0)): Unit
    done.future

  private def transformNow(p: Page): String = CanvasRoot.mainGroup(p.svg).getAttribute("transform")

  test("with Auto on, a diagram opens clear of the open card"):
    withLegend("legend-fit-open", grid(rows = 8, columns = 10), nodes = 80): p =>
      isClear(p, "after the open")
      Future.unit

  test("with Auto on, the close of the card gives the space back, and the open takes it again"):
    withLegend("legend-fit-toggle", grid(rows = 8, columns = 10), nodes = 80): p =>
      val clear = p.drawn
      p.state.legendOpen.set(false)
      for
        _ <- nextFrame()
        d = p.drawn
        _ = check(isPlainFit(d), s"after the close, the drawing does not fill the canvas: $d")
        _ = check(d.width > clear.width, s"after the close, the drawing is not larger: $d")
        _ = p.state.legendOpen.set(true)
        _ <- nextFrame()
      yield
        isClear(p, "after the open of the card")
        check(near(p.drawn.width, clear.width), s"the second open gives a different fit: ${p.drawn}, not $clear")

  test("with Auto off, the card does not move the view of the person"):
    withLegend("legend-fit-auto-off", grid(rows = 8, columns = 10), nodes = 80): p =>
      p.state.zoomIn()
      val before = transformNow(p)
      p.state.legendOpen.set(false)
      for
        _ <- nextFrame()
        _ = check(transformNow(p) == before, "the close of the card moved the drawing")
        _ = p.state.legendOpen.set(true)
        _ <- nextFrame()
      yield check(transformNow(p) == before, "the open of the card moved the drawing")

  test("Fit (the button) keeps the drawing clear of the card"):
    withLegend("legend-fit-button", grid(rows = 8, columns = 10), nodes = 80): p =>
      p.state.zoomIn()
      p.state.resetView()
      afterMicrotasks(isClear(p, "after Fit"))

  test("with Auto on, a canvas that gets narrow under the open card fits again"):
    withLegend("legend-fit-resize", grid(rows = 8, columns = 6), nodes = 48): p =>
      p.box.style.width = "620px"
      nextFrame().map: _ =>
        check(p.svg.getBoundingClientRect().width < canvasW, "precondition: the canvas did not change")
        isClear(p, "after the change of the canvas")

  /** A chain of types: a row for the direction LR, and a column for the direction TB. */
  private def chain(rankdir: String): String =
    grid(rows = 12, columns = 1).replace("  notation=", s"  rankdir=$rankdir\n  notation=")

  // The bounds of the drawing come from its mount. During the transition, the nodes go from their places in the row to
  // their places in the column, so the marks on the screen are much wider than the new drawing.
  test("with Auto on, a change of the card during a layout transition fits the new drawing"):
    withLegend("legend-fit-transition", chain("LR"), nodes = 12): p =>
      p.state.animateLayoutChanges.set(true)
      val old = p.svg
      p.state.replaceSourceDetectingFormat(chain("TB"))
      for
        _ <- Waits.settle(!(p.svg eq old) && FitTestCanvas.dotNodes(12)(p.box), timeoutMs = 10000)
        moving = p.drawn
        _      = p.state.legendOpen.set(false)
        _ <- nextFrame()
        // The end of the transition.
        _ <- Waits.after(500)
        d = p.drawn
      yield
        check(moving.width > 2 * d.width, s"precondition: no transition ran when the card closed: $moving, then $d")
        check(isPlainFit(d), s"the fit used a frame of the transition: $d")

end FitClearOfLegendSpec
