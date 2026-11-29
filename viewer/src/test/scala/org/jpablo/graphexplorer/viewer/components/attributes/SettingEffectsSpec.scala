package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.components.attributes.views.DiagramAttributesViews
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The panels read the effects of the settings from the state (ADR 0005, "The first slice").
  *
  *   - A DOT diagram in the Manual mode shows Direction, Rank gap and Routing disabled, with the reason.
  *   - A set `rankdir` in the Manual mode shows the inactive mark, and no Remove button.
  *   - A node with `shape=ellipse` shows Sides and Orientation disabled.
  *   - A selection of a box and an ellipse keeps Orientation enabled, with a note.
  */
class SettingEffectsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "SettingEffectsSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val diagram = "digraph G {\n  rankdir=LR\n  a -> b\n  a -> c\n}"
  private val shapes  = "digraph G {\n  a [shape=ellipse]\n  b [shape=box]\n  c [shape=hexagon]\n  a -> b\n  b -> c\n}"

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def row(attr: String): dom.Element =
      Option(box.querySelector(s"[data-gx-attr='$attr']")).getOrElse(fail(s"no $attr row: ${box.innerHTML.take(800)}"))
    def disabled(attr: String): Boolean = row(attr).getAttribute("aria-disabled") == "true"
    def reason(attr: String): String    = Option(row(attr).querySelector(".gx-row-reason")).fold("")(_.textContent)
    def has(attr: String, sel: String): Boolean = row(attr).querySelector(sel) != null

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

  test("the Manual mode disables Direction, Rank gap and Routing with the reason, and keeps Background"):
    withView("effects-manual", diagram)(s => div(DiagramAttributesViews.forFormat(DiagramFormat.DOT, s))): view =>
      check(!view.disabled("rankdir"), "Direction is disabled before the Manual mode")
      view.state.freezeLayout()
      settled(view.disabled("rankdir")).map: _ =>
        List("rankdir", "ranksep", "splines").foreach: attr =>
          check(view.disabled(attr), s"$attr is not disabled in the Manual mode")
          check(view.reason(attr).contains("Manual mode"), s"$attr shows the reason '${view.reason(attr)}'")
        check(!view.disabled("bgcolor"), "Background is disabled in the Manual mode")
        // The source sets rankdir: the row shows the inactive mark, and no Remove button (the fix is Arrange).
        check(view.has("rankdir", ".gx-inactive-mark"), "the set rankdir has no inactive mark")
        check(!view.has("rankdir", "button.gx-remove-inactive"), "the suspended rankdir has a Remove button")

  test("a node with shape=ellipse shows Sides and Orientation disabled"):
    withView("effects-ellipse", shapes)(s => AttributesToolbar(Signal.fromValue("d"), Commands(s, RouterCommands(Router())), s)): view =>
      view.state.selection.set(ElementIds.from(NodeId("a")))
      settled(view.box.querySelector("[data-gx-attr='orientation']") != null).map: _ =>
        check(view.disabled("orientation"), "Orientation is enabled on an ellipse")
        check(view.disabled("sides"), "Sides is enabled on an ellipse")
        check(view.reason("orientation").contains("ellipse"), s"the reason is '${view.reason("orientation")}'")
        check(!view.disabled("fillcolor"), "Fill is disabled on an ellipse")

  test("a selection of a box and an ellipse keeps Orientation enabled, with a note; a box and a hexagon need no note"):
    withView("effects-selection", shapes)(s => AttributesToolbar(Signal.fromValue("d"), Commands(s, RouterCommands(Router())), s)): view =>
      view.state.selection.set(ElementIds(Set(NodeId("a"), NodeId("b"))))
      settled(view.box.querySelector("[data-gx-attr='orientation'] .gx-row-note") != null).flatMap: _ =>
        check(!view.disabled("orientation"), "Orientation is disabled on a box and an ellipse")
        val note = view.row("orientation").querySelector(".gx-row-note").textContent
        check(note.contains("No effect on 1 of 2"), s"the note is '$note'")
        view.state.selection.set(ElementIds(Set(NodeId("b"), NodeId("c"))))
        settled(view.box.querySelector("[data-gx-attr='orientation'] .gx-row-note") == null).map: _ =>
          check(!view.disabled("orientation"), "Orientation is disabled on a box and a hexagon")
