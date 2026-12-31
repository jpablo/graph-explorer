package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputAttribute
import org.jpablo.graphexplorer.viewer.components.attributes.views.KindRows
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{CornerStyle, FillColor, Label, Rankdir, Shape}
import org.jpablo.graphexplorer.viewer.models.{AttributeId, ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.state.{ThumbnailRenderer, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The parts of the app that must read the drawn graph of a diagram with a notation (ADR 0006): the graph with the
  * looks. Before the fixes, each one read the source, so it disagreed with the canvas.
  */
class NotationAppSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "NotationAppSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val Types =
    """digraph G {
      |  notation="type-hierarchy"
      |  subgraph cluster_p { kind="package"; label="p"; A [kind="trait"]; B [kind="class"] }
      |  O [kind="object"]
      |  B -> A [kind="extends"]
      |  A -> O [kind="self-type"]
      |}
      |""".stripMargin

  /** A state for `source`, after its first parse. */
  private def withState(name: String, source: String = Types)(body: (ViewerState, ManualOwner) => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.contains(NodeId("O"))).flatMap(_ => body(state, owner))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  test("the direction of the new-arrow handle is the direction that the notation draws"):
    withState("notation-app-rankdir"): (state, _) =>
      same(state.graphRankDirNow(), Rankdir.BT, "the rankdir of the state")
      Future.unit

  test("the setting rules see the shape that the notation draws"):
    withState("notation-app-contexts"): (state, owner) =>
      val contexts = state.elementContexts(ElementIds(Set(NodeId("O")))).observe(using owner).now()
      check(contexts.headOption.flatMap(_.shape).contains(Shape.ellipse), s"the context of an object: $contexts")
      Future.unit

  test("the rows of a node with its own style show the drawing, and not the look of its kind"):
    val source = """digraph G { notation="type-hierarchy"; O [kind="trait", style="dashed"]; T [kind="trait"] }"""
    withState("notation-app-own-style", source): (state, owner) =>
      def shown(node: String, attrId: AttributeId): (String, Option[String]) =
        val row = AttributeRow
          .inline(KindRows.of(state, Kind.Node, ElementIds(Set(NodeId(node)))))
          .collectFirst { case r: InputAttribute if r.attrId.value == attrId.value => r }
          .getOrElse(throw AssertionError(s"[$checkPrefix] no row ${attrId.value}"))
        (row.combineDefaultString.observe(using owner).now(), row.notationNote.observe(using owner).now())
      val note = Some("From the Type hierarchy notation.")
      same(shown("T", FillColor.attrId), ("#56B4E9", note), "the Fill row of a trait")
      same(shown("T", CornerStyle.attrId), ("rounded", note), "the Corner row of a trait")
      same(shown("O", FillColor.attrId), (FillColor.default.toString, None), "the Fill row of a trait with its own style")
      same(shown("O", CornerStyle.attrId), (CornerStyle.default.toString, None), "the Corner row of a trait with its own style")
      Future.unit

  test("the DOT export has the looks of the notation"):
    withState("notation-app-export"): (state, _) =>
      val text = state.dotExportText()
      check(text.contains("#56B4E9"), s"no fill of a trait in the export:\n$text")
      check(text.contains("BT"), s"no rankdir BT in the export:\n$text")
      Future.unit

  test("a collapsed package draws with the look of the package, as the panel shows it"):
    withState("notation-app-collapse"): (state, owner) =>
      val full   = state.fullGraphNow()
      val groups = full.groups.collect { case (id, g) if g.attributes.get(AttributeId("kind")).exists(_.toString == "package") => id }
      check(groups.size == 1, s"the source has no one package group: ${full.groups.keys}")
      val group = groups.head
      state.metadata.collapsedGroups.set(Set(group))
      val drawn = state.drawnGraph.observe(using owner)
      Waits
        .settle(drawn.now().nodeIds.exists(id => drawn.now().proxyOrigin(id).isDefined))
        .map: _ =>
          val g     = drawn.now()
          val proxy = g.nodeIds.find(id => g.proxyOrigin(id).isDefined).get
          val color = g.nodes(proxy).attributes.get(AttributeId("color")).map(_.toString)
          check(color.contains("#999999"), s"the box of the collapsed package has the color $color")
          val panel = state.notationLook(ElementIds(Set(proxy))).observe(using owner).now().single(AttributeId("color"))
          check(panel == color, s"the panel shows $panel, but the box draws $color")

  private def openDialog(state: ViewerState, element: ElementId, box: dom.Element) =
    render(box, EditLabelDialog(state))
    state.editingElementV.set(Some(element))

  test("OK in the Edit Label dialog with no change writes nothing"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    withState("notation-app-label-ok"): (state, _) =>
      val selfType = state.fullGraphNow().arrows.collectFirst { case (id, a) if a.source == NodeId("A") => id }.get
      openDialog(state, selfType, box)
      Waits
        .settle(box.querySelector("[data-gx-tab=source]") != null)
        .flatMap: _ =>
          box.querySelector("[data-gx-tab=source]").asInstanceOf[dom.html.Element].click()
          Waits.settle(box.querySelector(".cm-content") != null)
        .map: _ =>
          val init = js.Dynamic.literal(key = "Enter", bubbles = true, cancelable = true)
          box.querySelector(".cm-content").dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))
          val label = state.fullGraphNow().arrows(selfType).attributes.get(Label.attrId).map(_.toString)
          check(label.isEmpty, s"OK with no change wrote the label '${label.getOrElse("")}'")
    .transform: outcome =>
      box.parentNode.removeChild(box)
      outcome

  test("the preview of the Edit Label dialog draws the look of the notation"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    def preview = Option(box.querySelector(".gx-label-preview svg")).map(_.outerHTML.toLowerCase).getOrElse("")
    withState("notation-app-label-preview"): (state, _) =>
      openDialog(state, NodeId("A"), box)
      Waits
        .settle(preview.nonEmpty)
        .map: _ =>
          check(preview.contains("#56b4e9"), s"the preview of a trait has no fill of the notation:\n${preview.take(600)}")
    .transform: outcome =>
      box.parentNode.removeChild(box)
      outcome

  test("the thumbnail cache key changed with the drawing rule of the notations"):
    val key = ThumbnailRenderer.cacheKeyOf("digraph G {}")
    check(!key.startsWith("thumb-v5"), s"the key still has the version of the rule before the looks: ${key.take(12)}")
