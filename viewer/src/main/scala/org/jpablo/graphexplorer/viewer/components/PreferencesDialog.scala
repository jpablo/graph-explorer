package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.{IconButtonTitled, MenuEntry, SettingsWindow, Toggle}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

/** A section of Preferences, in the order of the list. */
enum PreferencesSection(val icon: String) derives CanEqual:
  case Appearance extends PreferencesSection("bi-palette")
  case Canvas extends PreferencesSection("bi-grid-3x3")
  case Editing extends PreferencesSection("bi-pencil")
  case Experimental extends PreferencesSection("bi-lightbulb")

object PreferencesSection:

  /** The section that the key `key` selects when `from` is the selected section. `None` when the key selects nothing.
    *
    * The list is a column, and a row in a narrow window. Thus the two pairs of arrow keys work. The last section and the
    * first one are neighbors.
    */
  def afterKey(from: PreferencesSection, key: String): Option[PreferencesSection] =
    def at(index: Int) = Some(fromOrdinal(Math.floorMod(index, values.length)))
    key match
      case KeyValue.ArrowDown | KeyValue.ArrowRight => at(from.ordinal + 1)
      case KeyValue.ArrowUp | KeyValue.ArrowLeft    => at(from.ordinal - 1)
      case KeyValue.Home                            => at(0)
      case KeyValue.End                             => at(values.length - 1)
      case _                                        => None

/** The ways to open Preferences: the command, the row of the settings menu, the key, and "Settings…" in the app menu of
  * macOS.
  *
  * The library page has no [[Commands]], so the two pages share these values and not the command. Thus each way shows
  * the same name and the same keys.
  */
object PreferencesEntry:
  val name        = "Preferences"
  val description = "Change the settings: the theme, the canvas and the editor"
  val icon        = "bi-sliders"
  val shortcut    = Shortcut(",", meta = true)

  /** The row of the settings menu. */
  def menuOption[A](action: A, isMac: Boolean = Platform.isMac): MenuEntry[A] =
    MenuEntry.MenuOption(s"$name…", action, Some(description), Some(shortcut.text(isMac)), Some(icon))

  /** The event of "Settings…" in the app menu of macOS. The desktop shell sends it to the window of the page
    * (`menu_event_script` in `desktop/src-tauri/src/menu.rs`).
    */
  private val onMenuItem = eventProp[dom.Event]("ge:menu.settings")

  /** Opens Preferences for the key and for the item of the app menu. A page mounts it one time.
    *
    * The key is the command key of the platform + the comma: ⌘, on a Mac, and Ctrl+, on Windows and Linux. The listener
    * is on the document, so the key also works when the source editor has the focus.
    *
    * With a dialog open, the key and the item do nothing. The page takes the key in that case too, for two reasons. A
    * browser opens its own settings with the key. In the desktop app, the menu has the same key, and WebKit gives the key
    * to the menu when the page does not take it. Thus one press of the key has one effect.
    *
    * @param page what `open` needs. The function reads it at the time of the key or of the event.
    */
  def onRequest[A](page: Signal[A], isMac: Boolean)(open: A => Unit): Modifier[HtmlElement] =
    def openOver(page: A): Unit =
      if dom.document.querySelector("dialog[open]") == null then open(page)
    Seq[Modifier[HtmlElement]](
      documentEvents(_.onKeyDown)
        .filter(e => e.key == shortcut.key && !e.shiftKey && !e.altKey && Platform.commandKey(e.metaKey, e.ctrlKey, isMac))
        .withCurrentValueOf(page) --> { (e, page) =>
        e.preventDefault()
        openOver(page)
      },
      windowEvents(_ => onMenuItem).withCurrentValueOf(page) --> { (_, page) => openOver(page) }
    )

/** The preferences of the app: a list of sections at the left, and the page of the selected section at the right.
  *
  * The parameters are the single settings and not a [[ViewerState]]. The library page has no ViewerState, only the
  * stored `ViewerSettings`, and it shows this same dialog. Each parameter writes to a Var that the page stores, so a
  * change applies at once and there is nothing to save here.
  *
  * `currentTheme` is `None` when the app follows the system (see [[chosenTheme]]).
  */
