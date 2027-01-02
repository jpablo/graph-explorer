package org.jpablo.graphexplorer.library

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramMetadata, LibraryEntry}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, DiagramChoices, Place, RouterCommands, Toolbar}
import org.jpablo.graphexplorer.viewer.desktop.{DesktopClose, DesktopDocumentRegistry, DesktopViewWiring}
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{DiagramLists, Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The list of the diagrams of the title bar, on the desktop. A diagram is a file there, and the view does not have the
  * id of the library: the list finds the open row by the path of the file.
  *
  * `DiagramSwitcherSpec` has the other rules, in the web app.
  */
class DesktopDiagramSwitcherSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "DesktopDiagramSwitcherSpec"

  override def munitFixtures = List(mockStorageFixture())

  override def beforeEach(context: BeforeEach): Unit = DesktopDocumentRegistry.reset()

  private val (pathA, pathB) = ("/w/alpha.dot", "/w/bravo.dot")

  /** The title bar of the open file "alpha.dot", and a library with "alpha.dot" and "bravo.dot". */
  private def withTitleBar(body: (ViewerState, dom.Element) => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    val shell     = FakeDesktopShell()
    shell.install()
    for (path, i) <- Seq(pathA, pathB).zipWithIndex do
      shell.files(path) = "digraph G {\n  a -> b\n}"
      shell.putEntry(LibraryEntry(path, DiagramMetadata(), createdAt = i + 1, updatedAt = i + 1))
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        library.open(DiagramId(shell.keyOf(pathA)))
      .flatMap: _ =>
        val session = DesktopDocumentRegistry.find(pathA).getOrElse(fail("precondition: the file is not open"))
        withGraphvizAsync: graphviz =>
          val state  = ViewerState(ViewTarget.File(session.id), graphviz)(using owner)
          val detach = DesktopViewWiring.attach(state)
          val root   = render(box, Toolbar(state.displayTitle, Commands(state, RouterCommands(Router())), state))
          Waits
            .settle(state.loadStatus.now() != DiagramLoadStatus.Loading)
            .flatMap(_ => body(state, box))
            .transform: outcome =>
              root.unmount()
              detach()
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        Library.restoreDefault()
        DesktopClose.reset()
        DesktopDocumentRegistry.reset()
        shell.uninstall()
        dom.window.history.replaceState(null, "", startHref)
        outcome

  test("the list marks the open file, and a click on a different file opens it"):
    withTitleBar: (_, box) =>
      DiagramLists.button(box).click()
      same(DiagramLists.names.size, 2, "the files of the list")
      same(DiagramLists.marked, Seq(DiagramLists.button(box).querySelector(".gx-title-text").textContent), "the mark is not on the open file")
      val other = DiagramLists.names.diff(DiagramLists.marked).head
      check(other.contains("bravo"), s"the other row is $other")
      DiagramLists.row(other).foreach(_.click())
      Waits
        .settle(DesktopDocumentRegistry.find(pathB).exists(s => dom.window.location.pathname.endsWith(s.id.value)))
        .map: _ =>
          val opened = DesktopDocumentRegistry.find(pathB)
          check(opened.isDefined, "the click did not open the other file")
          check(opened.exists(s => dom.window.location.pathname.endsWith(s.id.value)), s"the address is ${dom.window.location.pathname}")

  // A person can leave a file with unsaved changes, and the app does not ask. Thus the title and the card show it.
  test("a file with unsaved changes has a mark at its name, in the title and in the list"):
    withTitleBar: (state, box) =>
      def inTitle = DiagramLists.button(box).querySelector(".gx-unsaved-mark") != null
      def inList = DiagramLists.withOpen(box):
        DiagramLists.rows.filter(_.querySelector(".gx-unsaved-mark") != null).map(Menus.labelOf)
      check(!inTitle, "the title has the mark with no change")
      same(inList, Seq.empty, "the cards with the mark, with no change")
      state.sourceText.set("digraph G {\n  a -> b\n  mine\n}")
      Waits
        .settle(inTitle)
        .map: _ =>
          check(inTitle, "the title has no mark after the change")
          same(inList.size, 1, "the number of the cards with the mark")
          check(inList.forall(_.contains("alpha")), s"the cards with the mark: $inList")

  test("an open file that is not in the library has the title of its source, as the title bar shows it"):
    withTitleBar: (state, box) =>
      for (name, text) <- Seq("titled.dot" -> "digraph G {\n  label=\"Release plan\"\n  a -> b\n}", "plain.dot" -> "digraph G {\n  a -> b\n}") do
        DesktopDocumentRegistry.record(s"/w/$name", "base", text): Unit
      val names = DiagramLists.withOpen(box)(DiagramLists.names)
      check(names.contains("Release plan"), s"the grid has no title of the source: $names")
      check(names.contains("plain"), s"the grid has no file name for a file with no title: $names")
      val places = DesktopDocumentRegistry.all.flatMap(Place.ofFile).toVector
      val inRow  = DiagramChoices.forPlaces(places, state.languages, open = None).map(_.name)
      check(inRow.contains("Release plan"), s"the quick switch has no title of the source: $inRow")
      Future.unit
