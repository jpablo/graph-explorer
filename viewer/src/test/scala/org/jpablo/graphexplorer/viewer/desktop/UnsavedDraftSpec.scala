package org.jpablo.graphexplorer.viewer.desktop

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, NodePlace}
import org.jpablo.graphexplorer.library.{FakeDesktopShell, LoggedChecks}
import org.jpablo.graphexplorer.router.Route
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.desktop.DesktopDocumentRegistry.Session
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, SaveResult, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.jpablo.graphexplorer.viewer.utils.Waits.settle
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** A person leaves a file that has changes that are not on disk.
  *
  * The app does not ask. The work stays with the session of the file (`Draft`), and the next view of the file has it.
  * The app asks only when the window closes, about all the files with unsaved work.
  *
  * The page is [[DesktopPage]], and the shell is the fake shell.
  */
class UnsavedDraftSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "UnsavedDraftSpec"

  override def munitFixtures = List(mockStorageFixture())

  private var shell     = FakeDesktopShell()
  private var startHref = ""

  private def resetAll(): Unit =
    DesktopClose.reset()
    DesktopDocumentRegistry.reset()
    DesktopBridge.reset()
    DesktopOpenRequests.reset()
    LiveViewCommands.reset()

  override def beforeEach(context: BeforeEach): Unit =
    startHref = dom.window.location.href
    resetAll()
    shell = FakeDesktopShell()
    shell.install()
    shell.files(pathA) = base
    shell.files(pathB) = baseB

  override def afterEach(context: AfterEach): Unit =
    shell.uninstall()
    resetAll()
    dom.window.history.replaceState(null, "", startHref)

  private val (pathA, pathB) = ("/w/a.dot", "/w/b.dot")
  private val base   = "digraph G {\n  a -> b\n}\n"
  private val baseB  = "digraph H {\n  c -> d\n}\n"
  private val mine   = "digraph G {\n  a -> b\n  mine\n}\n"
  private val mineB  = "digraph H {\n  c -> d\n  mine\n}\n"
  private val theirs = "digraph G {\n  a -> b\n  theirs\n}\n"

  private def sessionOf(path: String): Session =
    DesktopDocumentRegistry.find(path).getOrElse(throw AssertionError(s"$path is not open"))

  /** Show the file at `path`, and wait for its view. The view holds its drawing for the read of the side file. */
  private def show(page: DesktopPage, path: String): Future[ViewerState] =
    def view = page.onScreen.filter(_.documentSessionNow.exists(_.path == path))
    shell.show(path)
    settle(view.exists(state => state.loadStatus.now() != DiagramLoadStatus.Loading))
      .map(_ => view.getOrElse(throw AssertionError(s"$path is not on the screen")))

  private def withPage(body: DesktopPage => Future[Unit]): Future[Unit] =
    withGraphvizAsync: graphviz =>
      val page = DesktopPage(graphviz)
      Future
        .delegate(body(page))
        .transform: outcome =>
          page.close()
          outcome

  /** A different tool writes the file, and the watch of the shell reports it. */
  private def writeOutside(path: String, text: String): Unit =
    shell.files(path) = text
    DesktopBridge.routeDocumentChange(DesktopBridge.DesktopMessage(text, Some(path), Some(shell.hash(text))))

  private def askToClose(): Unit =
    dom.window.dispatchEvent(dom.CustomEvent("ge:close.requested", js.undefined))

  private def asked: Option[List[String]] = DesktopClose.question.now().map(_.files.map(_.name))

  private def closes: Int = shell.callsOf("confirm_close").size

  /** The values of the flag that the shell got. */
  private def flags: List[Boolean] = shell.callsOf("set_unsaved").map(_.unsaved.asInstanceOf[Boolean])

  private def click(page: DesktopPage, label: String): Unit = check(page.click(label), s"the dialog has no button '$label'")

  test("a person leaves a changed file with no question, and the file has the change when they come back"):
    withPage: page =>
      show(page, pathA)
        .flatMap: first =>
          first.sourceText.set(mine)
          show(page, pathB)
        .flatMap: viewB =>
          same(asked, None, "the switch asked about the change")
          same(viewB.documentIsDirty, false, "b.dot has the change of a.dot")
          show(page, pathA)
        .map: second =>
          same(second.sourceText.now(), mine, "the change is lost")
          same(second.documentIsDirty, true, "the view does not know that the change is not on disk")
          same(sessionOf(pathA).sourceText, base, "the base moved with no save")
          same(sessionOf(pathA).draft, None, "the session keeps the draft while a view holds the work")
          same(shell.files(pathA), base, "the switch wrote the file")
          // A false value in a switch lets a close through.
          same(flags.dropWhile(!_), List(true), "the values of the flag of the shell, from the change on")

  test("a file with no change leaves no draft"):
    withPage: page =>
      show(page, pathA)
        .flatMap(_ => show(page, pathB))
        .map: _ =>
          same(sessionOf(pathA).draft, None)
          same(DesktopClose.hasUnsavedWork, false)

  test("a change on disk while the work waits is a conflict, and the two versions stay"):
    withPage: page =>
      show(page, pathA)
        .map(_.sourceText.set(mine))
        .flatMap: _ =>
          page.router.navigateTo(Route.Home)
          writeOutside(pathA, theirs)
          same(sessionOf(pathA).sourceText, base, "the base moved under the work")
          same(sessionOf(pathA).conflict.map(_.text), Some(theirs), "the conflict")
          show(page, pathA)
        .flatMap: view =>
          same(view.sourceText.now(), mine, "the change on disk replaced the work")
          same(sessionOf(pathA).conflict.map(_.text), Some(theirs), "the conflict ended with no answer")
          view.save()
        .map: result =>
          check(result.isInstanceOf[SaveResult.Conflict], s"the save wrote over the file: $result")
          same(shell.files(pathA), theirs)

  test("work that a different tool also wrote to the file is not unsaved work"):
    withPage: page =>
      show(page, pathA)
        .map(_.sourceText.set(mine))
        .flatMap: _ =>
          page.router.navigateTo(Route.Home)
          check(DesktopClose.hasUnsavedWork, "precondition: the work is not with the file")
          writeOutside(pathA, mine)
          afterMicrotasks:
            same(sessionOf(pathA).draft, None, "the draft")
            same(sessionOf(pathA).conflict, None, "the conflict")
            same(flags.lastOption, Some(false), "the flag of the shell")

  // --------------------------------------------------------------------------- the layout

  private val places  = DiagramLayout(nodes = Map("a" -> NodePlace(0, 0), "b" -> NodePlace(100, 50)))
  private val moved   = DiagramLayout(nodes = Map("a" -> NodePlace(0, 0), "b" -> NodePlace(40, 90)))
  private val outside = DiagramLayout(nodes = Map("a" -> NodePlace(0, 0), "b" -> NodePlace(-70, 10)))

  test("a change of the layout stays too, and a save writes it over the side file that it started from"):
    shell.layouts(pathA) = DiagramLayout.render(places)
    withPage: page =>
      show(page, pathA)
        .flatMap: first =>
          same(first.layout.now(), places, "precondition: the view did not read the side file")
          first.layout.set(moved)
          show(page, pathB)
        .flatMap(_ => show(page, pathA))
        .flatMap: second =>
          same(second.layout.now(), moved, "the change of the layout is lost")
          same(second.documentIsDirty, true, "the view is not dirty")
          second.save()
        .map: result =>
          same(result, SaveResult.Saved)
          same(shell.layouts.get(pathA), Some(DiagramLayout.render(moved)), "the side file")
          same(shell.files(pathA), base, "the source file")

  test("a change of the side file while the work waits is a conflict of the layout"):
    shell.layouts(pathA) = DiagramLayout.render(places)
    withPage: page =>
      show(page, pathA)
        .flatMap: first =>
          first.layout.set(moved)
          show(page, pathB)
        .flatMap: _ =>
          shell.layouts(pathA) = DiagramLayout.render(outside)
          show(page, pathA)
        .flatMap: second =>
          same(second.layout.now(), moved, "the side file replaced the work")
          second.save().map(_ -> second)
        .map: (result, second) =>
          check(result.isInstanceOf[SaveResult.Conflict], s"the save wrote over the side file: $result")
          same(shell.layouts.get(pathA), Some(DiagramLayout.render(outside)), "the side file")
          same(second.documentIsDirty, true, "the view lost the work after the conflict")

  // --------------------------------------------------------------------------- the close of the window

  /** Change a.dot and leave it, and change b.dot on the screen. */
  private def changeBoth(page: DesktopPage): Future[ViewerState] =
    show(page, pathA)
      .flatMap: a =>
        a.sourceText.set(mine)
        show(page, pathB)
      .map: b =>
        b.sourceText.set(mineB)
        b

  test("a close asks about all the files with unsaved work, and Save all writes them and closes the window"):
    withPage: page =>
      changeBoth(page)
        .flatMap: _ =>
          askToClose()
          same(asked, Some(List("a.dot", "b.dot")), "the files of the question")
          same(closes, 0, "the window closed before the answer")
          // Enter then keeps the work.
          same(dom.document.activeElement.textContent, "Save all", "the button with the first focus")
          click(page, "Save all")
          settle(closes > 0)
        .flatMap: _ =>
          same(shell.files(pathA), mine, "a.dot, which no view shows")
          same(shell.files(pathB), mineB, "b.dot, which is on the screen")
          same(closes, 1, "the closes")
          same(asked, None, "the question after the answer")
          afterMicrotasks(same(flags.lastOption, Some(false), "the flag of the shell"))

  test("the question comes also when the library page is on the screen"):
    withPage: page =>
      show(page, pathA)
        .map(_.sourceText.set(mine))
        .flatMap: _ =>
          page.router.navigateTo(Route.Home)
          check(page.onScreen.isEmpty, "precondition: a view is on the screen")
          afterMicrotasks(askToClose())
        .flatMap: _ =>
          same(asked, Some(List("a.dot")))
          click(page, "Save")
          settle(closes > 0)
        .map: _ =>
          same(shell.files(pathA), mine)
          same(closes, 1)

  test("a file that the save does not write keeps the window, with the reason at its name"):
    withPage: page =>
      changeBoth(page)
        .flatMap: _ =>
          // The watch did not report this write yet, so the shell finds it in the save.
          shell.files(pathA) = theirs
          askToClose()
          click(page, "Save all")
          settle(DesktopClose.question.now().exists(_.failures.nonEmpty))
        .map: _ =>
          same(closes, 0, "the window closed, and the work of a.dot is lost")
          same(asked, Some(List("a.dot")), "the files that are not on disk")
          same(DesktopClose.question.now().get.failures.keySet, Set(sessionOf(pathA).id), "the file with a reason")
          check(page.text.contains("changed on disk"), s"the dialog does not show the reason: ${page.text}")
          same(shell.files(pathA), theirs, "the save wrote over the change of a different tool")
          same(shell.files(pathB), mineB, "b.dot")
          check(sessionOf(pathA).draft.isDefined, "the work of a.dot is lost")

  test("Cancel keeps the window and the work, also during a save"):
    withPage: page =>
      changeBoth(page)
        .flatMap: _ =>
          askToClose()
          click(page, "Cancel")
          same(asked, None, "the question stays after Cancel")
          check(sessionOf(pathA).draft.isDefined, "Cancel dropped the work of a.dot")
          askToClose()
          click(page, "Save all")
          click(page, "Cancel")
          settle(shell.files(pathA) == mine && shell.files(pathB) == mineB).flatMap(_ => Waits.after(50))
        .map(_ => same(closes, 0, "the window closed after Cancel"))

  test("Discard all drops the work of each file, and closes the window"):
    withPage: page =>
      changeBoth(page).flatMap: b =>
        askToClose()
        click(page, "Discard all")
        afterMicrotasks:
          same(closes, 1, "the closes")
          same(DesktopClose.hasUnsavedWork, false, "unsaved work stays")
          same(b.sourceText.now(), baseB, "b.dot")
          same(Seq(shell.files(pathA), shell.files(pathB)), Seq(base, baseB), "the files")

  test("a click on a name in the question opens the file, and keeps the window"):
    withPage: page =>
      changeBoth(page)
        .flatMap: _ =>
          askToClose()
          click(page, "a.dot")
          settle(page.onScreen.exists(_.documentSessionNow.exists(_.path == pathA)))
        .map: _ =>
          same(asked, None)
          same(closes, 0)
          same(page.onScreen.map(_.sourceText.now()), Some(mine), "the work of a.dot")

  // --------------------------------------------------------------------------- a save with no view

  private def draftOf(path: String, source: Option[String], layout: Option[Draft.Layout] = None): Session =
    val open   = DesktopDocumentRegistry.record(path, shell.hash(shell.files(path)), shell.files(path))
    val work   = Draft.of(source.map(Draft.Source(_, DiagramFormat.DOT.toString)), layout)
    val editor = DesktopDocumentRegistry.Editor(() => source.getOrElse(base), _ => (), Some(() => work))
    DesktopDocumentRegistry.attach(open.id, editor)()
    open

  test("a save of a changed source does not change the side file of the layout"):
    shell.layouts(pathA) = DiagramLayout.render(places)
    val open = draftOf(pathA, Some(mine))
    FilePersistence
      .saveDraft(open.id, library = None)
      .map: result =>
        same(result, SaveResult.Saved)
        same(shell.files(pathA), mine, "the source file")
        same(shell.layouts.get(pathA), Some(DiagramLayout.render(places)), "the side file")
        same(shell.callsOf("write_layout").size, 0, "the writes of the side file")
        same(sessionOf(pathA).draft, None, "the draft after the save")

  test("a save that writes the source and not the layout keeps the layout"):
    shell.layouts(pathA) = DiagramLayout.render(outside)
    val stale = DiskLayout(pathA, places, Some(shell.hash(DiagramLayout.render(places))))
    val open  = draftOf(pathA, Some(mine), Some(Draft.Layout(moved, stale, None)))
    FilePersistence
      .saveDraft(open.id, library = None)
      .map: result =>
        check(result.isInstanceOf[SaveResult.Conflict], s"the save wrote over the side file: $result")
        same(shell.files(pathA), mine, "the source file")
        same(sessionOf(pathA).draft.map(d => (d.source, d.layout.map(_.layout))), Some((None, Some(moved))), "the draft after the save")

  test("a view that only shows the file, for example an item of a board, leaves the draft with the session"):
    val open    = draftOf(pathA, Some(mine))
    val release = DesktopDocumentRegistry.attach(open.id, DesktopDocumentRegistry.Editor(() => mine, _ => ()))
    check(sessionOf(pathA).draft.isDefined, "the item took the draft")
    release()
    same(sessionOf(pathA).draft.flatMap(_.source).map(_.text), Some(mine), "the draft after the item went")
