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
    val css: String            = js.native
    val indexHtml: String      = js.native
    val titleBarCss: String    = js.native
    val titleBarScript: String = js.native

  /** The text of the page of the app. */
  def indexHtml: String = Compiled.indexHtml

  /** All the styles of the app. */
  def css: String = Compiled.css

  /** The part of [[css]] that comes from `title-bar.scss`. */
  def titleBarCss: String = Compiled.titleBarCss

  /** The text of `title_bar.js`, which the macOS desktop app runs before the page. It is one function of the height of
    * the title bar.
    */
  def titleBarScript: String = Compiled.titleBarScript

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

  /** The selectors of all the rules of the page, also from the rules inside a layer or inside another rule. Call this in
    * the `body` of [[withTheme]].
    */
  def selectors(): Seq[String] =
    def in(rules: js.Dynamic): Seq[String] =
      (0 until rules.length.asInstanceOf[Int]).map(n => rules.item(n)).flatMap: rule =>
        val own    = if js.isUndefined(rule.selectorText) then Nil else Seq(rule.selectorText.toString)
        val nested = if js.isUndefined(rule.cssRules) then Nil else in(rule.cssRules)
        own ++ nested
    val sheets = dom.document.styleSheets.asInstanceOf[js.Dynamic]
    (0 until sheets.length.asInstanceOf[Int]).flatMap(n => in(sheets.item(n).cssRules))

  private def setTheme(theme: Option[String]): Unit =
    theme match
      case Some(name) => root.setAttribute("data-theme", name)
      case None       => root.removeAttribute("data-theme")
