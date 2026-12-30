package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.state.{UndoOps, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{MenuOption, Sep}
import org.scalajs.dom

/** The toolbar of one view. An example uses it, and a test.
  *
  * @param diagramName the title to show. A caller can give a fixed title.
  */
def Toolbar(
    diagramName: Signal[String],
    commands:    Commands,
    state:       ViewerState,
    isMac:       Boolean = Platform.isMac
): Div =
  Toolbar(Val(DiagramView(state, commands)), diagramName, state.leftPanelVisible, isMac)

/** The title bar: the path and the menu of the diagram at the left, and the
  * search, the history, the settings and the right panel at the right. The
  * button at each end opens and closes the panel at that side.
  *
  * The actions on the drawing are not here. They are in the bar of the canvas
  * ([[CreateToolbar]]), beside the thing that they change.
  *
  * The diagram workspace mounts this bar one time, and gives it the views one
  * after the other in `views`. Thus a switch of diagrams keeps the DOM nodes of
  * the bar.
  *
  * The labels, the tooltips and the shortcuts are the same for each view. The
  * menus and the title come from the current view through `flatMapSwitch`. A
  * click reads the view at the time of the click, not at construction.
  *
  * @param leftPanelVisible the visibility of the Library panel. The workspace
  *                         gives its own Var, because the value outlives each
  *                         view.
  */
def Toolbar(
    views:            Signal[DiagramView],
    diagramName:      Signal[String],
    leftPanelVisible: Var[Boolean],
    isMac:            Boolean
): Div =
  import ViewMenu.ViewAction

  /** An icon button for a step of the history of the current view.
    *
    * The button is disabled when the history has no step for it. The tooltip names the step, for example "Undo
    * Hide", or says `empty` ("Nothing to undo").
    */
  def historyButton(icon: String, buttonId: String, verb: String, empty: String)(
      command: Commands => Command[?],
      step:    UndoOps => Signal[Option[String]]
  ): Div =
    val steps = views.flatMapSwitch(v => step(v.state.history).map(s => (v, s)))
    val text  = steps.map((v, s) => command(v.commands).withShortcut(s.fold(empty)(label => s"$verb $label"))).distinct
    Tooltip(
      text,
      cls := TooltipPos.bottom,
      button(
        typ    := "button",
        idAttr := buttonId,
        cls    := "gx-icon-btn",
        aria.label <-- text,
        disabled <-- steps.map(_._2.isEmpty).distinct,
        i(cls := icon),
        onClick(_.sample(views)) --> (v => command(v.commands).execute())
      )
    )

  // Application-level entries, not document actions: preferences, help, about,
  // source. One gear instead of five loose icons + a theme select in the bar.
  // The labels are the same for each view, so `distinct` keeps the options.
  val gearMenu: Signal[Seq[MenuEntry[ViewAction]]] =
    views
      .map: view =>
        val help = view.commands.all.helpKeyboardShortcuts
        (help.shortLabel, help.description.getOrElse(""), help.shortcut.map(_.toList))
      .distinct
      .map: (helpLabel, helpDescription, helpShortcut) =>
        Seq(
          MenuOption(
            "Preferences…",
            (view: DiagramView) => view.state.preferencesDialogOpen.set(true),
            Some("Theme and editing preferences"),
            None
          ),
          MenuOption(
            helpLabel,
            (view: DiagramView) => view.commands.all.helpKeyboardShortcuts.execute(),
            Some(helpDescription),
            helpShortcut
          ),
          Sep,
          MenuOption("About Graph Explorer", (view: DiagramView) => view.commands.all.openAboutDialog.execute(), None, None),
          MenuOption(
            "Source on GitHub",
            (_: DiagramView) => { dom.window.open("https://github.com/jpablo/graph-explorer/tree/viewer", "_blank"); () },
            None,
            None
          )
        )

  div(
    idAttr := "toolbar",
    cls    := "navbar",
    // The command key of the platform + B shows or hides the left panel: ⌘B on a
    // Mac, Ctrl+B on Windows and Linux (see Platform.commandKey). The listener
    // is on the document, so the key also works when the source editor or the
    // Library has the focus. A key with Shift or Alt is not this key. The bar
    // mounts one time for all the views, so the page has one listener.
    documentEvents(_.onKeyDown).filter(e =>
      e.key.toLowerCase == "b" && !e.shiftKey && !e.altKey && Platform.commandKey(e.metaKey, e.ctrlKey, isMac)
    ) --> { e =>
      e.preventDefault()
      leftPanelVisible.update(!_)
    },
    // -------- Navigation --------
    div(
      cls := "navbar-start gap-2",
      IconToggle(
        "bi-layout-sidebar",
        if isMac then "Toggle the left panel (⌘B)" else "Toggle the left panel (Ctrl+B)",
        leftPanelVisible,
        // Start-aligned: this sits at the window's left edge, where the default
        // centre-aligned bubble clips off-screen.
        tipPos = TooltipPos.bottomStart,
        mods = idAttr := "toggle-library"
      ),
      // -------- Breadcrumbs --------
      div(
        cls := "breadcrumbs text-md py-0",
        ul(
          li(
            a(
              cls := "text-sm opacity-60",
              "Library",
              onClick(_.sample(views)) --> (_.commands.routerCmds.navigateHome.execute())
            )
          ),
          li(
            cls := "text-sm",
            // The title itself is the rename affordance.
            span(
              cls   := "cursor-pointer hover:underline decoration-dotted underline-offset-4",
              title := "Rename diagram",
              text <-- diagramName,
              onClick(_.sample(views)) --> (_.commands.all.renameDiagram.execute())
            )
          )
        )
      ),
      // The menu of the document: its name, and its two ends (import and export).
      // It is beside the breadcrumbs and not in them, because they clip what
      // goes past their box.
      Dropdown(
        title = aria.label := "Diagram menu",
        options = ViewMenu.offered(views): commands =>
          import commands.sections
          // Built with List.concat rather than chained `++`: inferring across two
          // `Sep :: …` prepends widens the separator to MenuEntry[Nothing] and
          // the union collapses. One expected type, applied to every part.
          val name: List[Command[?] | Sep.type]        = List(commands.all.renameDiagram)
          val importGroup: List[Command[?] | Sep.type] = Sep :: sections.importFrom
          val exportGroup: List[Command[?] | Sep.type] = Sep :: sections.exportAs
          List.concat(name, importGroup, exportGroup)
        ,
        onClickHandler = ViewMenu.onCurrentView(views),
        menuCls = MenuSize.menu
      ).amend(idAttr := "diagram-menu")
    ),
    // -------- Search · history · panels · settings --------
    div(
      cls := "navbar-end gap-2",
      CommandsPanel(views, isMac).amend(cls := "dropdown-end hidden sm:block"),
      div(
        cls := "gx-tool-group",
        historyButton("bi-arrow-counterclockwise", "toolbar-undo", "Undo", "Nothing to undo")(_.all.undo, _.undoLabel),
        historyButton("bi-arrow-clockwise", "toolbar-redo", "Redo", "Nothing to redo")(_.all.redo, _.redoLabel)
      ),
      Dropdown(
        // Glyph-only trigger: names the button for screen readers, which
        // otherwise get "button". Matches the library navbar's gear.
        title = aria.label := "Settings",
        options = gearMenu,
        onClickHandler = ViewMenu.onCurrentView(views),
        icon = i(cls := "bi bi-gear"),
        menuCls = "w-56"
      ).amend(cls := "dropdown-end"),
      RightPanelToggle(views.map(_.state))
    )
  )
