package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows

import scala.scalajs.js

/** The question before a removal or a deletion, in the dialog style of the app.
  *
  * Before, the question came from `window.confirm`. The desktop webview (wry on
  * macOS) does not implement the JavaScript confirm panel of WKWebView. Thus
  * `window.confirm` showed no dialog and returned false at once, and the removal
  * never ran. This dialog works in the browser and on the desktop.
  *
  * A caller puts a request in [[pending]] with [[ask]]. The page shows it in the
  * one `ConfirmDialog()` that it mounts. The home page and the diagram page each
  * mount one. Each button clears the request. Only the yes button runs it.
  * Escape and a click on the backdrop act as Cancel.
  *
  * The focus starts on Cancel, thus Enter does not delete by accident.
  */
object ConfirmDialog:

  /** One question. `onConfirm` runs when the person answers yes. */
  final case class Request(question: String, confirmLabel: String, onConfirm: () => Unit)

  /** The question that waits for an answer. */
  val pending: Var[Option[Request]] = Var(None)

  /** Ask `question`. The yes button shows `confirmLabel`, and runs `onConfirm`. */
  def ask(question: String, confirmLabel: String)(onConfirm: => Unit): Unit =
    pending.set(Some(Request(question, confirmLabel, () => onConfirm)))

  /** The modal that shows the pending request. Mount one on each page. */
  def apply(): HtmlElement =
    div(
      child <-- pending.signal.map:
        case None          => emptyNode
        case Some(request) => view(request)
    )

  /** Clear `request` only. A late `close` event of an old dialog must not
    * clear a newer request.
    */
  private def dismiss(request: Request): Unit =
    pending.update(_.filterNot(_ eq request))

  private def confirm(request: Request): Unit =
    // Clear first, thus `onConfirm` can ask a new question.
    dismiss(request)
    request.onConfirm()

  private def view(request: Request): HtmlElement =
    Dialog(
      onDismiss = () => dismiss(request),
      dataAttr("confirm-dialog") := "",
      // In a modal <dialog>, a click on the backdrop has the dialog itself as
      // its target. A click in the box has a child as its target.
      onClick.filter(e => e.target eq e.currentTarget) --> dismiss(request)
    )(
      p(cls := "text-sm", request.question)
    )(
      div(
        cls := "flex gap-2",
        QuietAction(
          "Cancel",
          dataAttr("confirm-no") := "",
          // `showModal()` focuses the element with `autofocus`. The timer is
          // a second step for a webview that does not do this.
          autoFocus := true,
          onMountCallback(ctx => js.timers.setTimeout(0)(ctx.thisNode.ref.focus())),
          onClick --> dismiss(request)
        ),
        DangerAction(
          request.confirmLabel,
          dataAttr("confirm-yes") := "",
          onClick --> confirm(request)
        )
      )
    )