def PreferencesDialog(
    open:                     Var[Boolean],
    currentTheme:             Signal[Option[String]],
    onSelectTheme:            Option[String] => Unit,
    promptLabelBeforeNewNode: Var[Boolean],
    wrapSourceLines:          Var[Boolean],
    enable3D:                 Var[Boolean],
    mermaidSheet:             Var[Boolean],
    diagramDarkColors:        Var[Boolean],
    canvasPattern:            Var[CanvasPattern]
): HtmlElement =
  // The dialog keeps the section between two visits of the same page.
  val section = Var(PreferencesSection.Appearance)

  def page(s: PreferencesSection): HtmlElement =
    s match
      case PreferencesSection.Appearance =>
        preferencesPage(
          settingGroup(
            None,
            switchRow(
              "follow-system",
              "Follow the system",
              s"${themeLabel(resolveTheme(None, systemIsDark = false))} on a light system, and " +
                s"${themeLabel(resolveTheme(None, systemIsDark = true))} on a dark system.",
              Toggle(
                currentTheme.map(chosenTheme(_).isEmpty),
                // With the switch off, the theme on the screen stays.
                on => onSelectTheme(Option.unless(on)(resolveTheme(None, SystemScheme.isDark.now())))
              )
            )
          ),
          choiceGroup("Theme", ThemePicker(currentTheme, theme => onSelectTheme(Some(theme))))
        )
      case PreferencesSection.Canvas =>
        preferencesPage(
          choiceGroup("Pattern", patternPicker(canvasPattern)),
          settingGroup(
            Some("Diagrams"),
            switchRow(
              "dark-colors",
              "Adapt the colors to a dark theme",
              "The canvas shows dark versions of the colors. The source does not change.",
              Toggle(diagramDarkColors)
            ),
            switchRow(
              "mermaid-sheet",
              "Sheet behind Mermaid drawings",
              "A page under the drawing, as Graphviz draws it. An export has it too.",
              Toggle(mermaidSheet)
            )
          )
        )
      case PreferencesSection.Editing =>
        preferencesPage(
          settingGroup(
            None,
            switchRow(
              "prompt-label",
              "Ask for the label of a new node",
              "A small window asks for it before the node goes on the canvas.",
              Toggle(promptLabelBeforeNewNode)
            ),
            switchRow(
              "wrap-lines",
              "Wrap long lines in the source",
              "The Source tab has a button for this too.",
              Toggle(wrapSourceLines)
            )
          )
        )
      case PreferencesSection.Experimental =>
        preferencesPage(
          settingGroup(
            None,
            switchRow(
              "view-3d",
              "3D view",
              "Adds a 3D button to the bar at the bottom of the canvas.",
              Toggle(enable3D)
            )
          )
        )

  SettingsWindow(open, "Preferences", cls := "gx-preferences")(
    div(
      cls := "gx-preferences-side",
      // The heading takes the first focus, so the window opens with no focus frame on a control.
      h3(tabIndex := -1, autoFocus := true, "Preferences"),
      sectionList(section)
    ),
    div(
      cls    := "gx-preferences-main",
      role   := "tabpanel",
      idAttr := sectionPanelId,
      aria.labelledBy <-- section.signal.map(sectionTabId),
      div(
        cls := "gx-preferences-head",
        h4(text <-- section.signal.map(_.toString)),
        IconButtonTitled("bi bi-x-lg", "Close", cls := "gx-preferences-close")(open.set(false))
      ),
      // A new page for each section, so each one starts at its top.
      child <-- section.signal.distinct.map(page)
    )
  )

private val sectionPanelId = "preferences-page"

private def sectionTabId(s: PreferencesSection): String = s"preferences-tab-${s.toString.toLowerCase}"

