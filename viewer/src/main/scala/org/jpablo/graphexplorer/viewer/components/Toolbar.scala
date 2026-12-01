package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidShapes
import org.jpablo.graphexplorer.viewer.components.attributes.previews.{MermaidShapePreview, ShapePreview}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.minimal.defaultNodeTheme
import org.jpablo.graphexplorer.viewer.settings.{Drawer, NewNodeShapes}
import org.jpablo.graphexplorer.viewer.state.{UndoOps, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.*
import org.jpablo.graphexplorer.viewer.widgets.Icons.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{MenuOption, Sep}
import org.scalajs.dom
import org.scalajs.dom.svg.SVG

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

/** The single bar of chrome, zoned by frequency of use (see the top-bar design
  * study): navigation left · creation center · search/history/panels/settings
  * right. Occasional actions live inside menus or ⌘K, preferences behind the
  * gear — the bar itself carries only what gets hourly use.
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

  /** An action on the view at the time of the event. */
  type ViewAction = DiagramView => Unit

  /** A menu handler that runs the action of the option on the current view. */
  def onCurrentView(ep: EventProcessor[dom.MouseEvent, ViewAction]): Modifier[Anchor] =
    ep.compose(_.withCurrentValueOf(views)) --> ((action, view) => action(view))

  /** A tooltip that reads its text from the current view. The text is the
    * same for each view, so `distinct` keeps the DOM as it is.
    */
  def viewTip(tip: DiagramView => String): Signal[String] = views.map(tip).distinct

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

  def shapePreview(shape: Shape): ReactiveSvgElement[SVG] | String =
    ShapePreview(shape, 16).map(_()).getOrElse(shape.toString)

  val defaultShapePreview: ReactiveSvgElement[SVG] | String =
    shapePreview((defaultNodeTheme.getAs(Shape): Shape))

  /** The preview of a shape of the menu of a new node: the Graphviz preview, or the Mermaid preview of a figure. When
    * Mermaid draws a DOT source (`mermaid`), a Graphviz shape shows the figure that Mermaid draws for it.
    */
  def entryPreview(e: NewNodeShapes.Entry, mermaid: Boolean): ReactiveSvgElement[SVG] | String = e match
    case NewNodeShapes.Entry.Graphviz(shape) =>
      val figure = Option.when(mermaid)(MermaidShapes.shownShape(Some(shape.toString), rounded = false, None)).flatten
      figure.flatMap(f => MermaidShapePreview(f.name, 16)).map(_()).getOrElse(shapePreview(shape))
    case NewNodeShapes.Entry.Mermaid(figure) => MermaidShapePreview(figure, 16).map(_()).getOrElse(figure)

  // The shapes that the shape palette of the current view offers (ADR 0005): Graphviz shapes for a DOT source, Mermaid
  // figures for a Mermaid flowchart that Mermaid draws. A click reads the view.
  val shapePreviews: Signal[Seq[MenuEntry[ViewAction]]] =
    views.flatMapSwitch: view =>
      view.state.settingsDrawing.combineWithFn(view.state.settingsLanguage)((d, l) => (d, NewNodeShapes.offered(d, l))).distinct.map:
        (d, entries) =>
          entries.map: e =>
            MenuOption(
              elem = entryPreview(e, d.drawer == Drawer.Mermaid),
              value = (view: DiagramView) => view.state.createNodeMaybePrompt(e.attributes),
              description = None,
              shortcut = None
            )

  /** The options of a menu for the current view, its selection and the
    * context of its commands (ADR 0005, "Commands"). The view comes through one
    * `flatMapSwitch`, so the options never mix the commands of one view with
    * the selection of a different view. A switch renders the options again,
    * inside the dropdown. The dropdown button stays.
    *
    * The options recompute when the selection or the context changes: after
    * Freeze, the menu offers Arrange with no new selection. `distinct` keeps
    * the DOM when the offered commands stay the same.
    */
  def filteredMenu(cmds: Commands => Seq[Command[?] | Sep.type]): Signal[Seq[MenuEntry[ViewAction]]] =
    views.flatMapSwitch: view =>
      view.commands.offerInputs
        .map: (selection, context) =>
          cmds(view.commands).filter:
            case cmd: Command[?] => cmd.offered(selection, context)
            case _               => true
        .distinct
        .map:
          _.map:
            case cmd: Command[?] =>
              MenuOption(
                elem = cmd.shortLabel,
                value = (_: DiagramView) => cmd.execute(),
                description = Some(cmd.description.getOrElse(cmd.shortLabel)),
                shortcut = cmd.shortcut.map(_.toList)
              )
            case _ => Sep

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
    // The command key of the platform + B shows or hides the Library: ⌘B on a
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
      cls := "navbar-start gap-4",
      IconToggle(
        "bi-layout-sidebar",
        if isMac then "Toggle Library (⌘B)" else "Toggle Library (Ctrl+B)",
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
            // The title itself is the rename affordance; the pencil is the hint.
            span(
              cls   := "cursor-pointer hover:underline decoration-dotted underline-offset-4",
              title := "Rename diagram",
              text <-- diagramName,
              onClick(_.sample(views)) --> (_.commands.all.renameDiagram.execute())
            ),
            IconButtonTitled(
              "bi-pencil text-[.65rem]",
              "Change title",
              onClick(_.sample(views)) --> (_.commands.all.renameDiagram.execute())
            )(())
          )
        )
      )
    ),
    // -------- Creation --------
    div(
      cls := "navbar-center gap-2",
      div(
        cls := "flex-nowrap",
        // A command with no effect hides (ADR 0005, "Commands"). Examples: a render-only diagram has no graph, and a
        // source that does not parse has only a placeholder graph. The menu of shapes adds a node too, so it hides
        // with the button.
        display <-- views
          .flatMapSwitch(v => v.commands.offerInputs.map((s, c) => v.commands.all.newNode.offered(s, c)))
          .distinct
          .map(if _ then "" else "none"),
        Tooltip(
          viewTip(_.commands.all.newNode.labelWithShortcut),
          cls := TooltipPos.bottom,
          Button(
            cls := "gap-1 pl-1",
            i(cls := "bi bi-plus"),
            defaultShapePreview match
              case svg: ReactiveSvgElement[SVG] => span(svg)
              case str: String                  => span(str)
            ,
            onClick(_.sample(views)) --> (_.commands.all.newNode.execute())
          ).tiny
        ),
        // --- extra options ---
        Dropdown(
          title = emptyMod,
          options = shapePreviews,
          onClickHandler = onCurrentView,
          icon = i().threeDotsVertical,
          join = true,
          menuCls = "items-center"
        ).amend(cls := "dropdown-center ml-[-1px]")
      ),
      Dropdown(
        title = span("Add"),
        options = filteredMenu(_.sections.add),
        onClickHandler = onCurrentView,
        menuCls = MenuSize.menu
      ),
      Dropdown(
        title = span("Select"),
        options = filteredMenu(_.sections.select),
        onClickHandler = onCurrentView,
        menuCls = MenuSize.menu
      ),
      // Actions absorbs the old "Copy as" menu: exporting IS an action, and two
      // top-level menus for it was one of the junk-drawer symptoms. Import sits
      // in the same menu for the same reason, in its own group ABOVE export —
      // it is the mirror of it, and the pair reads as the document's two ends.
      // Not in "Add", which is additive: this replaces the whole document.
      Dropdown(
        title = span("Actions"),
        options = filteredMenu: commands =>
          import commands.sections
          // Built with List.concat rather than chained `++`: inferring across two
          // `Sep :: …` prepends widens the separator to MenuEntry[Nothing] and
          // the union collapses. One expected type, applied to every part.
          val importGroup: List[Command[?] | Sep.type] = Sep :: sections.importFrom
          val exportGroup: List[Command[?] | Sep.type] = Sep :: sections.exportAs
          List.concat(sections.actions, importGroup, exportGroup)
        ,
        onClickHandler = onCurrentView,
        menuCls = MenuSize.menu
      )
    ),
    // -------- Search · history · panels · settings --------
    div(
      cls := "navbar-end gap-2",
      CommandsPanel(views, isMac).amend(cls := "hidden lg:block"),
      div(
        cls := "gx-tool-group",
        historyButton("bi-arrow-counterclockwise", "toolbar-undo", "Undo", "Nothing to undo")(_.all.undo, _.undoLabel),
        historyButton("bi-arrow-clockwise", "toolbar-redo", "Redo", "Nothing to redo")(_.all.redo, _.redoLabel)
      ),
      PanelSectionToggles(views.map(_.state)).amend(cls := "gx-tool-group"),
      Dropdown(
        // Glyph-only trigger: names the button for screen readers, which
        // otherwise get "button". Matches the library navbar's gear.
        title = aria.label := "Settings",
        options = gearMenu,
        onClickHandler = onCurrentView,
        icon = i(cls := "bi bi-gear"),
        menuCls = "w-56"
      ).amend(cls := "dropdown-end")
    )
  )
