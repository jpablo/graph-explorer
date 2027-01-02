package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.notation.{Legend, TypeHierarchy}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}

/** The legend overlay of a diagram with a notation (ADR 0006). */
class NotationLegendSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[NotationLegendSpec] $clue")

  /** The legend of the type hierarchy with only the rows `names`. */
  private def legendOf(names: String*): Option[Legend] =
    val full = Legend.full(TypeHierarchy.notation)
    Some(full.copy(rows = full.rows.filter(r => names.contains(r.name))))

  private def withLegend(legend: Var[Option[Legend]], open: Var[Boolean] = Var(true), hiddenArrows: Signal[Int] = Val(0))(
      body: dom.html.Element => Unit
  ): Unit =
    val box  = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, div(NotationLegend(legend.signal, open, Signal.fromValue(false), hiddenArrows, () => ())))
    try body(box)
    finally { root.unmount(); box.remove() }

  private def legendBox(box: dom.html.Element): Option[dom.Element] = Option(box.querySelector(".gx-notation-legend"))

  private def toggle(box: dom.html.Element): dom.html.Element =
    box.querySelector(".gx-legend-toggle").asInstanceOf[dom.html.Element]

  private def rowNames(box: dom.html.Element): Seq[String] =
    box.querySelectorAll(".gx-legend-name").toSeq.map(_.textContent)

  private def cardHidden(box: dom.html.Element): Boolean =
    box.querySelector(".gx-legend-card").hasAttribute("hidden")

  test("a diagram with no legend draws no legend"):
    withLegend(Var(None)): box =>
      check(legendBox(box).isEmpty, s"a legend with no rows: ${box.innerHTML.take(300)}")

  test("the legend has the title, and a sample, the name and the meaning for each row"):
    withLegend(Var(legendOf("trait", "sealed", "extends"))): box =>
      check(box.querySelector(".gx-legend-title").textContent == "Type hierarchy", "no title")
      check(rowNames(box) == Seq("trait", "sealed", "extends"), s"the rows are ${rowNames(box)}")
      val samples = box.querySelectorAll(".gx-legend-sample svg").length
      check(samples == 3, s"$samples samples, not 3")
      val meaning = box.querySelector(".gx-legend-meaning").textContent
      check(meaning == TypeHierarchy.nodes.kind("trait").get.meaning, s"the meaning is '$meaning'")

  test("a label tells how many arrows the columns hide, also with the card closed"):
    val count = Var(0)
    withLegend(Var(legendOf("trait")), Var(false), count.signal): box =>
      def text = Option(box.querySelector(".gx-notation-legend .gx-legend-hidden")).map(_.textContent)
      check(text.isEmpty, s"no hidden arrow, but the text is $text")
      count.set(153)
      check(text.contains("153 arrows hidden"), s"the text is $text")
      count.set(1)
      check(text.contains("1 arrow hidden"), s"the text is $text")
      check(cardHidden(box), "the count opened the card")

  test("a sample has one pixel for each point of Graphviz"):
    withLegend(Var(legendOf("trait"))): box =>
      val width = box.querySelector(".gx-legend-sample svg").getAttribute("width")
      check(width.endsWith("px"), s"the width of the sample is '$width'")

  test("a click on the button closes the card, and a new legend keeps it closed"):
    val legend = Var(legendOf("trait"))
    val open   = Var(true)
    withLegend(legend, open): box =>
      check(!cardHidden(box), "the card is closed at the start")
      check(toggle(box).getAttribute("aria-expanded") == "true", "the button does not tell that the card is open")
      toggle(box).click()
      check(cardHidden(box), "a click did not close the card")
      check(!open.now(), "the click did not change the value of the caller")
      check(toggle(box).getAttribute("aria-expanded") == "false", "the button does not tell that the card is closed")
      legend.set(legendOf("trait", "class"))
      check(cardHidden(box), "a new legend opened the card again")
      check(rowNames(box) == Seq("class", "trait"), s"the rows are ${rowNames(box)}")
      toggle(box).click()
      check(!cardHidden(box) && open.now(), "a second click did not open the card")

  test("a legend that starts closed shows only the button, with the name Legend"):
    withLegend(Var(legendOf("trait")), open = Var(false)): box =>
      check(cardHidden(box), "the card shows")
      check(toggle(box).textContent == "Legend", s"the text of the button is '${toggle(box).textContent}'")
      val controlled = box.querySelector(s"#${toggle(box).getAttribute("aria-controls")}")
      check(controlled eq box.querySelector(".gx-legend-card"), "the button does not name the card that it controls")

  test("the legend goes away when the view has no row"):
    val legend = Var(legendOf("trait"))
    withLegend(legend): box =>
      check(legendBox(box).isDefined, "no legend")
      legend.set(None)
      check(legendBox(box).isEmpty, "the legend stays with no rows")

  // ------------------------------------------------------------ the line of the button

  test("the button is above the zoom bar only when the two have no room on one line"):
    import LegendPlacement.{Gap, raised}
    check(!raised(buttonLeft = 600, zoomBarRight = Some(600 - Gap)), "the button has the room that it needs, and it moved up")
    check(raised(buttonLeft = 600, zoomBarRight = Some(600 - Gap + 1)), "the space is too small, and the button did not move")
    check(raised(buttonLeft = 100, zoomBarRight = Some(600)), "the zoom bar covers the button")
    check(!raised(buttonLeft = 0, zoomBarRight = None), "a page with no zoom bar moved the button")

  /** The next frame, after the call of the observers of that frame. */
  private def nextFrame(): Future[Unit] =
    val done = Promise[Unit]()
    dom.window.requestAnimationFrame(_ => dom.window.setTimeout(() => done.success(()), 0)): Unit
    done.future

  test("the button moves up when the canvas gets narrow or the zoom bar gets wide, and it goes back"):
    // The stylesheet of the app is not in the tests, so these styles give the positions.
    val canvas  = div(
      styleAttr := "position: absolute; left: 0; top: 0; height: 300px; width: 900px",
      styleTag(".gx-notation-legend { position: absolute; right: 0 } .gx-legend-bar { width: 100px }"),
      NotationLegend(Val(legendOf("trait")), Var(false), Val(false), Val(0), () => ())
    )
    val zoomBar = div(idAttr := "zoom-toolbar", styleAttr := "position: absolute; left: 200px; top: 0; height: 20px; width: 300px")
    val box     = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, div(canvas, zoomBar))
    def isRaised = legendBox(box).exists(_.classList.contains(LegendPlacement.raisedClass))
    val steps =
      for
        _ <- nextFrame()
        _ = check(!isRaised, "the button is up on a wide canvas")
        _ = canvas.ref.style.width = "550px"
        _ <- nextFrame()
        _ = check(isRaised, "a narrow canvas did not move the button up")
        _ = canvas.ref.style.width = "900px"
        _ <- nextFrame()
        _ = check(!isRaised, "a wide canvas did not move the button back")
        _ = zoomBar.ref.style.width = "620px"
        _ <- nextFrame()
        _ = check(isRaised, "a wide zoom bar did not move the button up")
      yield ()
    steps.andThen { case _ => root.unmount(); box.remove() }
