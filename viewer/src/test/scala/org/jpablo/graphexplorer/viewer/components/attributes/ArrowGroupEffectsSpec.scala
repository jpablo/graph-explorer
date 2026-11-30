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
  private val arrowCards =
    List("arrow-border-attributes", "arrow-port-attributes", "arrow-font-attributes", "extra-arrow-attributes")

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

    /** The values of the options that the menus of the row `attr` show. */
    def offered(attr: String): List[String] =
      rowOf(attr).toList.flatMap: r =>
        val all = r.querySelectorAll("li > [data-gx-option]")
        (0 until all.length).map(all(_)).filter(_.closest(".hidden") == null).map(_.getAttribute("data-gx-option")).toList

    /** The options of the row `attr` that show, with the kind of their preview: "mermaid" for a preview of what Mermaid
      * draws, "graphviz" for another preview.
      */
    def previews(attr: String): List[(String, String)] =
      rowOf(attr).toList.flatMap: r =>
        val all = r.querySelectorAll("li > [data-gx-option]")
        (0 until all.length).map(all(_)).filter(_.closest(".hidden") == null).map: o =>
          val kind = if o.querySelector(".mermaid-arrow-preview") != null then "mermaid" else "graphviz"
          o.getAttribute("data-gx-option") -> kind
        .toList

    /** The section separators and the Reset button that show. */
    def separators: Int =
      val all = box.querySelectorAll(".attr-cluster-sep")
      (0 until all.length).count(i => all(i).closest(".hidden") == null && dom.window.getComputedStyle(all(i)).display != "none")
    def resetShown: Boolean =
      Option(box.querySelector("[title='Reset all attributes']")).exists(_.closest(".hidden") == null)
    def ready: Boolean = box.querySelector(".horizontal-attributes-view") != null

    /** The names of the options of the menu of the Corner row. */
    def cornerOptions: List[String] =
      rowOf("cornerstyle").toList.flatMap: r =>
        val all = r.querySelectorAll("ul.menu li > a[title]")
        (0 until all.length).map(all(_).getAttribute("title")).toList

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
      settled(view.ready).flatMap(_ => settled(view.shownRows(arrowRows).isEmpty && !view.resetShown)).map: _ =>
        check(view.shownRows(arrowRows).isEmpty, s"patchwork shows the arrow rows ${view.shownRows(arrowRows)}")
        arrowCards.foreach(id => check(!view.cardShown(id), s"patchwork shows the card $id"))
        // No row shows, so the bar shows no separator and no Reset button.
        check(view.separators == 0, s"patchwork shows ${view.separators} separators")
        check(!view.resetShown, "patchwork shows the Reset button")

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
      settled(view.ready).flatMap(_ => settled(view.shownRows(groupRows).isEmpty && !view.resetShown)).map: _ =>
        check(view.shownRows(groupRows).isEmpty, s"twopi shows the group rows ${view.shownRows(groupRows)}")
        List("group-border-attributes", "group-font-attributes", "extra-group-attributes")
          .foreach(id => check(!view.cardShown(id), s"twopi shows the card $id"))
        check(view.separators == 0, s"twopi shows ${view.separators} separators")
        check(!view.resetShown, "twopi shows the Reset button")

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

  test("a Mermaid flowchart arrow offers one end for each Mermaid mark and one stroke for each Mermaid stroke"):
    withToolbar("effects-arrow-mermaid-options", "flowchart LR\n  a -->|L| b\n  b --> c\n"): view =>
      view.select(view.arrow("a", "b"))
      settled(view.shown("arrowhead") && view.offered("arrowhead").nonEmpty).map: _ =>
        check(view.offered("arrowhead") == List("none", "vee", "dot", "tee"), s"the heads are ${view.offered("arrowhead")}")
        check(view.offered("arrowtail") == List("none", "normal", "dot", "tee"), s"the tails are ${view.offered("arrowtail")}")
        check(view.offered("style") == List("solid", "dashed", "bold", "invis"), s"the strokes are ${view.offered("style")}")

  test("a DOT arrow drawn by Graphviz offers each end and each stroke"):
    withToolbar("effects-arrow-dot-options", "digraph G {\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.select(view.arrow("a", "b"))
      settled(view.shown("arrowhead") && view.offered("arrowhead").nonEmpty).map: _ =>
        check(view.offered("arrowhead").size == 15, s"the heads are ${view.offered("arrowhead")}")
        check(view.offered("arrowtail").size == 15, s"the tails are ${view.offered("arrowtail")}")
        check(view.offered("style").size == 6, s"the strokes are ${view.offered("style")}")

  test("a DOT arrow drawn by Mermaid offers only the ends that Mermaid draws: odot and box go"):
    withToolbar("effects-arrow-dot-mermaid", "digraph G {\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.state.metadata.renderer.set(Some("mermaid"))
      view.select(view.arrow("a", "b"))
      settled(view.shown("arrowhead") && !view.offered("arrowhead").contains("odot")).map: _ =>
        check(view.offered("arrowhead") == List("none", "vee", "dot", "tee"), s"the heads are ${view.offered("arrowhead")}")
        check(!view.offered("arrowtail").contains("box"), s"the tails are ${view.offered("arrowtail")}")

  test("with Mermaid, the Head, Tail and Style options show what Mermaid draws; with Graphviz, the Graphviz glyphs"):
    withToolbar("effects-arrow-mermaid-previews", "digraph G {\n  a -> b [label=\"L\"]\n  b -> c\n}"): view =>
      view.state.metadata.renderer.set(Some("mermaid"))
      view.select(view.arrow("a", "b"))
      settled(view.shown("arrowhead") && view.offered("arrowhead").size == 4).flatMap: _ =>
        check(view.offered("arrowhead").size == 4, s"precondition: Mermaid offers the heads ${view.offered("arrowhead")}")
        for attr <- List("arrowhead", "arrowtail", "style") do
          // The invisible stroke draws nothing in Mermaid: its option keeps the "no line" icon.
          val wrong = view.previews(attr).filter((v, kind) => kind != "mermaid" && v != "invis")
          check(wrong.isEmpty, s"with Mermaid, these $attr options show no Mermaid preview: $wrong")
        view.state.metadata.renderer.set(Some("graphviz"))
        settled(view.offered("arrowhead").size == 15).map: _ =>
          for attr <- List("arrowhead", "arrowtail", "style") do
            val wrong = view.previews(attr).filter(_._2 == "mermaid")
            check(wrong.isEmpty, s"with Graphviz, these $attr options show a Mermaid preview: $wrong")

  test("a node in the 3D view shows no row, no separator and no Reset button"):
    withToolbar("effects-node-3d", "digraph G {\n  a -> b\n}"): view =>
      // The 3D switches persist in the settings of the viewer, so the test turns them off again at the end.
      view.state.enable3D.set(true)
      view.state.view3D.set(true)
      view.state.selection.set(ElementIds.from(NodeId("a")))
      val checks = settled(view.ready).flatMap(_ => settled(!view.resetShown)).map: _ =>
        val nodeRows = List("shape", "cornerstyle", "fillcolor", "color", "borderstyle", "fontcolor", "fontname", "sides")
        check(view.shownRows(nodeRows).isEmpty, s"the 3D view shows ${view.shownRows(nodeRows)}")
        List("nodes-border-attributes", "nodes-font-attributes", "extra-node-attributes")
          .foreach(id => check(!view.cardShown(id), s"the 3D view shows the card $id"))
        check(view.separators == 0, s"the 3D view shows ${view.separators} separators")
        check(!view.resetShown, "the 3D view shows the Reset button")
      checks.transform: outcome =>
        view.state.view3D.set(false)
        view.state.enable3D.set(false)
        outcome

  test("an ellipse offers the diagonals but not the rounded corners; a box offers both"):
    withToolbar("effects-node-corner", "digraph G {\n  a [shape=ellipse]\n  b [shape=box]\n  a -> b\n}"): view =>
      view.state.selection.set(ElementIds.from(NodeId("a")))
      settled(view.shown("cornerstyle") && view.cornerOptions.nonEmpty && !view.cornerOptions.contains("Rounded")).flatMap: _ =>
        check(view.cornerOptions == List("Normal", "Diagonals"), s"an ellipse offers ${view.cornerOptions}")
        view.state.selection.set(ElementIds.from(NodeId("b")))
        settled(view.cornerOptions.contains("Rounded")).map: _ =>
          check(view.cornerOptions == List("Normal", "Rounded", "Diagonals"), s"a box offers ${view.cornerOptions}")
