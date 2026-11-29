package org.jpablo.graphexplorer.library

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.unsafeWindowOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint, NodePlace}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.desktop.DesktopDocumentRegistry
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramSnapshot, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom
import upickle.default.read

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** E2 of the review of the manual mode (ADR 0004): a share link and a copy of an example keep the layout.
  *
  * Before, the share link held only the source, and Copy to my library passed only the name and the source. A person
  * who opened the link got an automatic diagram, and a Freeze on an example went away with the copy.
  */
class LayoutShareSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "LayoutShareSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  override def afterEach(context: AfterEach): Unit =
    Library.restoreDefault()
    DesktopDocumentRegistry.reset()
    js.Dynamic.global.window.__TAURI__ = null

  private val source = "digraph G {\n  a -> b\n  b -> c\n}"

  private val layout = DiagramLayout(
    nodes = Map("a" -> NodePlace(0, 0), "b" -> NodePlace(120.5, -45), "c" -> NodePlace(240, 9)),
    manual = true
  ).withBends("a->b#1", Vector(LayoutPoint(60, 30)))

  private def payloadKey(id: DiagramId): String = s"[StoredString]graph-explorer.project.${id.value}"

  private def storedLayout(id: DiagramId): Option[DiagramLayout] =
    Option(dom.window.localStorage.getItem(payloadKey(id))).map(read[DiagramSnapshot](_).layout)

  /** The value of the query parameter `name` of `url`. */
  private def param(url: String, name: String): Option[String] =
    Option(new dom.URL(url).searchParams.get(name))

  /** Run `body` with the URL of the page at `href`, and put the URL back after it. */
  private def atUrl[A](href: String)(body: => A): A =
    val start = dom.window.location.href
    dom.window.history.replaceState(null, "", href)
    try body
    finally dom.window.history.replaceState(null, "", start)

  /** The URL that the Share URL command of a view on `source` with the layout `withLayout` copies. */
  private def sharedUrl(name: String, withLayout: DiagramLayout): Future[String] =
    val owner  = ManualOwner()
    var copied = Option.empty[String]
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state =
          ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source), writeText = text => copied = Some(text))(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000).map: _ =>
          state.layout.set(withLayout)
          Commands(state, RouterCommands(Router())).all.copyShareURL.execute()
          check(copied.isDefined, "precondition: the command copied no link")
          copied.get
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  // ------------------------------------------------------------ the share link

  test("E2: the share link of a manual diagram holds its layout, and a link of an automatic diagram holds none"):
    sharedUrl("e2-share", layout).flatMap: url =>
      same(param(url, "dot"), Some(source), "the link lost the source")
      val shared = param(url, "layout")
      check(shared.isDefined, s"the link holds no layout: $url")
      same(DiagramLayout.parse(shared.get), Right(layout), "the layout of the link")
      sharedUrl("e2-share-auto", DiagramLayout.empty).map: plain =>
        same(param(plain, "layout"), None, "the link of an automatic diagram holds a layout")

  test("E2: a share link with a layout opens a new diagram in the manual mode, with the positions and the bends"):
    val text  = DiagramLayout.render(layout)
    val href  = s"/diagrams/not-in-the-library?dot=${js.URIUtils.encodeURIComponent(source)}&layout=${js.URIUtils.encodeURIComponent(text)}"
    val router = Router()
    atUrl(href)(LibraryNavigation.openShareLink(router, source))
    val route = router.currentRoute.observe(using unsafeWindowOwner).now()
    route match
      case Route.Diagram(id, _) =>
        same(storedLayout(DiagramId(id)), Some(layout), "the new diagram of the link has a different layout")
        Future.unit
      case other => fail(s"the link did not open a diagram: $other")

  test("E2: an old share link with no layout opens as before"):
    val router = Router()
    atUrl(s"/diagrams/not-in-the-library?dot=${js.URIUtils.encodeURIComponent(source)}")(LibraryNavigation.openShareLink(router, source))
    router.currentRoute.observe(using unsafeWindowOwner).now() match
      case Route.Diagram(id, _) =>
        same(storedLayout(DiagramId(id)), Some(DiagramLayout.empty), "an old link gave a layout")
        Future.unit
      case other => fail(s"the link did not open a diagram: $other")

  // ------------------------------------------------------------ the copy of an example

  test("E2: Copy to my library keeps the layout of the example"):
    val router = Router()
    RouterCommands(router).copyExampleToLibrary.execute(Some(("Finite State Machine", source, layout)), logEvent = false)
    router.currentRoute.observe(using unsafeWindowOwner).now() match
      case Route.Diagram(id, _) =>
        same(storedLayout(DiagramId(id)), Some(layout), "the copy lost the layout of the example")
        Future.unit
      case other => fail(s"the copy did not open a diagram: $other")

  test("E2: on the desktop, the copy of an example writes the side file of the new file"):
    val shell = FakeDesktopShell()
    shell.install()
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        library.newDiagram("Example", source, ".dot", Some(DiagramLayout.render(layout))).map: result =>
          val path = s"${shell.folder}/Example.dot"
          check(result.isRight, s"the copy failed: $result")
          same(shell.files.get(path), Some(source), "the new file")
          same(shell.layouts.get(path).map(DiagramLayout.parse), Some(Right(layout)), s"the side file of the new file: ${shell.layouts}")
      .transform: outcome =>
        shell.uninstall()
        outcome
