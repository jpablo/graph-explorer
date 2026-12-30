package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.jpablo.graphexplorer.viewer.widgets.ConfirmDialog
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** A question before a removal or a deletion comes from the app's own dialog, not from `window.confirm`.
  *
  * Found on 2026-12-02: in the desktop app, a click on "Remove from library" did nothing. The desktop webview (wry
  * 0.54.2 on macOS) does not implement the JavaScript confirm panel of WKWebView. Thus `window.confirm` shows no dialog
  * and returns false at once, and the removal never runs. The same is true for the removal of a board and for "Delete
  * hidden elements".
  *
  * Each test makes `window.confirm` behave as on the desktop: it shows nothing and returns false. It also counts the
  * calls, and a call is a failure.
  *
  * The API of the dialog (`viewer.widgets.ConfirmDialog`):
  *   - `ConfirmDialog.ask(question, confirmLabel)(onConfirm)` puts a request in `ConfirmDialog.pending`.
  *   - `ConfirmDialog()` is the element that shows the pending request: an element with `data-confirm-dialog`, the
  *     question, a button with `data-confirm-yes` (its text is the confirm label), and a button with `data-confirm-no`.
  *     A click on either button clears `pending`. Only the yes button runs `onConfirm`.
  *   - The home page and the diagram page each mount one `ConfirmDialog()`.
  */
class ConfirmRemoveSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ConfirmRemoveSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  /** Run `body` with a `window.confirm` that shows nothing and returns false, as on the desktop. Fail if a call came. */
  private def withDesktopConfirm(body: => Future[Unit]): Future[Unit] =
    val window   = js.Dynamic.global.window
    val original = window.confirm
    var calls    = 0
    window.confirm = ((_: js.Any) => { calls += 1; false }): js.Function1[js.Any, Boolean]
    body.transform: outcome =>
      window.confirm = original
      ConfirmDialog.pending.set(None)
      outcome.flatMap: _ =>
        scala.util.Try(check(calls == 0, s"the code called window.confirm $calls times; the desktop shows no dialog for it"))

  private def withBox(element: HtmlElement)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, div(element, ConfirmDialog()))
    after(50)
      .flatMap(_ => body(box))
      .transform: outcome =>
        root.unmount()
        box.remove()
        outcome

  private def dialog(box: dom.Element): Option[dom.Element] = Option(box.querySelector("[data-confirm-dialog]"))

  private def button(box: dom.Element, selector: String): dom.html.Element =
    Option(box.querySelector(selector)).collect { case e: dom.html.Element => e }
      .getOrElse(throw AssertionError(s"[$checkPrefix] no $selector in the dialog"))

  private def isOpen(box: dom.Element): Boolean =
    dialog(box).exists(d => d.hasAttribute("open") || d.classList.contains("modal-open")) && ConfirmDialog.pending.now().isDefined

  // ------------------------------------------------------------ the card of a diagram

  private def diagramCardOf(graphviz: org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz, name: String) =
    val id      = BrowserLibrary.createEmptyDiagram(name)
    val summary = BrowserLibrary.indexNow().diagrams.find(_.id == id).get
    (id, diagramCard(graphviz, Router(), Val(true), None, summary))

  private def removeControl(box: dom.Element): dom.html.Element =
    button(box, s"[aria-label='${LibraryNavigation.removeLabel}']")

  test("the remove control of a diagram card asks in the app's dialog, and yes removes the diagram"):
    withDesktopConfirm:
      withGraphvizAsync: graphviz =>
        val (id, card) = diagramCardOf(graphviz, "confirm-remove-yes")
        withBox(card): box =>
          removeControl(box).click()
          after(50).flatMap: _ =>
            check(isOpen(box), "a click on the remove control opened no dialog of the app")
            check(dialog(box).exists(_.textContent.contains(LibraryNavigation.removeQuestion)), "the dialog does not ask the remove question")
            check(BrowserLibrary.diagramExists(id), "the diagram went before the answer")
            button(box, "[data-confirm-yes]").click()
            after(50).map: _ =>
              check(!BrowserLibrary.diagramExists(id), "yes in the dialog did not remove the diagram")
              check(ConfirmDialog.pending.now().isEmpty, "the dialog keeps its request after yes")

  test("no in the dialog keeps the diagram"):
    withDesktopConfirm:
      withGraphvizAsync: graphviz =>
        val (id, card) = diagramCardOf(graphviz, "confirm-remove-no")
        withBox(card): box =>
          removeControl(box).click()
          after(50).flatMap: _ =>
            check(isOpen(box), "a click on the remove control opened no dialog of the app")
            button(box, "[data-confirm-no]").click()
            after(50).map: _ =>
              check(BrowserLibrary.diagramExists(id), "no in the dialog removed the diagram")
              check(ConfirmDialog.pending.now().isEmpty, "the dialog keeps its request after no")

  // ------------------------------------------------------------ a board

  test("the remove control of a board asks in the app's dialog, and yes removes the board"):
    withDesktopConfirm:
      Library.newBoard().flatMap: _ =>
        withBox(boardsSection(Router())): box =>
          def controls = box.querySelectorAll("#boards-grid .danger").toSeq.collect { case e: dom.html.Element => e }
          val before   = controls.size
          check(before >= 1, "precondition: the page shows no board with a remove control")
          controls.head.click()
          after(50).flatMap: _ =>
            check(isOpen(box), "a click on the remove control of a board opened no dialog of the app")
            button(box, "[data-confirm-yes]").click()
            after(200).map: _ =>
              check(controls.size == before - 1, s"yes did not remove the board: ${controls.size} boards, not ${before - 1}")

  // ------------------------------------------------------------ delete hidden elements

  test("Delete hidden elements asks in the app's dialog, and yes deletes them"):
    withDesktopConfirm:
      withGraphvizAsync: graphviz =>
        val owner = com.raquo.airstream.ownership.ManualOwner()
        val state = ViewerState(ViewTarget.diagram("confirm-delete-hidden"), graphviz, _ => (), initialSource = Some("digraph G { a -> b; b -> c }"))(
          using owner
        )
        after(200)
          .flatMap: _ =>
            state.selection.set2(NodeId("b"))
            state.hideSuccessors(recursive = true)
            val hidden = state.hiddenElements.now()
            check(hidden.nodeIds.contains(NodeId("c")), s"precondition: c is not hidden: $hidden")
            state.deleteHiddenElements()
            val request = ConfirmDialog.pending.now()
            check(request.isDefined, "Delete hidden elements put no request in the app's dialog")
            check(state.fullGraphNow().nodeIds.contains(NodeId("c")), "the elements went before the answer")
            request.get.onConfirm()
            after(100).map: _ =>
              check(!state.fullGraphNow().nodeIds.contains(NodeId("c")), "yes did not delete the hidden node c")
          .transform: outcome =>
            owner.killSubscriptions()
            outcome
