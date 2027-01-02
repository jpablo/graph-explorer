package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.desktop.DesktopClose
import org.jpablo.graphexplorer.viewer.widgets.{Action, Dialog, PrimaryAction, QuietAction}

import scala.concurrent.ExecutionContext.Implicits.global

/** The question before the window closes, while files have changes that are not on disk (§7.4).
  *
  * Three answers, because two would force a loss: Cancel keeps the window, Discard closes it and drops the changes, and
  * Save writes the files first. The name of a file opens it, so a person can look at the changes before the answer.
  *
  * The app mounts one, above all its pages: a file can have changes while the library page or an example is on the
  * screen. A save that fails keeps the dialog open, and the reason is below the name of the file.
  */
def UnsavedChangesDialog(router: Router): Div =

  def view(question: DesktopClose.Question): HtmlElement =
    val files = question.files
    val many  = files.size > 1
    Dialog(onDismiss = () => DesktopClose.cancel(), cls := "gx-unsaved-dialog")(
      h3(cls := "font-bold text-md mb-2", if many then "Save these files?" else "Save this file?"),
      p(s"${if many then "These files have" else "This file has"} changes that are not written to disk."),
      ul(
        cls := "gx-unsaved-files",
        files.map: file =>
          li(
            button(
              tpe   := "button",
              cls   := "link",
              title := file.path,
              file.name,
              onClick --> {
                DesktopClose.cancel()
                router.navigateTo(Route.File(file.id.value))
              }
            ),
            question.failures.get(file.id).map: reason =>
              p(
                cls  := "text-error",
                role := "alert",
                reason
              )
          )
      )
    )(
      div(
        cls := "flex gap-2",
        QuietAction("Cancel", onClick --> DesktopClose.cancel()),
        Action(if many then "Discard all" else "Discard", onClick --> DesktopClose.discardAndClose(files)),
        // The first focus: Enter keeps the work. Else the browser gives the focus to the first file name.
        PrimaryAction(
          if many then "Save all" else "Save",
          autoFocus := true,
          onClick --> (_ => DesktopClose.saveAndClose(files): Unit)
        )
      )
    )

  div(cls := "contents", child.maybe <-- DesktopClose.question.signal.map(_.map(view)))
