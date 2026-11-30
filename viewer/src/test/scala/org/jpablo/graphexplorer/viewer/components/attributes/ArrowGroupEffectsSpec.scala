package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.graph.ViewerGraphElements
import org.jpablo.graphexplorer.viewer.models.{AttributeUpdates, ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The arrow and group toolbars read the effects of the settings (ADR 0005, "Arrows" and "Groups"). A row with no
  * effect hides, and a card with no row hides with its rows.
  *
  *   - The Squarified treemap engine (patchwork) draws no arrows: an arrow shows no arrow rows.
  *   - Only the Hierarchical engine reads the constraint: neato hides Constraint and Weight.
  *   - The font of an arrow needs text. A selection of an arrow with a label and an arrow with none shows the font,
  *     with a note.
  *   - The Radial engine (twopi) draws no group box: a group shows no rows.
  *   - A group that is not a cluster has no box, and the Hierarchical engine reads its rank.
  *   - Mermaid draws the label, the paint, the font, the stroke and the ends of an arrow.
  */
class ArrowGroupEffectsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ArrowGroupEffectsSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val arrowRows = List(
    "color", "style", "penwidth", "dir", "arrowtail", "arrowhead", "fontcolor", "fontname", "fontsize", "decorate",
    "constraint", "weight", "arrowsize", "xlabel", "URL", "tailport", "headport"
  )
  private val arrowCards = List("arrow-border-attributes", "arrow-font-attributes", "extra-arrow-attributes")

  private val groupRows = List(
    "cornerstyle", "fillcolor", "pencolor", "borderstyle", "penwidth", "labelloc", "labeljust", "fontcolor", "fontname",
    "fontsize", "invisiblestyle", "cluster", "rank", "URL"
  )
  private val boxRows = List("cornerstyle", "fillcolor", "pencolor", "borderstyle", "penwidth", "invisiblestyle", "URL")

  private final class View(val state: ViewerState, val box: dom.html.Element):
    def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))

    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)

    def cardShown(id: String): Boolean = Option(box.querySelector(s"#$id")).exists(_.closest(".hidden") == null)
    def note(attr: String): Option[String] =
      rowOf(attr).flatMap(r => Option(r.querySelector(".gx-row-note"))).map(_.textContent)
    def shownRows(attrs: List[String]): List[String] = attrs.filter(shown)

    /** The arrow from `source` to `target`. */
    def arrow(source: String, target: String): ElementId =
      state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).map(_.id)
        .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $source -> $target"))
    def group: ElementId =
      state.fullGraphNow().groups.keys.find(_ != ViewerGraphElements.defaultRootId)
        .getOrElse(throw AssertionError(s"[$checkPrefix] no group"))
    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))

  private def withToolbar(name: String, source: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId("a")) && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            val root = render(box, AttributesToolbar(Signal.fromValue("d"), Commands(state, RouterCommands(Router())), state))
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def settled(condition: => Boolean): Future[Unit] = Waits.settle(condition, timeoutMs = 10000)

  test("the Squarified treemap engine draws no arrows: an arrow shows no arrow rows and no cards"):
    withToolbar("effects-arrow-patchwork", "digraph G {\n  layout=patchwork\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.select(view.arrow("a", "b"))
      // The reset button shows when the toolbar is ready.
      settled(view.box.querySelector("[title='Reset all attributes']") != null).flatMap(_ => settled(view.shownRows(arrowRows).isEmpty)).map: _ =>
        check(view.shownRows(arrowRows).isEmpty, s"patchwork shows the arrow rows ${view.shownRows(arrowRows)}")
        arrowCards.foreach(id => check(!view.cardShown(id), s"patchwork shows the card $id"))

  test("neato hides Constraint and Weight on an arrow, and the Hierarchical engine shows them again"):
    withToolbar("effects-arrow-neato", "digraph G {\n  layout=neato\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.select(view.arrow("a", "b"))
      settled(view.shown("color")).flatMap: _ =>
        check(!view.shown("constraint"), "neato shows Constraint")
        check(!view.shown("weight"), "neato shows Weight")
        check(view.shown("tailport") && view.shown("arrowsize"), "neato hides the ports or the arrow size")
        view.state.diagramAttributesUpdates.set(AttributeUpdates.of(Layout -> Layout.dot))
        settled(view.shown("constraint")).map: _ =>
          check(view.shown("constraint"), "the Hierarchical engine hides Constraint")
          check(view.shown("weight"), "the Hierarchical engine hides Weight")

  test("an arrow with no label hides the font; a selection of an arrow with a label and one with none shows it, with a note"):
    withToolbar("effects-arrow-font", "digraph G {\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.select(view.arrow("b", "c"))
      settled(view.shown("color")).flatMap: _ =>
        List("fontcolor", "fontname", "fontsize", "decorate").foreach(a => check(!view.shown(a), s"an arrow with no label shows $a"))
        check(!view.cardShown("arrow-font-attributes"), "an arrow with no label shows the font card")
        view.select(view.arrow("a", "b"), view.arrow("b", "c"))
        settled(view.note("fontname").isDefined).map: _ =>
          check(view.shown("fontname"), "a selection with one label hides the font")
          check(view.cardShown("arrow-font-attributes"), "a selection with one label hides the font card")
          val note = view.note("fontname").getOrElse("")
          check(note.contains("No effect on 1 of 2"), s"the note is '$note'")

  test("the Radial engine draws no group box: a group shows no group rows and no cards"):
    withToolbar("effects-group-twopi", "digraph G {\n  layout=twopi\n  subgraph cluster_k { label=\"K\"; a; b }\n  a -> b\n  b -> c\n}"): view =>
      view.select(view.group)
      settled(view.box.querySelector("[title='Reset all attributes']") != null).flatMap(_ => settled(view.shownRows(groupRows).isEmpty)).map: _ =>
        check(view.shownRows(groupRows).isEmpty, s"twopi shows the group rows ${view.shownRows(groupRows)}")
        List("group-border-attributes", "group-font-attributes", "extra-group-attributes")
          .foreach(id => check(!view.cardShown(id), s"twopi shows the card $id"))

  test("a group that is not a cluster hides the box rows and shows Rank; a cluster with a title shows them"):
    withToolbar("effects-group-plain", "digraph G {\n  subgraph k { a; b }\n  subgraph cluster_m { label=\"M\"; c }\n  a -> b\n  b -> c\n}"): view =>
      val groups = view.state.fullGraphNow().groups.keys.filter(_ != ViewerGraphElements.defaultRootId).toList
      val plain  = groups.find(_.value.contains("k")).getOrElse(throw AssertionError(s"no group k in $groups"))
      val boxed  = groups.find(_.value.contains("m")).getOrElse(throw AssertionError(s"no group m in $groups"))
      view.select(plain)
      settled(view.shown("rank")).flatMap: _ =>
        check(view.shownRows(boxRows).isEmpty, s"a group that is not a cluster shows ${view.shownRows(boxRows)}")
        check(view.shown("cluster"), "a group that is not a cluster hides Cluster")
        view.select(boxed)
        settled(view.shown("fillcolor")).map: _ =>
          check(view.shownRows(boxRows) == boxRows, s"a cluster hides ${boxRows.filterNot(view.shown)}")
          check(view.shown("fontname") && view.shown("labeljust"), "a cluster with a title hides the title rows")
          check(!view.shown("rank"), "a cluster shows Rank")

  test("a Mermaid flowchart arrow shows only the rows that Mermaid draws"):
    withToolbar("effects-arrow-mermaid", "flowchart LR\n  a -->|L| b\n  b --> c\n"): view =>
      view.select(view.arrow("a", "b"))
      settled(view.shown("color")).map: _ =>
        val drawn = List("color", "style", "penwidth", "dir", "arrowtail", "arrowhead", "fontcolor", "fontname", "fontsize")
        check(drawn.forall(view.shown), s"Mermaid hides ${drawn.filterNot(view.shown)}")
        val notDrawn = arrowRows.filterNot(drawn.contains)
        check(view.shownRows(notDrawn).isEmpty, s"Mermaid shows ${view.shownRows(notDrawn)}")
