package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.notation.{Legend, TypeHierarchy}
import org.scalajs.dom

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

  private def withLegend(legend: Var[Option[Legend]])(body: dom.html.Element => Unit): Unit =
    val box  = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, div(NotationLegend(legend.signal, Signal.fromValue(false))))
    try body(box)
    finally { root.unmount(); box.remove() }

  private def card(box: dom.html.Element): Option[dom.Element] = Option(box.querySelector(".gx-notation-legend"))

  private def rowNames(box: dom.html.Element): Seq[String] =
    box.querySelectorAll(".gx-legend-name").toSeq.map(_.textContent)

  private def rowsHidden(box: dom.html.Element): Boolean =
    box.querySelector(".gx-legend-rows").hasAttribute("hidden")

  test("a diagram with no legend draws no legend"):
    withLegend(Var(None)): box =>
      check(card(box).isEmpty, s"a legend with no rows: ${box.innerHTML.take(300)}")

  test("the legend has the title, and a sample, the name and the meaning for each row"):
    withLegend(Var(legendOf("trait", "sealed", "extends"))): box =>
      check(box.querySelector(".gx-legend-title").textContent == "Type hierarchy", "no title")
      check(rowNames(box) == Seq("trait", "sealed", "extends"), s"the rows are ${rowNames(box)}")
      val samples = box.querySelectorAll(".gx-legend-sample svg").length
      check(samples == 3, s"$samples samples, not 3")
      val meaning = box.querySelector(".gx-legend-meaning").textContent
      check(meaning == TypeHierarchy.nodes.kind("trait").get.meaning, s"the meaning is '$meaning'")

  test("a sample has one pixel for each point of Graphviz"):
    withLegend(Var(legendOf("trait"))): box =>
      val width = box.querySelector(".gx-legend-sample svg").getAttribute("width")
      check(width.endsWith("px"), s"the width of the sample is '$width'")

  test("a click on the title closes the rows, and a new legend keeps them closed"):
    val legend = Var(legendOf("trait"))
    withLegend(legend): box =>
      check(!rowsHidden(box), "the rows are closed at the start")
      box.querySelector(".gx-legend-head").asInstanceOf[dom.html.Element].click()
      check(rowsHidden(box), "a click did not close the rows")
      legend.set(legendOf("trait", "class"))
      check(rowsHidden(box), "a new legend opened the rows again")
      check(rowNames(box) == Seq("class", "trait"), s"the rows are ${rowNames(box)}")
      box.querySelector(".gx-legend-head").asInstanceOf[dom.html.Element].click()
      check(!rowsHidden(box), "a second click did not open the rows")

  test("the legend goes away when the view has no row"):
    val legend = Var(legendOf("trait"))
    withLegend(legend): box =>
      check(card(box).isDefined, "no legend")
      legend.set(None)
      check(card(box).isEmpty, "the legend stays with no rows")
