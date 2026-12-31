package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, Menus}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The theme of a person who chose no theme. Decided on 2026-12-29: `islands`, and `islands-dark` on a dark system.
  *
  * The rules:
  *   - A chosen theme stays, on a light system and on a dark system.
  *   - A stored theme that the app no longer has gives the default theme.
  *   - Before the app starts, the document has no theme attribute, and the styles give the colors of the same default
  *     theme. Thus the first paint and the app have the same colors.
  */
class DefaultThemeSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "DefaultThemeSpec"

  private val root = dom.document.documentElement

  test("with no stored theme, the theme is islands, or islands-dark on a dark system"):
    same(resolveTheme(None, systemIsDark = false), "islands")
    same(resolveTheme(None, systemIsDark = true), "islands-dark")

  test("a stored theme stays, on a light system and on a dark system"):
    for
      theme <- daisyThemes
      dark  <- Seq(false, true)
    do same(resolveTheme(Some(theme), dark), theme, s"the stored theme $theme, dark system: $dark")

  test("a stored theme that the app does not have gives the default theme"):
    same(resolveTheme(Some("dracula"), systemIsDark = false), "islands")
    same(resolveTheme(Some("dracula"), systemIsDark = true), "islands-dark")

  test("the page of the app names no theme, so the styles give the first colors"):
    val page = dom.DOMParser().parseFromString(AppStyles.indexHtml, dom.MIMEType.`text/html`)
    check(!page.documentElement.hasAttribute("data-theme"), "index.html has a theme")

  private val tokens = Seq("--color-base-100", "--color-base-300", "--color-base-content", "--color-primary", "--radius-box")

  private def tokensOf(style: dom.CSSStyleDeclaration): Seq[String] =
    tokens.map(style.getPropertyValue(_).trim)

  private def withThemeTokens(theme: String): Seq[String] =
    root.setAttribute("data-theme", theme)
    try tokensOf(dom.window.getComputedStyle(root))
    finally root.removeAttribute("data-theme")

  /** The rules of `rules` for a dark system, also from the rules inside a layer. */
  private def darkRules(rules: js.Dynamic): Seq[js.Dynamic] =
    (0 until rules.length.asInstanceOf[Int]).map(n => rules.item(n)).flatMap: rule =>
      if js.isUndefined(rule.cssRules) then Nil
      else if !js.isUndefined(rule.media) && rule.conditionText.toString.contains("prefers-color-scheme: dark") then
        (0 until rule.cssRules.length.asInstanceOf[Int]).map(n => rule.cssRules.item(n))
      else darkRules(rule.cssRules)

  test("with no theme on the document, the styles give the default theme of a light system"):
    AppStyles.withTheme(None):
      check(!dom.window.matchMedia("(prefers-color-scheme: dark)").matches, "precondition: the test browser is dark")
      Future.successful:
        same(tokensOf(dom.window.getComputedStyle(root)), withThemeTokens(resolveTheme(None, systemIsDark = false)))

  test("with no theme on the document, the styles give the default theme of a dark system"):
    AppStyles.withTheme(None):
      val sheet = dom.document.styleSheets.asInstanceOf[js.Dynamic]
      val rules = (0 until sheet.length.asInstanceOf[Int])
        .flatMap(n => darkRules(sheet.item(n).cssRules))
        .filter(_.selectorText.toString == ":root:not([data-theme])")
      check(rules.size == 1, s"${rules.size} rules for a document with no theme on a dark system, and not 1")
      Future.successful:
        same(
          tokensOf(rules.head.style.asInstanceOf[dom.CSSStyleDeclaration]).map(color),
          withThemeTokens(resolveTheme(None, systemIsDark = true)).map(color)
        )

  /** One text for one color: the rule and the computed style can write a color in two ways. */
  private def color(text: String): String =
    val probe = dom.document.createElement("i").asInstanceOf[dom.html.Element]
    probe.style.color = text
    if probe.style.color.isEmpty then text else probe.style.color

  test("the theme menu shows the default theme when no theme is stored"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    val view = render(box, ThemeSelect(Signal.fromValue(None), _ => ()))
    val marked = Menus.buttonsIn(box).flatMap:
      Menus.withOpen(_)(Menus.rowsOf(_).filter(_.querySelector(".bi-check-lg") != null).map(_.textContent.trim)).toSeq.flatten
    view.unmount()
    box.remove()
    same(marked, Seq(resolveTheme(None, SystemScheme.isDark.now())))
