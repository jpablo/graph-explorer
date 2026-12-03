package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat, SpecializedDiagram}
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.desktop.DesktopDocumentRegistry
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramSnapshot, ViewerSettings}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom
import upickle.default.read

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The Create Diagram button has a menu of specialized diagrams (docs/structure-editor/analysis.md, M.13).
  *
  * The rules:
  *   - The button makes a general diagram in DOT, as before.
  *   - The menu lists the class, sequence, ER and state diagrams. Each entry makes a new diagram in the home language
  *     of its notation (Mermaid), with the starter text of the notation, and opens it.
  *   - In the web app, the new diagram has the name of its notation, for example "Untitled class diagram". A title in
  *     the source wins over this name, as it wins over "Untitled".
  *   - On the desktop, the new diagram is a new `.mmd` file with that name.
  */
class CreateSpecializedDiagramSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "CreateSpecializedDiagramSpec"

  override def munitFixtures = List(mockStorageFixture())

  override def afterEach(context: AfterEach): Unit =
    Library.restoreDefault()
    DesktopDocumentRegistry.reset()
    js.Dynamic.global.window.__TAURI__ = null

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  private def payloadKey(id: DiagramId): String = s"[StoredString]graph-explorer.project.${id.value}"

  private def storedPayload(id: DiagramId): Option[DiagramSnapshot] =
    Option(dom.window.localStorage.getItem(payloadKey(id))).map(read[DiagramSnapshot](_))

  private def routeOf(router: Router): Route = router.currentRoute.observe(using unsafeWindowOwner).now()

  /** The diagram that the route opens, and its stored payload. */
  private def openedPayload(router: Router): Option[(Route.Diagram, Option[DiagramSnapshot])] =
    routeOf(router) match
      case route: Route.Diagram => Some(route -> storedPayload(DiagramId(route.id)))
      case _                    => None

  // ---------------------------------------------------------------- the web app

  test("in the web app, each command makes a diagram with the name and the starter text of its notation, and opens it"):
    SpecializedDiagram.values.foreach: diagram =>
      val router = Router()
      RouterCommands(router).createSpecializedDiagram(diagram).execute(logEvent = false)
      openedPayload(router) match
        case Some((route, Some(payload))) =>
          same(route.source, None, s"the route of the ${diagram.label} has a source: the payload must be written")
          same(payload.name, diagram.defaultName, s"the name of the new ${diagram.label}")
          same(payload.source, diagram.starterText, s"the source of the new ${diagram.label}")
          same(DiagramFormat.detect(payload.source), DiagramFormat.Mermaid, s"the language of the new ${diagram.label}")
          check(Library.diagramExists(DiagramId(route.id)), s"the new ${diagram.label} is not in the library")
        case other => check(false, s"the command of the ${diagram.label} did not open a stored diagram: $other")
    Future.unit

  test("in the web app, a title in the source wins over the name of a new specialized diagram"):
    withGraphvizAsync: graphviz =>
      val languages = DefaultDiagramLanguages(graphviz)
      val titled    = s"---\ntitle: Orders\n---\n${SpecializedDiagram.Class.starterText}"
      val plain     = Library.createDiagram(SpecializedDiagram.Class.defaultName, SpecializedDiagram.Class.starterText)
      val withTitle = Library.createDiagram(SpecializedDiagram.Class.defaultName, titled)
      val renamed   = Library.createDiagram("My classes", titled)
      same(Library.diagramCardInfo(plain, languages).map(_.displayName), Some("Untitled class diagram"))
      same(Library.diagramCardInfo(withTitle, languages).map(_.displayName), Some("Orders"))
      same(Library.diagramCardInfo(renamed, languages).map(_.displayName), Some("My classes"), "a rename must win")
      same(Library.diagramCardInfo(plain, languages).flatMap(_.diagramKind), Some("class"))
      Future.unit

  // ---------------------------------------------------------- the library header

  /** Render `libraryBody`, run `body` with the page and the router, and remove the page. */
  private def withBody(body: (dom.html.Element, Router) => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val router = Router()
      val root   = render(box, libraryBody(graphviz, router, RouterCommands(router), Var(ViewerSettings())))
      after(100)
        .flatMap(_ => body(box, router))
        .transform: outcome =>
          root.unmount()
          box.remove()
          outcome

  private def menuEntries(box: dom.Element): Seq[dom.html.Element] =
    box.querySelectorAll("#create-diagram .dropdown-content a").toSeq.collect { case e: dom.html.Element => e }

  test("the Create Diagram button still makes a general DOT diagram"):
    withBody: (box, router) =>
      val button = box.querySelector("#create-diagram > button").asInstanceOf[dom.html.Element]
      check(button != null && button.textContent.contains("Create Diagram"), "the header has no Create Diagram button")
      button.click()
      routeOf(router) match
        case Route.Diagram(_, source) => same(source, Some(DiagramSnapshot.minimalGraphText), "the new general diagram")
        case other                    => check(false, s"the button did not open a new diagram: $other")
      Future.unit

  test("the menu of the Create Diagram button lists the specialized diagrams, and an entry opens one"):
    withBody: (box, router) =>
      check(box.querySelector("#create-diagram-menu") != null, "the Create Diagram button has no menu button")
      val labels = menuEntries(box).map(_.textContent.trim)
      same(labels, Seq("Class diagram", "Sequence diagram", "ER diagram", "State diagram"), "the entries of the menu")
      menuEntries(box).find(_.textContent.trim == "Sequence diagram").foreach(_.click())
      openedPayload(router) match
        case Some((_, Some(payload))) =>
          same(payload.source, SpecializedDiagram.Sequence.starterText, "the entry opened a different diagram")
          same(payload.name, "Untitled sequence diagram")
        case other => check(false, s"the Sequence diagram entry did not open a stored diagram: $other")
      Future.unit

  // ------------------------------------------------------------------ the desktop

  test("on the desktop, the command makes a .mmd file with the starter text, and opens it"):
    val shell = FakeDesktopShell()
    shell.install()
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        val router = Router()
        val errors = scala.collection.mutable.Buffer.empty[String]
        RouterCommands(router, errors += _).createSpecializedDiagram(SpecializedDiagram.Class).execute(logEvent = false)
        val route = router.currentRoute.observe(using unsafeWindowOwner)
        afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
          val path = s"${shell.folder}/Untitled class diagram.mmd"
          same(errors.toList, Nil)
          same(shell.files.get(path), Some(SpecializedDiagram.Class.starterText), s"the new file: ${shell.files.keys}")
          check(shell.entryOf(path).isDefined, s"no entry for the new file: ${shell.entries.keys}")
          same(route.now(), Route.File(DesktopDocumentRegistry.find(path).map(_.id.value).getOrElse("?")))
      .transform: outcome =>
        shell.uninstall()
        outcome
