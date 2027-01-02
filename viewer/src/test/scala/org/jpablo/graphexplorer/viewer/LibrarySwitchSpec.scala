package org.jpablo.graphexplorer.viewer

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LoggedChecks}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.logging.Level
import org.jpablo.graphexplorer.viewer.models.{ClientSize, DiagramId}
import org.jpablo.graphexplorer.viewer.utils.{DiagramLists, KeyEvents, Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A click on a diagram in the list of the title bar keeps the title bar and the panels on the screen.
  *
  * Before, each diagram route built a new `TopLevel`, so a click built the whole UI again. Now a workspace stays mounted
  * for all the diagram routes. Only the parts of one diagram (the canvas, the source panel, the dialogs) are built again.
  *
  * The test renders the real pages of the app (`AppRoutes`) with a web library, and clicks the list as a person does.
  */
class LibrarySwitchSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "LibrarySwitchSpec"

  override def munitFixtures = List(mockStorageFixture())

  private final class App(
      val box:    dom.html.Element,
      val router: Router,
      val idA:    DiagramId,
      root:       RootNode,
      startHref:  String
  ):
    def leftPanel: dom.Element = box.querySelector("#left-panel")

    /** Open the list of the title bar, and click the row with the name `name`. */
    def open(name: String): Unit =
      check(DiagramLists.pick(box, name), s"precondition: the list of the diagrams has no row '$name'")

    def canvasText: String =
      Option(box.querySelector("#canvas-container svg")).map(_.textContent).getOrElse("")

    def toolbar: dom.Element = box.querySelector("#toolbar")

    /** The bar of the actions, on the canvas. */
    def createBar: dom.Element = box.querySelector("#create-toolbar")

    /** Click the row with the label `label` in a menu of the bar of the actions. False when no menu has it. */
    def pickCreateMenuItem(label: String): Boolean =
      Option(createBar).toSeq.flatMap(Menus.buttonsIn).exists(Menus.pick(_, label))

    def zoomBar: dom.Element = box.querySelector("#zoom-toolbar")

    /** The text of the "Auto" option of the renderer select, for example "Auto — Graphviz". */
    def autoRendererLabel: String =
      Option(box.querySelector("#renderer-select option")).map(_.textContent.trim).getOrElse("")

    /** The transform of the drawing group of the canvas on the screen. */
    def canvasTransform: String =
      Option(box.querySelector("#canvas-container svg g.gx-canvas-root")).map(_.getAttribute("transform")).getOrElse("")

    /** The names of the canvas nodes that have the class `selected`. A Graphviz
      * node has its name in `<title>`, and the label again in `<text>`.
      */
    def selectedNodes: Set[String] =
      box
        .querySelectorAll("#canvas-container svg g.node.selected")
        .toSeq
        .map(n => Option(n.querySelector("title")).map(_.textContent.trim).getOrElse(""))
        .toSet

    /** Click the zoom-in button of the zoom bar. */
    def zoomIn(): Unit =
      val button = Option(zoomBar).toSeq.flatMap(_.querySelectorAll("button").toSeq).collectFirst:
        case b: dom.html.Element if b.querySelector(".bi-plus, [class*='plus']") != null => b
      check(button.isDefined, "precondition: the zoom bar has no zoom-in button")
      button.foreach(_.click())

    def close(): Unit =
      root.unmount()
      box.parentNode.removeChild(box)
      dom.window.history.replaceState(null, "", startHref)

  /** Three diagrams with known nodes. */
  private def makeLibrary(): (DiagramId, DiagramId) =
    val a = Library.createDiagram("Switch A", "digraph A { alpha1 -> alpha2; }")
    val b = Library.createDiagram("Switch B", "digraph B { beta1 -> beta2; }")
    Library.createDiagram("Switch M", "flowchart LR\n  mu1 --> mu2")
    (a, b)

  private def withApp(body: App => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    Library.loadViewerSettings().update(_.copy(leftPanelVisible = true, leftPanelWidth = None))
    val (a, _) = makeLibrary()
    withGraphvizAsync: graphviz =>
      val router = Router()
      router.navigateTo(Route.Diagram(a.value))
      val errors = EventBus[String]()
      val services = AppServices(
        graphviz = graphviz,
        router = router,
        routerCmds = RouterCommands(router, _ => ()),
        errors = errors,
        infos = EventBus[String](),
        viewerSettings = Library.loadViewerSettings(),
        setTheme = _ => (),
        clipboardWrite = _ => (),
        clipboardRead = () => Future.successful(""),
        clientSize = ClientSize.Normal,
        logLevel = Level.None
      )
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.style.width = "1200px"
      box.style.height = "600px"
      box.style.display = "flex"
      box.style.setProperty("flex-direction", "column")
      dom.document.body.appendChild(box)
      val app = App(box, router, a, render(box, AppRoutes(services)), startHref)
      Waits
        .settle(app.canvasText.contains("alpha1"), timeoutMs = 10000)
        .flatMap: _ =>
          check(app.canvasText.contains("alpha1"), "precondition: the canvas does not show the diagram 'Switch A'")
          body(app)
        .transform: outcome =>
          app.close()
          outcome

  test("a click on a diagram in the list keeps the left panel, and the panel shows the elements of the new diagram"):
    withApp: app =>
      val panel = app.leftPanel
      def names = app.leftPanel.querySelectorAll(".el-row .el-label").toSeq.map(_.textContent)
      check(names.contains("alpha1"), s"precondition: the left panel does not show the elements of 'Switch A': $names")
      app.open("Switch B")
      Waits
        .settle(app.canvasText.contains("beta1") && names.contains("beta1"), timeoutMs = 10000)
        .map: _ =>
          check(app.canvasText.contains("beta1"), "the canvas does not show the diagram 'Switch B' after the click")
          check(app.leftPanel eq panel, "the click built a new left panel (#left-panel is a new DOM node)")
          check(names.contains("beta1") && !names.contains("alpha1"), s"the left panel shows the elements $names")
          same(DiagramLists.withOpen(app.box)(DiagramLists.marked), Seq("Switch B"), "the mark of the open diagram")

  test("a switch of diagrams and a visit to the library page keep the width of the left panel"):
    withApp: app =>
      def width = app.leftPanel.asInstanceOf[dom.html.Element].style.width
      def mouse(target: dom.EventTarget, kind: String, x: Double): Unit =
        target.dispatchEvent(dom.MouseEvent(kind, new dom.MouseEventInit { clientX = x; bubbles = true; cancelable = true }))
      same(width, "272px", "the width with no drag")
      mouse(app.box.querySelector(".left-panel-resizer"), "mousedown", 272)
      mouse(dom.window, "mousemove", 340)
      mouse(dom.window, "mouseup", 340)
      same(width, "340px", "the width after the drag")
      app.open("Switch B")
      for
        _ <- Waits.settle(app.canvasText.contains("beta1"), timeoutMs = 10000)
        _ = check(app.canvasText.contains("beta1"), "the canvas does not show the diagram 'Switch B' after the click")
        _ = same(width, "340px", "the width after the switch")
        _ = app.router.navigateTo(Route.Home)
        _ <- Waits.settle(app.leftPanel == null, timeoutMs = 5000)
        // A new workspace reads the stored settings, as a new start of the app does.
        _ = app.router.navigateTo(Route.Diagram(app.idA.value))
        _ <- Waits.settle(app.canvasText.contains("alpha1"), timeoutMs = 10000)
      yield
        same(width, "340px", "the width after the visit to the library page")
        // The stored settings outlive the mock storage of a test.
        mouse(app.box.querySelector(".left-panel-resizer"), "dblclick", 340)

  test("after a visit to the library page, the list opens a diagram again"):
    withApp: app =>
      app.router.navigateTo(Route.Home)
      Waits
        .settle(app.leftPanel == null, timeoutMs = 5000)
        .flatMap: _ =>
          check(app.leftPanel == null, "precondition: the library page shows the left panel of a diagram")
          app.router.navigateTo(Route.Diagram(app.idA.value))
          Waits.settle(app.canvasText.contains("alpha1"), timeoutMs = 10000)
        .flatMap: _ =>
          app.open("Switch B")
          Waits.settle(app.canvasText.contains("beta1"), timeoutMs = 10000)
        .map: _ =>
          check(app.canvasText.contains("beta1"), "after the visit to the library page, a click on 'Switch B' did not open it")
          same(DiagramLists.withOpen(app.box)(DiagramLists.marked), Seq("Switch B"), "the mark of the open diagram")

  test("a click in the list of the diagrams keeps the toolbar, and the toolbar acts on the new diagram"):
    withApp: app =>
      val toolbar   = app.toolbar
      val createBar = app.createBar
      check(toolbar != null, "precondition: the page shows no #toolbar")
      check(createBar != null, "precondition: the page shows no #create-toolbar")
      app.open("Switch B")
      Waits
        .settle(app.canvasText.contains("beta1"), timeoutMs = 10000)
        .flatMap: _ =>
          check(app.canvasText.contains("beta1"), "the canvas does not show the diagram 'Switch B' after the click")
          check(app.toolbar eq toolbar, "the click built a new toolbar (#toolbar is a new DOM node)")
          check(app.createBar eq createBar, "the click built a new bar of the actions (#create-toolbar is a new DOM node)")
          check(
            app.toolbar.textContent.contains("Switch B"),
            s"the toolbar does not show the title 'Switch B': '${app.toolbar.textContent.take(200)}'"
          )
          check(
            app.pickCreateMenuItem("Select all nodes"),
            "precondition: the bar of the actions has no menu item 'Select all nodes'"
          )
          Waits.settle(app.selectedNodes.nonEmpty, timeoutMs = 5000)
        .map: _ =>
          check(
            app.selectedNodes == Set("beta1", "beta2"),
            s"'Select all nodes' in the bar of the actions did not select the nodes of 'Switch B': ${app.selectedNodes}"
          )

  test("a click in the list of the diagrams keeps the zoom bar, and the zoom bar acts on the new diagram"):
    withApp: app =>
      val zoomBar = app.zoomBar
      check(zoomBar != null, "precondition: the page shows no #zoom-toolbar")
      check(
        app.autoRendererLabel.contains("Graphviz"),
        s"precondition: the renderer of 'Switch A' is not Graphviz: '${app.autoRendererLabel}'"
      )
      app.open("Switch M")
      Waits
        .settle(app.canvasText.contains("mu1") && app.canvasTransform.nonEmpty, timeoutMs = 10000)
        .flatMap: _ =>
          check(app.canvasText.contains("mu1"), "the canvas does not show the Mermaid diagram 'Switch M' after the click")
          check(app.zoomBar eq zoomBar, "the click built a new zoom bar (#zoom-toolbar is a new DOM node)")
          check(
            app.autoRendererLabel.contains("Mermaid"),
            s"the renderer select does not show the renderer of 'Switch M': '${app.autoRendererLabel}'"
          )
          val before = app.canvasTransform
          app.zoomIn()
          Waits.settle(app.canvasTransform != before, timeoutMs = 3000).map(_ => before)
        .map: before =>
          check(
            app.canvasTransform != before,
            s"the zoom-in button of the zoom bar did not zoom the canvas of 'Switch M' (transform '$before')"
          )

  // The correction "You lose your place": before, each open of a diagram started with a fit and with no undo steps.
  test("a person who goes to a different diagram and back finds the zoom and the undo steps"):
    withApp: app =>
      def button(id: String) = app.box.querySelector(s"#$id").asInstanceOf[dom.html.Button]
      app.zoomIn()
      check(app.pickCreateMenuItem("Select all nodes"), "precondition: no menu item 'Select all nodes'")
      Waits
        .settle(app.selectedNodes.nonEmpty, timeoutMs = 5000)
        .flatMap: _ =>
          val node = app.box.querySelector("#canvas-container")
          node.dispatchEvent(KeyEvents.keyDown("Backspace"))
          Waits.settle(!app.canvasText.contains("alpha1") && !button("toolbar-undo").disabled, timeoutMs = 5000)
        .flatMap: _ =>
          check(!button("toolbar-undo").disabled, "precondition: the delete is not a step")
          val zoomed = app.canvasTransform
          app.open("Switch B")
          Waits.settle(app.canvasText.contains("beta1"), timeoutMs = 10000).map(_ => zoomed)
        .flatMap: zoomed =>
          check(button("toolbar-undo").disabled, "the steps of 'Switch A' are in 'Switch B'")
          check(app.canvasTransform != zoomed, "'Switch B' has the zoom of 'Switch A'")
          app.open("Switch A")
          Waits.settle(!app.canvasText.contains("beta1") && !button("toolbar-undo").disabled, timeoutMs = 10000).map(_ => zoomed)
        .flatMap: zoomed =>
          same(app.canvasTransform, zoomed, "the zoom after the way back")
          check(!button("toolbar-undo").disabled, "the undo steps are lost after the way back")
          button("toolbar-undo").click()
          Waits.settle(app.canvasText.contains("alpha1"), timeoutMs = 5000)
        .map: _ =>
          check(app.canvasText.contains("alpha1"), "undo did not give back the deleted nodes")

  test("the quick switch works in the canvas and in the library page"):
    withApp: app =>
      def press(target: dom.EventTarget): Unit =
        target.dispatchEvent(KeyEvents.keyDown("Tab", ctrl = true))
        target.dispatchEvent(KeyEvents.keyUp("Control"))
      app.open("Switch B")
      Waits
        .settle(app.canvasText.contains("beta1"), timeoutMs = 10000)
        .flatMap: _ =>
          press(app.box.querySelector("#canvas-container"))
          Waits.settle(app.canvasText.contains("alpha1"), timeoutMs = 10000)
        .flatMap: _ =>
          check(app.canvasText.contains("alpha1"), "Ctrl+Tab in the canvas does not go back to 'Switch A'")
          app.router.navigateTo(Route.Home)
          Waits.settle(app.leftPanel == null, timeoutMs = 5000)
        .flatMap: _ =>
          press(dom.document.body)
          Waits.settle(app.canvasText.contains("alpha1"), timeoutMs = 10000)
        .map: _ =>
          check(app.canvasText.contains("alpha1"), "Ctrl+Tab in the library page does not open the last diagram")
