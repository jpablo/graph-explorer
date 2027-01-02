package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The panels read the effects of the settings from the state (ADR 0005, "The first slice", with the decision of
  * 2026-11-29: a row with no effect hides).
  *
  *   - A DOT diagram in the Manual mode hides Direction, Rank gap and Routing. The source sets `rankdir`: the row hides
  *     too, and the value stays in the source. The automatic layout shows the rows again.
  *   - A node with `shape=ellipse` hides Sides and Orientation.
  *   - A selection of a box and an ellipse shows Orientation, with a note.
  *   - A neato diagram shows Overlap. The Hierarchical engine and the Manual mode hide it.
  */
class SettingEffectsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "SettingEffectsSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val diagram = "digraph G {\n  rankdir=LR\n  a -> b\n  a -> c\n}"
  private val neato   = "digraph G {\n  layout=neato\n  a -> b\n  a -> c\n}"
  private val shapes  = "digraph G {\n  a [shape=ellipse]\n  b [shape=box]\n  c [shape=hexagon]\n  a -> b\n  b -> c\n}"

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))
    /** Reads the row `attr`. When the row is in a card of the bar, the card is open during the read. */
    private def inRow[A](attr: String)(read: dom.Element => A): Option[A] =
      Menus.inCards(box, s"[data-gx-attr='$attr']")(read)
    def row(attr: String): dom.Element =
      rowOf(attr).getOrElse(throw AssertionError(s"no $attr row: ${box.innerHTML.take(800)}"))
    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = inRow(attr)(_.closest(".hidden") == null).contains(true)
    /** Pick `value` in the Engine select, as a person does. */
    def pickEngine(value: String): Unit =
      val select = Option(box.querySelector(".gx-engine-select"))
        .getOrElse(throw AssertionError(s"no Engine select: ${box.innerHTML.take(400)}"))
        .asInstanceOf[dom.html.Select]
      state.history.markGesture()
      select.value = value
      select.dispatchEvent(new dom.Event("change", scala.scalajs.js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))
    def note(attr: String): Option[String] =
      inRow(attr)(r => Option(r.querySelector(".gx-row-note")).map(_.textContent)).flatten

  private def withView(name: String, source: String)(mount: ViewerState => com.raquo.laminar.nodes.ReactiveElement.Base)(
      body: View => Future[Unit]
  ): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId("a")) && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            val root = render(box, mount(state))
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  test("the Manual mode hides Direction, Rank gap and Routing, also a set rankdir, and keeps Background"):
    withView("effects-manual", diagram)(s => div(InspectorPane(s))): view =>
      check(view.shown("rankdir"), "Direction is hidden before the Manual mode")
      view.state.freezeLayout()
      settled(!view.shown("rankdir")).flatMap: _ =>
        List("rankdir", "ranksep", "splines").foreach: attr =>
          check(!view.shown(attr), s"$attr shows in the Manual mode")
        check(view.shown("bgcolor"), "Background is hidden in the Manual mode")
        check(view.box.querySelector(".gx-inactive-mark, button.gx-remove-inactive, .gx-row-reason") == null, "the panel shows an old mark")
        // The row hides, but the value stays in the source.
        check(view.state.sourceText.now().contains("rankdir=LR"), s"the source lost rankdir: ${view.state.sourceText.now()}")
        view.state.arrangeLayout()
        settled(view.shown("rankdir")).map: _ =>
          List("rankdir", "ranksep", "splines").foreach: attr =>
            check(view.shown(attr), s"$attr is hidden after the automatic layout comes back")

  test("a node with shape=ellipse hides Sides and Orientation"):
    withView("effects-ellipse", shapes)(s => AttributesToolbar(Signal.fromValue("d"), Commands(s, RouterCommands(Router())), s)): view =>
      view.state.selection.set(ElementIds.from(NodeId("a")))
      settled(view.shown("fillcolor") && !view.shown("orientation") && !view.shown("sides")).map: _ =>
        check(view.shown("fillcolor"), "Fill is hidden on an ellipse")
        check(view.shown("peripheries"), "the card More attributes does not open on an ellipse")
        check(!view.shown("orientation"), "Orientation shows on an ellipse")
        check(!view.shown("sides"), "Sides shows on an ellipse")
        check(view.box.querySelector(".gx-inactive-mark, button.gx-remove-inactive, .gx-row-reason") == null, "the toolbar shows an old mark")

  test("a selection of a box and an ellipse shows Orientation, with a note; a box and a hexagon need no note"):
    withView("effects-selection", shapes)(s => AttributesToolbar(Signal.fromValue("d"), Commands(s, RouterCommands(Router())), s)): view =>
      view.state.selection.set(ElementIds(Set(NodeId("a"), NodeId("b"))))
      settled(view.note("orientation").isDefined).flatMap: _ =>
        check(view.shown("orientation"), "Orientation is hidden on a box and an ellipse")
        val note = view.note("orientation").getOrElse("")
        check(note.contains("No effect on 1 of 2"), s"the note is '$note'")
        view.state.selection.set(ElementIds(Set(NodeId("b"), NodeId("c"))))
        settled(view.note("orientation").isEmpty).map: _ =>
          check(view.shown("orientation"), "Orientation is hidden on a box and a hexagon")
          check(view.note("orientation").isEmpty, "a box and a hexagon have a note")

  test("a neato diagram shows Overlap with the values that work; the Hierarchical engine and the Manual mode hide it"):
    withView("effects-overlap", neato)(s => div(InspectorPane(s))): view =>
      settled(view.shown("overlap")).flatMap: _ =>
        check(view.shown("overlap"), "Overlap is hidden in a neato diagram")
        val options = view.row("overlap").querySelectorAll("option").toList.map(_.textContent.trim)
        check(options.contains("Allow overlaps"), s"the Overlap options are $options")
        check(!options.exists(_.contains("(default)")), s"the Overlap options are $options")
        check(options.contains("Remove overlaps"), s"the Overlap options are $options")
        check(!options.exists(o => o.contains("compress") || o.contains("prism")), s"the Overlap options are $options")
        view.pickEngine("dot")
        settled(!view.shown("overlap")).flatMap: _ =>
          check(!view.shown("overlap"), "Overlap shows with the Hierarchical engine")
          check(view.shown("nodesep"), "Node gap is hidden with the Hierarchical engine")
          view.pickEngine("neato")
          settled(view.shown("overlap")).flatMap: _ =>
            check(view.shown("overlap"), "Overlap is hidden after neato comes back")
            view.state.freezeLayout()
            settled(!view.shown("overlap")).map: _ =>
              check(!view.shown("overlap"), "Overlap shows in the Manual mode")

  test("with no Overlap value, the row shows what the engine does: neato allows the overlaps, and fdp removes them"):
    withView("effects-overlap-default", neato)(s => div(InspectorPane(s))): view =>
      def selected: String =
        Option(view.row("overlap").querySelector("select")).map(_.asInstanceOf[dom.html.Select]).flatMap: sel =>
          Option.when(sel.selectedIndex >= 0)(sel.options(sel.selectedIndex).textContent.trim)
        .getOrElse("")
      settled(view.shown("overlap") && selected.nonEmpty).flatMap: _ =>
        check(selected == "Default (allow overlaps)", s"neato shows '$selected'")
        view.pickEngine("fdp")
        settled(selected.contains("fdp")).map: _ =>
          check(selected == "Default (fdp removes)", s"fdp shows '$selected'")
          check(!view.state.sourceText.now().contains("overlap"), s"the source has an overlap value: ${view.state.sourceText.now()}")
