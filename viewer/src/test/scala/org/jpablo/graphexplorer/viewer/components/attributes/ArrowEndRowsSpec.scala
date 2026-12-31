package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{CompassPoint, TailPort}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The "Arrow ends" card of the arrow toolbar (editable ports, slice 2).
  *
  * The card is in the Ends section, and it has four rows:
  *
  *   - Tail cell (`data-gx-attr="tailcell"`) and Head cell (`headcell`): the cell of a record or an HTML table where
  *     the end attaches. The options are "node" (the whole node) and one option for each cell, in the order of the
  *     label. The value of a cell option is its path, with `.` between the parts (`0`, `1`, `1.0`). A cell row shows
  *     only when the end node has cells, and when all the selected arrows have the same end node.
  *   - Tail side (`tailport`) and Head side (`headport`): the compass point. These are the old Tail Port and Head Port
  *     rows.
  *
  * A choice of a cell changes the cell of the drawn port, and keeps its compass point. A cell with no port gets a new
  * port (as a drop on that cell does).
  */
class ArrowEndRowsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ArrowEndRowsSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))

    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)

    def cardShown(id: String): Boolean = Option(box.querySelector(s"#$id")).exists(_.closest(".hidden") == null)

    /** The values of the options that the menu of the row `attr` shows. */
    def offered(attr: String): List[String] =
      rowOf(attr).toList.flatMap: r =>
        Menus.buttonsIn(r).toList.flatMap(Menus.withOpen(_)(Menus.rowsOf(_).map(_.getAttribute("data-gx-option")))).flatten

    /** A click on the option `value` of the row `attr`. */
    def choose(attr: String, value: String): Unit =
      rowOf(attr).toList.flatMap(Menus.buttonsIn).foreach(_.click())
      val option = Menus.opened.flatMap(menu => Option(menu.querySelector(s"[data-gx-option='$value']")))
      check(option.isDefined, s"the row $attr has no option $value: ${offered(attr)}")
      option.get.asInstanceOf[dom.html.Element].click()

    def arrow(source: String, target: String): Arrow =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target))
        .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $source -> $target"))

    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))

  private def withToolbar(name: String, source: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            val root = render(box, AttributesToolbar(Signal.fromValue("d"), Commands(state, RouterCommands(Router())), state))
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  private val record =
    """digraph G {
      |  r [shape=record label="<f0> A|<f1> B|C"]
      |  r:f0 -> x
      |  a -> b
      |  r -> a
      |}""".stripMargin

  test("an arrow from a record cell shows the Tail cell row with the cells of the record, and no Head cell row"):
    withToolbar("ends-record-rows", record): view =>
      view.select(view.arrow("r", "x").id)
      settled(view.shown("tailcell")).map: _ =>
        check(view.cardShown("arrow-port-attributes"), "the Arrow ends card does not show")
        check(view.offered("tailcell") == List("node", "0", "1", "2"), s"the tail cells are ${view.offered("tailcell")}")
        check(!view.shown("headcell"), "the head node x has no cells, but the Head cell row shows")
        check(view.shown("tailport") && view.shown("headport"), "the side rows do not show")
        check(view.rowOf("tailcell").exists(_.textContent.contains("A")), s"the Tail cell row does not show the cell A")

  test("the Tail Port and Head Port rows are in the Arrow ends card, not in the More attributes card"):
    withToolbar("ends-card-place", record): view =>
      view.select(view.arrow("a", "b").id)
      settled(view.shown("tailport")).map: _ =>
        val card = Option(view.box.querySelector("#arrow-port-attributes"))
        check(card.isDefined, "the toolbar has no Arrow ends card")
        check(card.exists(_.querySelector("[data-gx-attr='tailport']") != null), "the Tail side row is not in the Arrow ends card")
        check(card.exists(_.querySelector("[data-gx-attr='headport']") != null), "the Head side row is not in the Arrow ends card")
        val extra = Option(view.box.querySelector("#extra-arrow-attributes"))
        check(extra.forall(_.querySelector("[data-gx-attr='tailport']") == null), "the Tail side row is still in More attributes")

  test("an arrow between plain nodes shows the side rows, and no cell row"):
    withToolbar("ends-plain", record): view =>
      view.select(view.arrow("a", "b").id)
      settled(view.shown("tailport")).map: _ =>
        check(!view.shown("tailcell"), "a plain tail node shows the Tail cell row")
        check(!view.shown("headcell"), "a plain head node shows the Head cell row")

  test("a selection of arrows from two different tail nodes hides the Tail cell row"):
    withToolbar("ends-two-tails", record): view =>
      view.select(view.arrow("r", "x").id, view.arrow("a", "b").id)
      settled(view.shown("tailport")).map: _ =>
        check(!view.shown("tailcell"), "two different tail nodes show the Tail cell row")

  test("a choice of a cell moves the tail to that cell and keeps the compass point"):
    withToolbar("ends-choose-cell", record): view =>
      val id = view.arrow("r", "x").id
      view.select(id)
      view.state.elementAttributesUpdates(ElementIds.from(id)).set(AttributeUpdates.of(TailPort -> CompassPoint.n))
      settled(view.shown("tailcell") && view.arrow("r", "x").drawnSourcePort.contains("f0:n")).flatMap: _ =>
        view.choose("tailcell", "1")
        settled(view.arrow("r", "x").drawnSourcePort.contains("f1:n")).map: _ =>
          check(view.arrow("r", "x").drawnSourcePort.contains("f1:n"), s"the tail is at ${view.arrow("r", "x").drawnSourcePort}")

  test("a choice of a cell with no port gives the cell a port, and moves the tail there"):
    withToolbar("ends-mint-port", record): view =>
      view.select(view.arrow("r", "x").id)
      settled(view.shown("tailcell")).flatMap: _ =>
        view.choose("tailcell", "2")
        settled(view.arrow("r", "x").drawnSourceArrowPort.cell.exists(c => c != "f0" && c != "f1")).map: _ =>
          val cell  = view.arrow("r", "x").drawnSourceArrowPort.cell.get
          val label = view.state.fullGraphNow().nodes(NodeId("r")).label.toString
          check(label.contains(s"<$cell> C") || label.contains(s"<$cell>C"), s"the cell C has no port $cell: $label")

  test("a choice of the whole node removes the cell and keeps the compass point"):
    withToolbar("ends-whole-node", record.replace("r:f0 -> x", "r:\"f0:s\" -> x")): view =>
      view.select(view.arrow("r", "x").id)
      settled(view.shown("tailcell")).flatMap: _ =>
        view.choose("tailcell", "node")
        settled(view.arrow("r", "x").drawnSourcePort.contains("s")).map: _ =>
          check(view.arrow("r", "x").drawnSourcePort.contains("s"), s"the tail is at ${view.arrow("r", "x").drawnSourcePort}")

  test("an arrow to an HTML table cell shows the Head cell row with the cells of the table"):
    val html =
      """digraph G {
        |  t [shape=plaintext label=<<table><tr><td port="p0">X</td><td>Y</td></tr></table>>]
        |  a -> t:p0
        |}""".stripMargin
    withToolbar("ends-html", html): view =>
      view.select(view.arrow("a", "t").id)
      settled(view.shown("headcell")).flatMap: _ =>
        check(view.offered("headcell").size == 3, s"the head cells are ${view.offered("headcell")}")
        check(!view.shown("tailcell"), "the plain tail node a shows the Tail cell row")
        val y = view.offered("headcell").last
        view.choose("headcell", y)
        settled(view.arrow("a", "t").drawnTargetArrowPort.cell.exists(_ != "p0")).map: _ =>
          val cell = view.arrow("a", "t").drawnTargetArrowPort.cell.get
          check(view.state.fullGraphNow().nodes(NodeId("t")).label.toString.contains(s"port=\"$cell\""), s"the cell Y has no port $cell")

  test("an arrow drawn by Mermaid shows no Arrow ends card"):
    withToolbar("ends-mermaid", record): view =>
      view.state.metadata.renderer.set(Some("mermaid"))
      view.select(view.arrow("r", "x").id)
      settled(view.shown("arrowhead")).map: _ =>
        check(!view.shown("tailcell"), "Mermaid shows the Tail cell row")
        check(!view.shown("tailport"), "Mermaid shows the Tail side row")
        check(!view.cardShown("arrow-port-attributes"), "Mermaid shows the Arrow ends card")
