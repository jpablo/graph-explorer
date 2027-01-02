package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The port name of a cell (editable ports, slice 3).
  *
  * When a cell of a record or of an HTML table is selected, the cell strip of the toolbar shows the field
  * `#cell-port-name`. The field shows the port name of the cell, or nothing when the cell has no port.
  *
  * The field writes its name only on a commit: Enter, or the end of the focus (the `change` event). A key stroke
  * alone does not change the diagram. Thus a name that is empty for a moment does not remove the port. Escape puts
  * the current name back in the field, and changes nothing.
  *
  * A commit of a new name renames the port, and the arrows that attach to the old name follow the new name. They keep
  * their compass point. A commit of an empty name removes the port, and its arrows attach to the whole node.
  *
  * The field refuses a name that another cell of the same node uses, and a name with a character that breaks the port
  * syntax (`:`, `\` and `< > { } | "`). A refused name changes nothing: the field shows the old name again, and gets
  * `aria-invalid="true"` and a `title` that gives the reason.
  */
class CellPortNameSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "CellPortNameSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val r = NodeId("r")
  private val t = NodeId("t")

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def field: Option[dom.html.Input] =
      Option(box.querySelector("#cell-port-name")).map(_.asInstanceOf[dom.html.Input])

    def fieldValue: String = field.map(_.value).getOrElse("<no field>")

    def label(id: NodeId): String = state.fullGraphNow().getNode(id).map(_.label.toString).getOrElse("")

    def arrow(source: String, target: String): Arrow =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target))
        .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $source -> $target"))

    /** Select the cell at `path` of the node `id`, as a click on the cell does. */
    def selectCell(id: NodeId, path: List[Int]): Unit =
      state.selection.set(ElementIds(Set(id)))
      state.recordCells.selectCell(id, path)

    /** The field, or a failure: a check that nothing changed must not pass because the field is missing. */
    def theField: dom.html.Input = field.getOrElse(throw AssertionError(s"[$checkPrefix] the toolbar has no #cell-port-name field"))

    /** Key strokes: the field gets the text `text` and an `input` event, with no commit. */
    def type_(text: String): Unit =
      val f = theField
      f.value = text
      f.dispatchEvent(dom.Event("input", js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))

    /** A commit of the text `text`: the `input` event, then the `change` event (as Enter or a blur gives). */
    def commit(text: String): Unit =
      type_(text)
      theField.dispatchEvent(dom.Event("change", js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))

    def escape(): Unit =
      val init = js.Dynamic.literal(key = "Escape", bubbles = true).asInstanceOf[dom.KeyboardEventInit]
      theField.dispatchEvent(dom.KeyboardEvent("keydown", init))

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

  /** A short wait, for a check that nothing changed. */
  private def pause(): Future[Unit] = Waits.settle(false, timeoutMs = 300)

  private val record =
    """digraph G {
      |  r [shape=record label="<f0> A|<f1> B|C"]
      |  r:f0 -> x
      |  r:"f1:s" -> y
      |}""".stripMargin

  private val html =
    """digraph G {
      |  t [shape=plaintext label=<<table><tr><td port="p0">X</td><td port="p1">Y</td></tr></table>>]
      |  a -> t:p0
      |}""".stripMargin

  test("a selected record cell shows its port name in the field"):
    withToolbar("port-name-shows", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).map: _ =>
        check(view.fieldValue == "f0", s"the field shows '${view.fieldValue}'")

  test("a selected record cell with no port shows an empty field"):
    withToolbar("port-name-empty", record): view =>
      view.selectCell(r, List(2))
      settled(view.field.isDefined).map: _ =>
        check(view.fieldValue == "", s"the field shows '${view.fieldValue}'")

  test("a commit of a new name renames the record port, and its arrow follows"):
    withToolbar("port-name-rename", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        view.commit("head")
        settled(view.label(r).contains("<head>")).map: _ =>
          check(!view.label(r).contains("<f0>"), s"the old port is still in the label: ${view.label(r)}")
          check(view.arrow("r", "x").drawnSourceArrowPort.cell.contains("head"), s"the arrow is at ${view.arrow("r", "x").drawnSourcePort}")

  test("a rename keeps the compass point of the arrows"):
    withToolbar("port-name-compass", record): view =>
      view.selectCell(r, List(1))
      settled(view.field.isDefined).flatMap: _ =>
        view.commit("mid")
        settled(view.label(r).contains("<mid>")).map: _ =>
          check(view.arrow("r", "y").drawnSourcePort.contains("mid:s"), s"the arrow is at ${view.arrow("r", "y").drawnSourcePort}")

  test("key strokes with no commit do not change the diagram, also when the name is empty for a moment"):
    withToolbar("port-name-no-commit", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        view.type_("f")
        view.type_("")
        pause().map: _ =>
          check(view.label(r).contains("<f0>"), s"a key stroke changed the label: ${view.label(r)}")
          check(view.arrow("r", "x").drawnSourceArrowPort.cell.contains("f0"), s"a key stroke moved the arrow to ${view.arrow("r", "x").drawnSourcePort}")

  test("Escape puts the current name back in the field, and changes nothing"):
    withToolbar("port-name-escape", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        view.type_("other")
        view.escape()
        settled(view.fieldValue == "f0").flatMap: _ =>
          pause().map: _ =>
            check(view.label(r).contains("<f0>"), s"Escape changed the label: ${view.label(r)}")

  test("a commit of a name on a cell with no port gives the cell that port"):
    withToolbar("port-name-new", record): view =>
      view.selectCell(r, List(2))
      settled(view.field.isDefined).flatMap: _ =>
        view.commit("tail")
        settled(view.label(r).contains("<tail>")).map: _ =>
          check(view.label(r).contains("<tail> C") || view.label(r).contains("<tail>C"), s"the cell C has no port tail: ${view.label(r)}")

  test("a commit of an empty name removes the port, and its arrow attaches to the whole node"):
    withToolbar("port-name-clear", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        view.commit("")
        settled(!view.label(r).contains("<f0>")).map: _ =>
          check(view.arrow("r", "x").drawnSourceArrowPort.cell.isEmpty, s"the arrow is at ${view.arrow("r", "x").drawnSourcePort}")

  test("a name that another cell of the node uses is refused"):
    withToolbar("port-name-duplicate", record): view =>
      view.selectCell(r, List(1))
      settled(view.field.isDefined).flatMap: _ =>
        val before = view.label(r)
        view.commit("f0")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).map: _ =>
          check(view.label(r) == before, s"the refused name changed the label: ${view.label(r)}")
          check(view.fieldValue == "f1", s"the field shows '${view.fieldValue}', not the old name")
          check(view.field.exists(f => Option(f.getAttribute("title")).exists(_.nonEmpty)), "the field gives no reason")
          check(view.arrow("r", "y").drawnSourcePort.contains("f1:s"), s"the arrow moved to ${view.arrow("r", "y").drawnSourcePort}")

  test("a name with a colon is refused"):
    withToolbar("port-name-colon", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        val before = view.label(r)
        view.commit("a:b")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).map: _ =>
          check(view.label(r) == before, s"the refused name changed the label: ${view.label(r)}")
          check(view.fieldValue == "f0", s"the field shows '${view.fieldValue}', not the old name")

  test("a name with a record syntax character is refused"):
    withToolbar("port-name-syntax", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        val before = view.label(r)
        view.commit("a|b")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).map: _ =>
          check(view.label(r) == before, s"the refused name changed the label: ${view.label(r)}")

  test("a name with a backslash is refused"):
    withToolbar("port-name-backslash", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        val before = view.label(r)
        view.commit("a\\b")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).map: _ =>
          check(view.label(r) == before, s"the refused name changed the label: ${view.label(r)}")

  test("a good commit after a refused name removes the invalid mark"):
    withToolbar("port-name-recover", record): view =>
      view.selectCell(r, List(0))
      settled(view.field.isDefined).flatMap: _ =>
        view.commit("f1")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).flatMap: _ =>
          view.commit("head")
          settled(view.label(r).contains("<head>")).map: _ =>
            check(!view.field.exists(_.getAttribute("aria-invalid") == "true"), "the field still has the invalid mark")

  test("a selected HTML table cell shows its port name, and a commit renames it and moves its arrow"):
    withToolbar("port-name-html", html): view =>
      view.selectCell(t, List(0, 0))
      settled(view.field.isDefined).flatMap: _ =>
        check(view.fieldValue == "p0", s"the field shows '${view.fieldValue}'")
        view.commit("q0")
        settled(view.label(t).contains("port=\"q0\"")).map: _ =>
          check(view.arrow("a", "t").drawnTargetArrowPort.cell.contains("q0"), s"the arrow is at ${view.arrow("a", "t").drawnTargetPort}")

  test("key strokes in the HTML cell port field do not remove the port of its arrow"):
    withToolbar("port-name-html-strokes", html): view =>
      view.selectCell(t, List(0, 0))
      settled(view.field.isDefined).flatMap: _ =>
        view.type_("p")
        view.type_("")
        view.type_("p0")
        pause().map: _ =>
          check(view.label(t).contains("port=\"p0\""), s"a key stroke changed the label: ${view.label(t)}")
          check(view.arrow("a", "t").drawnTargetArrowPort.cell.contains("p0"), s"a key stroke moved the arrow to ${view.arrow("a", "t").drawnTargetPort}")

  test("an HTML cell name that another cell of the table uses is refused"):
    withToolbar("port-name-html-duplicate", html): view =>
      view.selectCell(t, List(0, 0))
      settled(view.field.isDefined).flatMap: _ =>
        val before = view.label(t)
        view.commit("p1")
        settled(view.field.exists(_.getAttribute("aria-invalid") == "true")).map: _ =>
          check(view.label(t) == before, s"the refused name changed the label: ${view.label(t)}")
          check(view.arrow("a", "t").drawnTargetArrowPort.cell.contains("p0"), s"the arrow moved to ${view.arrow("a", "t").drawnTargetPort}")

  test("the HTML cell card has no second Port name row"):
    withToolbar("port-name-html-one-row", html): view =>
      view.selectCell(t, List(0, 0))
      settled(view.field.isDefined).map: _ =>
        def count(attr: String) = view.box.querySelectorAll(s"[data-gx-attr='$attr']").length
        val (rows, paddings)    = Menus.withEachCard(view.box)((count("port"), count("cellpadding"))).unzip
        check(paddings.sum == 1, s"the card of the cell did not open: $paddings")
        check(rows.sum == 0, s"the toolbar has ${rows.sum} Port name rows besides the field")
