package org.jpablo.graphexplorer.viewer.utils

import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js
import scala.scalajs.js.annotation.JSGlobal

/** The compiled styles of the app, for a test that checks the look.
  *
  * `scripts/test-app-css.mjs` compiles the styles before each test run (see `Test / jsEnvInput` in build.sbt). The
  * test page has no styles until a test asks for them here, because most tests measure a drawing with no styles.
  */
object AppStyles:

  @js.native
  @JSGlobal("gxAppStyles")
  private object Compiled extends js.Object:
    val css: String       = js.native
    val indexHtml: String = js.native

  /** The text of the page of the app. */
  def indexHtml: String = Compiled.indexHtml

  private val root = dom.document.documentElement

  /** Run `body` with the styles of the app and with `theme` on the document. `None` gives a document with no theme, as
    * index.html before the app starts. The end of `body` removes the styles, and puts the first theme back.
    */
  def withTheme[A](theme: Option[String])(body: => Future[A])(using ExecutionContext): Future[A] =
    val before = Option(root.getAttribute("data-theme"))
    val sheet  = dom.document.createElement("style")
    sheet.textContent = Compiled.css
    dom.document.head.appendChild(sheet)
    setTheme(theme)
    Future.unit
      .flatMap(_ => body)
      .transform: outcome =>
        sheet.remove()
        setTheme(before)
        outcome

  private def setTheme(theme: Option[String]): Unit =
    theme match
      case Some(name) => root.setAttribute("data-theme", name)
      case None       => root.removeAttribute("data-theme")
