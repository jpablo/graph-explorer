package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.scalajs.dom

/** The Preferences window with settings of its own, for the specs that open it. */
final class PreferencesFixture(isOpen: Boolean = true):
  val open              = Var(isOpen)
  val theme             = Var(Option.empty[String])
  val promptLabel       = Var(true)
  val wrapSourceLines   = Var(false)
  val enable3D          = Var(false)
  val mermaidSheet      = Var(true)
  val diagramDarkColors = Var(true)
  val canvasPattern     = Var(CanvasPattern.Theme)

  val dialog: HtmlElement =
    PreferencesDialog(
      open = open,
      currentTheme = theme.signal,
      onSelectTheme = theme.set,
      promptLabelBeforeNewNode = promptLabel,
      wrapSourceLines = wrapSourceLines,
      enable3D = enable3D,
      mermaidSheet = mermaidSheet,
      diagramDarkColors = diagramDarkColors,
      canvasPattern = canvasPattern
    )

  private def all(selector: String): Seq[dom.html.Element] =
    dialog.ref.querySelectorAll(selector).toSeq.collect { case e: dom.html.Element => e }

  def window: Option[dom.html.Element]                  = all(".gx-preferences").headOption
  def tabs: Seq[dom.html.Element]                       = all("[role=tab]")
  def tab(s: PreferencesSection): dom.html.Element      = tabs.find(_.textContent.trim == s.toString).get
  def selected: Seq[String]                             = tabs.filter(_.getAttribute("aria-selected") == "true").map(_.textContent.trim)
  def show(s: PreferencesSection): Unit                 = tab(s).click()
  def settingNames: Seq[String]                         = all(".gx-setting-name").map(_.textContent)
  def switch(name: String): dom.html.Input              = all(".gx-setting").find(_.querySelector(".gx-setting-name").textContent == name).get.querySelector("input").asInstanceOf[dom.html.Input]
  def themeCards: Seq[dom.html.Element]                 = all(s"[$themeChoiceAttr]")
  def themeCard(theme: String): dom.html.Element        = themeCards.find(_.getAttribute(themeChoiceAttr) == theme).get
  def markedThemes: Seq[String]                         = themeCards.filter(_.getAttribute("aria-pressed") == "true").map(_.getAttribute(themeChoiceAttr))