/** The list of the sections. Tab goes to the selected section, and the arrow keys select a different one. */
private def sectionList(section: Var[PreferencesSection]): HtmlElement =
  div(
    cls              := "gx-preferences-sections",
    role             := "tablist",
    aria.orientation := "vertical",
    PreferencesSection.values.toSeq.map: s =>
      val isSelected = section.signal.map(_ == s).distinct
      button(
        tpe           := "button",
        role          := "tab",
        idAttr        := sectionTabId(s),
        aria.controls := sectionPanelId,
        aria.selected <-- isSelected,
        tabIndex <-- isSelected.map(if _ then 0 else -1),
        onClick --> (_ => section.set(s)),
        // Without this, the glyph of the icon is a part of the name for a screen reader.
        i(cls := s"bi ${s.icon}", aria.hidden := true),
        s.toString
      )
    ,
    inContext: list =>
      onKeyDown --> { event =>
        PreferencesSection.afterKey(section.now(), event.key).foreach: next =>
          event.preventDefault()
          section.set(next)
          list.ref.querySelector(s"#${sectionTabId(next)}") match
            case tab: org.scalajs.dom.html.Element => tab.focus()
            case _                                 => ()
      }
  )

private def preferencesPage(groups: HtmlElement*): HtmlElement =
  div(cls := "gx-preferences-page", groups)

/** Rows with one setting in each row. */
private def settingGroup(name: Option[String], rows: HtmlElement*): HtmlElement =
  div(
    cls := "gx-setting-group",
    name.map(h5(_)),
    div(cls := "gx-setting-rows", rows)
  )

/** A setting with a picture for each choice. */
private def choiceGroup(name: String, choices: HtmlElement): HtmlElement =
  div(cls := "gx-setting-group", h5(name), choices)

/** A setting with a switch. A press on the text also changes the switch. */
private def switchRow(key: String, name: String, note: String, switch: Input): HtmlElement =
  val nameId = s"setting-$key"
  val noteId = s"setting-$key-note"
  label(
    cls := "gx-setting",
    span(
      cls := "gx-setting-text",
      span(idAttr := nameId, cls := "gx-setting-name", name),
      span(idAttr := noteId, cls := "gx-setting-note", note)
    ),
    switch.amend(aria.labelledBy := nameId, aria.describedBy := noteId)
  )

/** One tile for each pattern of the canvas.
  *
  * Each tile shows its pattern on the canvas color of the theme (`style.scss`, "Canvas patterns"). The first tile shows
  * the pattern of the current theme.
  */
private def patternPicker(canvasPattern: Var[CanvasPattern]): HtmlElement =
  val choiceAttr = htmlAttr(CanvasPattern.choiceAttr, StringAsIsCodec)
  val swatchAttr = htmlAttr(CanvasPattern.swatchAttr, StringAsIsCodec)
  div(
    cls        := "gx-choices",
    role       := "group",
    aria.label := "Canvas pattern",
    CanvasPattern.values.toSeq.map: pattern =>
      button(
        tpe        := "button",
        cls        := "gx-choice",
        choiceAttr := pattern.toString,
        aria.pressed <-- canvasPattern.signal.map(p => (p == pattern).toString),
        onClick.mapTo(pattern) --> canvasPattern,
        span(cls := "gx-canvas-swatch", swatchAttr := pattern.cssName, aria.hidden := true),
        span(cls := "gx-choice-name", pattern.label)
      )
  )

/** The dialog of the page of a diagram. Its settings are in the ViewerState, which stores them. */
def PreferencesDialog(state: ViewerState): HtmlElement =
  PreferencesDialog(
    open = state.preferencesDialogOpen,
    currentTheme = state.currentTheme.signal,
    onSelectTheme = state.currentTheme.set,
    promptLabelBeforeNewNode = state.promptLabelBeforeNewNode,
    wrapSourceLines = state.wrapSourceLines,
    enable3D = state.enable3D,
    mermaidSheet = state.mermaidSheet,
    diagramDarkColors = state.diagramDarkColors,
    canvasPattern = state.canvasPattern
  )
