package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, TimerHelpers}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The look of the app that no other test measures. The four gaps of the check of the UI on 2026-12-29:
  *
  *   - The app needs no other host for its icons and its styles, so the icons show with no network.
  *   - A number field shows no native arrows. WebKit always shows them, and they touch the unit of the field.
  *   - The dialog of the keyboard shortcuts and the Preferences dialog open with no focus frame.
  */
class AppLookSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "AppLookSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def withBox(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    body(box).transform: outcome =>
      box.remove()
      outcome

  private def outline(element: dom.Element): String = dom.window.getComputedStyle(element).outlineStyle

  test("the page of the app loads no style sheet from another host"):
    val page   = dom.DOMParser().parseFromString(AppStyles.indexHtml, dom.MIMEType.`text/html`)
    val sheets = page.querySelectorAll("link[rel='stylesheet']").toSeq.map(_.getAttribute("href"))
    same(sheets.filter(_.matches("(?i)(https?:)?//.*")), Nil, "style sheets from another host")

  test("the styles of the app have the icon font and the icons"):
    AppStyles.withTheme(Some("islands")):
      withBox: box =>
        box.innerHTML = "<i class='bi bi-gear'></i>"
        val glyph = dom.window.getComputedStyle(box.firstElementChild, "::before").asInstanceOf[js.Dynamic]
        check(glyph.content.toString.length == 3, s"the icon bi-gear has no glyph: ${glyph.content}")
        dom.document.asInstanceOf[js.Dynamic].fonts
          .load("16px bootstrap-icons")
          .asInstanceOf[js.Promise[js.Array[js.Any]]]
          .toFuture
          .map(faces => check(faces.length > 0, "the styles have no font 'bootstrap-icons'"))

  // The arrows take space in the field, also in a browser that shows them only under the pointer. With
  // `field-sizing: content`, a field is as wide as its parts. Thus a number field with no arrows is as wide as a text
  // field with the same text.
  for theme <- Seq("islands", "islands-dark", "drafting", "light") do
    test(s"$theme: a number field shows no native arrows"):
      AppStyles.withTheme(Some(theme)):
        withBox: box =>
          val style = "field-sizing: content; width: auto; min-width: 0"
          box.innerHTML = Seq("number", "text").map(t => s"<input type='$t' class='input' style='$style' value='3'>").mkString
          val widths = box.querySelectorAll("input").toSeq.map(_.getBoundingClientRect().width)
          Future.successful:
            same(widths.head, widths.last, s"$theme: the width of a number field, and of a text field")

  /** Open the dialog that `dialog` makes, and check the element that has the focus. */
  private def opensWithNoFrame(theme: String)(dialog: Var[Boolean] => HtmlElement): Future[Unit] =
    AppStyles.withTheme(Some(theme)):
      withBox: box =>
        val open = Var(false)
        val root = render(box, dialog(open))
        open.set(true)
        waitFor(s"$theme: the dialog is open")(box.querySelector("dialog[open]") != null)
          .flatMap: _ =>
            after(50):
              val focused = dom.document.activeElement
              check(box.contains(focused), s"$theme: the focus is not in the dialog, but on ${focused.tagName}")
              same(focused.tagName, "H3", s"$theme: the heading does not have the first focus")
              same(outline(focused), "none", s"$theme: the dialog opens with a focus frame")
          .transform: outcome =>
            root.unmount()
            outcome

  for theme <- Seq("islands", "islands-dark", "drafting") do
    test(s"$theme: the dialog of the keyboard shortcuts opens with no focus frame"):
      val owner = ManualOwner()
      withGraphvizAsync: graphviz =>
        val state    = ViewerState(ViewTarget.diagram("app-look"), graphviz, initialSource = Some("digraph { a }"))(using owner)
        val commands = Commands(state, RouterCommands(Router()))
        opensWithNoFrame(theme)(HelpDialog(_, commands))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

    test(s"$theme: the Preferences dialog opens with no focus frame"):
      opensWithNoFrame(theme): open =>
        PreferencesDialog(
          open = open,
          currentTheme = Signal.fromValue(None),
          onSelectTheme = _ => (),
          promptLabelBeforeNewNode = Var(false),
          enable3D = Var(false),
          mermaidSheet = Var(false),
          diagramDarkColors = Var(false),
          canvasPattern = Var(CanvasPattern.Theme)
        )
