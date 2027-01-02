package org.jpablo.graphexplorer.viewer.backends.mermaid

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.leftPanel.ElementsList
import org.jpablo.graphexplorer.viewer.components.rightPanel.RightPanel
import org.jpablo.graphexplorer.viewer.components.svgCanvas.CanvasContainer
import org.jpablo.graphexplorer.viewer.components.{Commands, EditLabelDialog, RouterCommands}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*
import scala.scalajs.js

/** No view of the app runs a program that is in a label or a tooltip of a Mermaid diagram.
  *
  * The graph holds the label text of the user, and Mermaid did not clean that text. Thus each view that puts a label
  * into the page must show it as text, or must clean it. This spec shows a diagram with such labels in these views: the
  * canvas with the two renderers, the Elements list, the inspector and the Edit Label dialog.
  */
class MermaidLabelSafetySpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "MermaidLabelSafetySpec"

  override def munitFixtures = List(mockStorageFixture())

  override val munitTimeout: Duration = 2.minutes

  /** The programs of the labels add 1 to this counter of the page. */
  private val Counter = "__gxLabelRuns"

  private def runs: Int = js.Dynamic.global.window.selectDynamic(Counter).asInstanceOf[Int]

  override def beforeEach(context: BeforeEach): Unit =
    js.Dynamic.global.window.updateDynamic(Counter)(0)

  /** The elements in `box` that can run a program: a `<script>`, and an element with an `on...` attribute. */
  private def programs(box: dom.Element): Vector[String] =
    box
      .querySelectorAll("*")
      .toVector
      .filter: element =>
        element.tagName.toLowerCase == "script" ||
          element.attributes.toVector.exists((name, _) => name.toLowerCase.startsWith("on"))
      .map(_.outerHTML.take(200))

  private def pause(ms: Double): Future[Unit] =
    val done = scala.concurrent.Promise[Unit]()
    js.timers.setTimeout(ms)(done.success(()))
    done.future

  private final class App(val state: ViewerState, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])

    /** Wait for `condition`, then give an image that does not load the time to fail, and then look for a program. */
    def after(what: String)(condition: => Boolean): Future[Unit] =
      for
        _ <- Waits.settle(condition, timeoutMs = 10000)
        _  = check(condition, s"precondition: $what")
        _ <- pause(200)
      yield
        check(runs == 0, s"$what: a program in a label ran $runs times")
        check(programs(box).isEmpty, s"$what: the page has ${programs(box)}")

  private def withApp(name: String, source: String)(body: App => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    val owner     = ManualOwner()
    val box       = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.width = "800px"
    box.style.height = "600px"
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state    = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        val commands = Commands(state, RouterCommands(Router()))
        val root     = render(box, div(ElementsList(state), CanvasContainer(state, commands), RightPanel(state), EditLabelDialog(state)))
        body(App(state, box)).transform: outcome =>
          state.rightPanelActiveSection.set(RightPanelSection.none)
          root.unmount()
          outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        dom.window.history.replaceState(null, "", startHref)
        outcome

  test("setup: a label that goes into the page as HTML runs its program"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    box.innerHTML = s"<img src='x' onerror='window.$Counter++'>"
    Waits
      .settle(runs > 0, timeoutMs = 5000)
      .map: _ =>
        check(runs == 1, s"the program ran $runs times")
        check(programs(box).size == 1, s"the page has ${programs(box)}")
      .transform: outcome =>
        box.remove()
        outcome

  private val hostile = List(
    "an image with onerror" -> s"List<img src='x' onerror='window.$Counter++'>",
    "a script"              -> s"List<script>window.$Counter++</script>",
    "an svg with onload"    -> s"List<svg onload='window.$Counter++'></svg>",
    "markup with a handler" -> s"<b onclick='window.$Counter++'>List</b><i onmouseover='window.$Counter++'>x</i>"
  )

  /** Put the drawing of `text` into `box` as HTML. The text of Mermaid goes into the page with no code of the app in the
    * path. Thus this check also covers a label that the canvas cannot draw.
    */
  private def showDrawingOf(text: String, box: dom.Element): Future[Unit] =
    MermaidBackend.enqueue:
      MermaidJS.render(MermaidBackend.nextRenderId(), text).toFuture.map: result =>
        val page = dom.document.createElement("div")
        page.innerHTML = result.svg
        check(page.textContent.contains("List"), s"precondition: the drawing has no label: ${page.textContent}")
        box.appendChild(page)
        ()

  /** A diagram with the label `label` at each place that can have a label: the node `A`, an arrow to the node `C`, and one
    * group.
    *
    * @param role
    *   the start of the `aria-roledescription` of the drawing of Mermaid
    */
  private final case class Kind(name: String, role: String, source: String => String)

  private val kinds = List(
    Kind(
      "a flowchart",
      "flowchart",
      label =>
        s"""flowchart LR
           |  B --> A["$label"]
           |  B -->|"$label"| C
           |  subgraph one ["$label"]
           |    C
           |  end
           |  click A href "https://e.org" "$label"
           |""".stripMargin
    ),
    Kind(
      "a state diagram",
      "stateDiagram",
      label =>
        s"""stateDiagram-v2
           |  state "$label" as A
           |  A : $label
           |  B --> A
           |  B --> C : $label
           |  state "$label" as one {
           |    C
           |  }
           |""".stripMargin
    )
  )

  for
    kind               <- kinds
    ((what, label), i) <- hostile.zipWithIndex
  do
    test(s"no view runs the program of a label of ${kind.name} with $what"):
      val source = kind.source(label)
      withApp(s"label-safety-${kind.role}-$i", source): app =>
        val state = app.state
        def graph = state.fullGraphNow()
        // The canvas does not show a Mermaid drawing with an `<img>` in a label. Mermaid writes `<img ...>` with no end, and
        // the app reads the drawing as XML. This is a different fault.
        val mermaidDraws            = !label.contains("<img")
        def isDrawnBy(mark: String) = app.find(s"#canvas-container svg$mark").isDefined
        def mermaidSettled          = isDrawnBy(s"[aria-roledescription^=${kind.role}]") || !mermaidDraws
        // Graphviz refuses an HTML-like label with a tag or an attribute that it does not know. Then it draws nothing.
        def graphvizDraws =
          state.graphviz.textToSvgOnly(DotText(ViewerGraph.viewerGraphToText(graph, omitInternal = false))).isSuccess
        for
          _ <- app.after("Mermaid draws the source")(
                 graph.nodeIds.contains(NodeId("A")) && mermaidSettled
               )
          _ = for (element, attributes) <- List(
                    "node"     -> graph.nodes(NodeId("A")).attributes,
                    "link"     -> graph.arrows.values.find(_.target == NodeId("C")).get.attributes,
                    "subgraph" -> graph.groups.values.head.attributes
                  )
              do
                val stored = attributes.values.get(Label.attrId).fold("")(_.toString)
                check(stored.contains(Counter), s"the graph does not hold the program of the $element label: $stored")
          // The tooltip of a flowchart, and the extra description of a state.
          _ = check(
                graph.nodes(NodeId("A")).attributes.values.values.count(_.toString.contains(Counter)) == 2,
                s"the graph does not hold the second program of A: ${graph.nodes(NodeId("A")).attributes}"
              )
          // The Elements list and the inspector of each element.
          _ = state.rightPanelActiveSection.set(RightPanelSection.inspector)
          // The list starts with the arrows closed.
          _ = app.box.querySelectorAll("#elements-list .el-section .el-closed").toVector.foreach(_.asInstanceOf[dom.html.Element].click())
          _ <- app.after("the Elements list shows the labels")(app.find("#elements-list").exists(_.textContent.contains("List")))
          elements = List[ElementId](NodeId("A"), graph.arrows.values.find(_.target == NodeId("C")).get.id, graph.groups.keys.head)
          _ <- RealMermaid.oneByOne(elements): element =>
                 state.selection.set(ElementIds(Set(element)))
                 app.after(s"the inspector shows $element")(app.find("#inspector").isDefined)
          // The Edit Label dialog. The dialog of a Mermaid diagram has no preview (see `DiagramLabelEditor`).
          _ <- RealMermaid.oneByOne(elements): element =>
                 state.editingElementV.set(Some(element))
                 for
                   _ <- app.after(s"the dialog shows $element")(
                          app.find("[data-gx-tab=source]").isDefined
                        )
                   _  = app.find("[data-gx-tab=source]").foreach(_.click())
                   _ <- app.after(s"the dialog shows the source of $element")(
                          app.find("#edit-label-dialog .cm-content").exists(_.textContent.contains(Counter))
                        )
                   _  = state.editingElementV.set(None)
                   // The browser sends the `close` event of a dialog later, and that event also sets `editingElementV` to None.
                   _ <- pause(100)
                 yield ()
          // The other renderer draws the graph, not the source.
          _ = state.rendererOption.select("graphviz")
          _ <- app.after("Graphviz draws the graph")(isDrawnBy(" g.graph") || !graphvizDraws)
          _ = state.rendererOption.select("mermaid")
          _ <- app.after("Mermaid draws the source again")(mermaidSettled)
          // The source, and the text after a canvas edit.
          _ <- showDrawingOf(source, app.box)
          _ <- app.after("the page shows the drawing of the source")(true)
          _ <- showDrawingOf(MermaidPrinter.graphToText(graph, omitInternal = false), app.box)
          _ <- app.after("the page shows the drawing of the text after an edit")(true)
        yield ()
