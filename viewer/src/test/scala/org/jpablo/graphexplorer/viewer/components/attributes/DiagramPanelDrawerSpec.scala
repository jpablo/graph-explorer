package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The Diagram panel follows the drawer, not the source language (ADR 0005, "What the UI does").
  *
  * The panel has the Graphviz rows and the Mermaid rows, and each row hides when it has no effect:
  *   - (a) A Mermaid flowchart that Mermaid draws shows the title, the direction and the Mermaid rows (theme, font,
  *     font size, background). The Engine row offers Manual and Automatic.
  *   - (b) The same flowchart in the Manual mode shows the title only: Graphviz draws it, Graphviz does not read the
  *     Mermaid rows, and the flowchart does not keep the Graphviz rows.
  *   - (c) A DOT source with the Mermaid renderer shows the title, the direction and the Mermaid rows, and hides the
  *     Graphviz layout rows.
  *   - (d) A DOT source that Graphviz draws shows the Graphviz rows, and hides the Mermaid rows.
  */
class DiagramPanelDrawerSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "DiagramPanelDrawerSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val flowchart = "flowchart LR\n  a[A] --> b[B]\n  a --> c[C]\n"
  private val dot       = "digraph G {\n  a -> b\n  a -> c\n}"

  private val mermaidRows  = List("mermaid_theme", "mermaid_fontFamily", "mermaid_fontSize", "mermaid_background")
  private val graphvizRows = List("labelloc", "labeljust", "ranksep", "nodesep", "pad", "splines", "fan", "crossings", "bgcolor", "graphtype")
  private val gapRows      = List("gapwidth", "gapopacity", "gapgroups")

  private final class Panel(val state: ViewerState, val box: dom.html.Element):
    private def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))

    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)

    def shownOf(attrs: List[String]): List[String] = attrs.filter(shown)

    /** The values of the Engine select. */
    def engines: List[String] =
      Option(box.querySelector(".gx-engine-select")).filter(_.closest(".hidden") == null).toList.flatMap: s =>
        val select = s.asInstanceOf[dom.html.Select]
        (0 until select.options.length).map(i => select.options(i).value).toList

    def html: String = box.innerHTML.take(1200)

  private def withPanel(name: String, source: String)(body: Panel => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        def parsed = state.loadStatus.now() == DiagramLoadStatus.Ready && state.fullGraphNow().nodeIds.contains(NodeId("a"))
        Waits
          .settle(parsed, timeoutMs = 10000)
          .flatMap: _ =>
            check(parsed, s"precondition: the parse did not end. The status is ${state.loadStatus.now()}")
            // As RightPanel mounts the panel.
            val root = render(box, div(InspectorPane(state)))
            body(Panel(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  test("(a) a Mermaid flowchart that Mermaid draws shows the Mermaid rows and hides the Graphviz rows"):
    withPanel("drawer-flow-mermaid", flowchart): p =>
      settled(p.shown("mermaid_theme")).map: _ =>
        check(p.shown("label") && p.shown("rankdir"), s"the title or the direction is hidden: ${p.html}")
        check(p.shownOf(mermaidRows) == mermaidRows, s"the Mermaid rows that show: ${p.shownOf(mermaidRows)}")
        check(p.shownOf(graphvizRows).isEmpty, s"these Graphviz rows show: ${p.shownOf(graphvizRows)}")
        check(p.engines == List("manual", "auto"), s"the Engine select offers ${p.engines}")

  test("(b) the same flowchart in the Manual mode shows the title only, and the Engine row"):
    withPanel("drawer-flow-manual", flowchart): p =>
      settled(p.shown("mermaid_theme")).flatMap: _ =>
        p.state.freezeLayout()
        settled(!p.shown("mermaid_theme") && !p.shown("rankdir")).map: _ =>
          check(p.shown("label"), s"the title is hidden in the Manual mode: ${p.html}")
          check(!p.shown("rankdir"), "the direction shows in the Manual mode")
          check(p.shownOf(mermaidRows).isEmpty, s"these Mermaid rows show in the Manual mode: ${p.shownOf(mermaidRows)}")
          check(p.shownOf(graphvizRows).isEmpty, s"these Graphviz rows show in the Manual mode: ${p.shownOf(graphvizRows)}")
          check(p.engines == List("manual", "auto"), s"the Engine select offers ${p.engines}")

  test("(b') the same flowchart with the Graphviz renderer shows the title and the direction only"):
    withPanel("drawer-flow-graphviz", flowchart): p =>
      settled(p.shown("mermaid_theme")).flatMap: _ =>
        p.state.metadata.renderer.set(Some("graphviz"))
        settled(!p.shown("mermaid_theme")).map: _ =>
          check(p.shown("label") && p.shown("rankdir"), s"the title or the direction is hidden: ${p.html}")
          check(p.shownOf(mermaidRows).isEmpty, s"these Mermaid rows show with Graphviz: ${p.shownOf(mermaidRows)}")
          check(p.shownOf(graphvizRows).isEmpty, s"these Graphviz rows show for a flowchart: ${p.shownOf(graphvizRows)}")

  test("(c) a DOT source with the Mermaid renderer shows the Mermaid rows and hides the Graphviz layout rows"):
    withPanel("drawer-dot-mermaid", dot): p =>
      settled(p.shown("ranksep")).flatMap: _ =>
        p.state.metadata.renderer.set(Some("mermaid"))
        settled(p.shown("mermaid_theme") && !p.shown("ranksep")).map: _ =>
          check(p.shown("label") && p.shown("rankdir"), s"the title or the direction is hidden: ${p.html}")
          check(p.shownOf(mermaidRows) == mermaidRows, s"the Mermaid rows that show: ${p.shownOf(mermaidRows)}")
          check(p.shownOf(graphvizRows).isEmpty, s"these Graphviz rows show with Mermaid: ${p.shownOf(graphvizRows)}")
          check(p.engines == List("manual", "auto"), s"the Engine select offers ${p.engines}")

  test("(c') the options of the gaps show when the crossings have gaps"):
    withPanel("drawer-dot-gaps", dot.replace("{", "{\n  crossings=gap")): p =>
      settled(p.shown("gapwidth")).map: _ =>
        check(p.shownOf(gapRows) == gapRows, s"the options of the gaps that show: ${p.shownOf(gapRows)}")

  test("(d) a DOT source that Graphviz draws shows the Graphviz rows and hides the Mermaid rows"):
    withPanel("drawer-dot-graphviz", dot): p =>
      settled(p.shown("ranksep")).map: _ =>
        // The source has no title, so the two rows of the title hide.
        val expected = graphvizRows.filterNot(Set("labelloc", "labeljust"))
        check(p.shownOf(expected) == expected, s"the Graphviz rows that show: ${p.shownOf(expected)}")
        check(p.shownOf(mermaidRows).isEmpty, s"these Mermaid rows show with Graphviz: ${p.shownOf(mermaidRows)}")
        check(p.shownOf(gapRows).isEmpty, s"these options of the gaps show with no gap: ${p.shownOf(gapRows)}")
        check(p.engines.take(2) == List("manual", "dot") && p.engines.contains("neato"), s"the Engine select offers ${p.engines}")
