package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples.{ExampleEngine, ExampleSource}
import org.jpablo.graphexplorer.viewer.backends.graphviz.{DotExamples, Graphviz}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.components.{AboutDialog, CanvasPattern, Command, PreferencesDialog, PreferencesEntry, RouterCommands, SystemScheme, resolveTheme}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{ThumbnailRenderer, ThumbnailView, ViewerSettings}
import org.jpablo.graphexplorer.viewer.telemetry.Telemetry
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.Icons.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{MenuOption, Sep}
import org.jpablo.graphexplorer.viewer.widgets.{AlertBox, AlertTone, Button, ConfirmDialog, Dropdown, EmptyState, MenuEntry, MenuPlace, SplitButton, ghost, primary, small}
import org.jpablo.graphexplorer.viewer.widgets.{FilterChips, IconRadioGroup, InputBox, InputVariant, SelectBox, SelectVariant}

import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

enum SortOption derives CanEqual:
  case LastModified, Title, CreationDate

  def label: String = this match
    case LastModified => "Last modified"
    case Title        => "Title"
    case CreationDate => "Creation date"

object SortOption:
  /** Newest first, so a diagram you just made is at the top of the library. */
  val default = CreationDate

  /** Reads a persisted name, tolerating one this build no longer has. `valueOf`
    * would throw, and the caller is `ViewerSettings` — where one bad field costs
    * the user every OTHER setting, since a failed parse falls back to `empty`
    * and the sync writes that back.
    */
  def parse(stored: Option[String]): SortOption =
    stored.flatMap(name => values.find(_.toString == name)).getOrElse(default)

/** How the library section shows its diagrams. Thumbnail cards help a person
  * find a diagram by its shape. Compact rows help a person find a diagram by
  * its name and its date. `ViewerSettings.libraryListMode` stores the value,
  * so the cases name the two renderers and not abstract "modes".
  */
enum LibraryViewMode derives CanEqual:
  case Cards, Rows

/** The tabs of the home page. Library has the diagrams and the boards of the
  * user. Examples has the examples of the app. The name of a case is the text
  * of its tab, and `ViewerSettings.libraryTab` stores that name.
  */
enum LibraryTab derives CanEqual:
  case Library, Examples

object LibraryTab:
  val default = Library

  /** Reads a stored name. No name, or a name that this build does not have,
    * reads as the default, for the same reason as `SortOption.parse`.
    */
  def parse(stored: Option[String]): LibraryTab =
    stored.flatMap(name => values.find(_.toString == name)).getOrElse(default)

/** The facet of the section headings of the Examples tab. The name of a case
  * is the value of its option, and `ViewerSettings.examplesGroupBy` stores
  * that name.
  */
enum ExamplesGroupBy derives CanEqual:
  case LayoutType, Engine

  def label: String = this match
    case LayoutType => "Group by layout type"
    case Engine     => "Group by engine"

object ExamplesGroupBy:
  val default = LayoutType

  /** Reads a stored name. No name, or a name that this build does not have,
    * reads as the default, for the same reason as `SortOption.parse`.
    */
  def parse(stored: Option[String]): ExamplesGroupBy =
    stored.flatMap(name => values.find(_.toString == name)).getOrElse(default)

/** The facets of the Examples tab, as pure functions of the settings. */
private[library] object ExampleFacets:

  /** Reads a stored engine. An unknown name reads as all engines. */
  def engine(s: ViewerSettings): Option[ExampleEngine] =
    s.examplesEngine.flatMap(name => ExampleEngine.values.find(_.toString == name))

  /** The examples that the Engine chip keeps. */
  def ofEngine(engine: Option[ExampleEngine]): Seq[(String, ExampleSource)] =
    DotExamples.shownExamples.toSeq.filter((_, e) => engine.forall(_ == e.engine))

  /** The options of the Layout type select: the layout types of the examples that the Engine chip keeps. */
  def layoutTypes(engine: Option[ExampleEngine]): Seq[String] =
    DotExamples.layoutTypesOf(ofEngine(engine).map(_._2))

  /** Reads a stored layout type. A layout type that is not an option for the
    * Engine chip reads as all layout types.
    */
  def layoutType(s: ViewerSettings): Option[String] =
    s.examplesLayoutType.filter(layoutTypes(engine(s)).contains)

  /** The groups of the tab, in their order, with the examples that the two
    * filters keep. An empty group is not in the list.
    */
  def groups(
      groupBy:    ExamplesGroupBy,
      engine:     Option[ExampleEngine],
      layoutType: Option[String]
  ): Seq[(String, Seq[(String, ExampleSource)])] =
    val kept = ofEngine(engine).filter((_, e) => layoutType.forall(_ == e.layoutType))
    val groups = groupBy match
      case ExamplesGroupBy.LayoutType =>
        DotExamples.layoutTypesOf(kept.map(_._2)).map(t => t -> kept.filter(_._2.layoutType == t))
      case ExamplesGroupBy.Engine =>
        ExampleEngine.values.toSeq.map(e => e.toString -> kept.filter(_._2.engine == e))
    groups.filter(_._2.nonEmpty)

def LibraryView(
    graphviz:       Graphviz,
    router:         Router,
    routerCmds:     RouterCommands,
    viewerSettings: Var[ViewerSettings],
    setTheme:       String => Unit
) =
  val aboutDialogOpen       = Var(false)
  val preferencesDialogOpen = Var(false)
  // Preferences has the same settings on this page and on the page of a
  // diagram, also the settings that have an effect only on a diagram. Each Var
  // is a view of one field, as the view mode of `libraryBody`.
  val promptLabelVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.promptLabelBeforeNewNode)((s, b) => s.copy(promptLabelBeforeNewNode = b))
  val wrapSourceLinesVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.wrapSourceLines)((s, b) => s.copy(wrapSourceLines = b))
  val enable3DVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.enable3D)((s, b) => s.copy(enable3D = b))
  val mermaidSheetVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.mermaidSheet)((s, b) => s.copy(mermaidSheet = b))
  val diagramDarkColorsVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.diagramDarkColors)((s, b) => s.copy(diagramDarkColors = b))
  // The thumbnails use the canvas pattern of the document element, as the canvas does.
  val canvasPatternVar: Var[CanvasPattern] =
    viewerSettings.zoomLazy(s => CanvasPattern.fromStored(s.canvasPattern))((s, p) =>
      s.copy(canvasPattern = Option.when(p != CanvasPattern.Theme)(p.toString))
    )

  // The detail toolbar's gear menu minus the entries that need a diagram open
  // (keyboard shortcuts). Same labels and order as Toolbar.gearMenu.
  val gearMenu: Signal[Seq[MenuEntry[() => Unit]]] =
    Signal.fromValue(
      Seq(
        PreferencesEntry.menuOption(() => preferencesDialogOpen.set(true)),
        Sep,
        MenuOption("About Graph Explorer", () => aboutDialogOpen.set(true), icon = Some("bi-info-circle")),
        MenuOption(
          "Source on GitHub",
          () => { dom.window.open("https://github.com/jpablo/graph-explorer/tree/viewer", "_blank"); () },
          icon = Some("bi-github")
        )
      )
    )

  div(
    idAttr := "projects-view",
    // The thumbnails follow the setting for the sheet behind a Mermaid drawing.
    cls(MermaidBackend.noSheetClass) <-- mermaidSheetVar.signal.map(!_),
    // The thumbnails show the canvas pattern of the setting.
    canvasPatternVar.signal --> (pattern => CanvasPattern.applyTo(dom.document.documentElement, pattern)),
    onMountCallback: _ =>
      // The detail page persists settings through its own Var, so the one we
      // were handed can be stale by now (e.g. a theme picked while viewing a
      // diagram). Refresh from storage so the selector shows the truth and a
      // write from here cannot clobber other settings with stale values.
      viewerSettings.set(Library.readViewerSettings())
      // On the desktop, a different tool can change a file at any time. Read
      // the files again, for the titles and the thumbnails.
      Library.desktop.foreach(_.readFiles())
      val t0 = Telemetry.nowMs()
      val navDtMs = Telemetry.consumeNavigationStartMs(Router.homePath)
      Telemetry.log(
        "home.mount",
        "dtSinceNavMs" -> navDtMs.getOrElse(-1.0)
      )
      dom.window.requestAnimationFrame(_ => Telemetry.log("home.raf1", "dtSinceMountMs" -> (Telemetry.nowMs() - t0)))
    ,
    onUnmountCallback: _ =>
      Telemetry.log("home.unmount"),
    PreferencesEntry.onKey(Val(()), Platform.isMac)(_ => preferencesDialogOpen.set(true)),
    libraryNavbar(gearMenu),
    AboutDialog(aboutDialogOpen),
    // The question before a removal of a diagram or a board.
    ConfirmDialog(),
    PreferencesDialog(
      open = preferencesDialogOpen,
      currentTheme = viewerSettings.signal.map(_.currentTheme),
      onSelectTheme = theme =>
        viewerSettings.update(_.copy(currentTheme = theme))
        setTheme(resolveTheme(theme, SystemScheme.isDark.now()))
      ,
      promptLabelBeforeNewNode = promptLabelVar,
      wrapSourceLines = wrapSourceLinesVar,
      enable3D = enable3DVar,
      mermaidSheet = mermaidSheetVar,
      diagramDarkColors = diagramDarkColorsVar,
      canvasPattern = canvasPatternVar
    ),
    libraryBody(graphviz, router, routerCmds, viewerSettings)
  )

/** The title bar of the home page: the name of the app, and the settings menu. */
private[library] def libraryNavbar(gearMenu: Signal[Seq[MenuEntry[() => Unit]]]): HtmlElement =
  div(
    cls := "navbar bg-base-100",
    div(
      cls := "flex-1 flex items-center gap-2 ml-2",
      img(src := "/favicon.svg", cls := "h-6 w-6"),
      // The app's name, not a control: it carried `btn btn-ghost` and lit up on hover
      // while having no href and no click handler — an affordance promising nothing.
      span(cls := "text-xl font-semibold", "Graph Explorer")
    ),
    div(
      cls := "flex-none mr-2 flex items-center gap-2",
      // The detail toolbar's gear, mirrored here — same entries, same order.
      // Previously this was two loose icons plus a theme select sitting in the
      // bar, which is the arrangement the detail page had already abandoned
      // ("one gear instead of five loose icons + a theme select", Toolbar):
      // the theme was a page-level control here and a preference there, so the
      // same setting lived in two unrelated places. Behind the gear on both.
      Dropdown(
        // The trigger is a bare glyph, so without this it announces as
        // "button" — and the two controls it replaced here (info, source) both
        // had names. Same label on the detail toolbar's gear.
        title = aria.label := "Settings",
        options = gearMenu,
        onPick = _ --> (action => action()),
        icon = i(cls := "bi bi-gear"),
        place = MenuPlace.belowEnd
      )
    )
  )

/** The part of the home page under the top navbar: the notice, the tab strip,
  * and the content of the selected tab. The Library tab has the controls of
  * the list, the diagrams, and the boards. The Examples tab has the examples.
  * Only the selected tab is in the page, so a hidden tab renders no thumbnails.
  */
private[library] def libraryBody(
    graphviz:       Graphviz,
    router:         Router,
    routerCmds:     RouterCommands,
    viewerSettings: Var[ViewerSettings]
): HtmlElement =
  // Sort and kind filter are zooms over the settings Var, like the view mode
  // below: how you left the library is how you find it. Deliberately NOT the
  // search term — a persisted query would greet you with a library that looks
  // half-empty for a reason scrolled off the screen.
  val sortOptionVar: Var[SortOption] =
    viewerSettings.zoomLazy(s => SortOption.parse(s.librarySort))((s, o) => s.copy(librarySort = Some(o.toString)))
  val searchTermVar = Var("")
  // None = all kinds. Enumerated from DiagramFormat.values, so a new backend is
  // filterable without touching this component; stored by name for the same
  // reason (see ViewerSettings.libraryFormatFilter).
  val kindFilterVar: Var[Option[DiagramFormat]] =
    viewerSettings.zoomLazy(s => s.libraryFormatFilter.flatMap(name => DiagramFormat.values.find(_.toString == name)))(
      (s, f) => s.copy(libraryFormatFilter = f.map(_.toString))
    )
  // A zoom over the settings Var rather than a separate Var: the mount-time
  // settings refresh of LibraryView and the persistence sync both see it for free.
  val viewModeVar: Var[LibraryViewMode] =
    viewerSettings.zoomLazy(s => if s.libraryListMode then LibraryViewMode.Rows else LibraryViewMode.Cards)((s, m) =>
      s.copy(libraryListMode = m == LibraryViewMode.Rows)
    )
  // The selected tab, with the same zoom. The page opens on the last tab.
  val tabVar: Var[LibraryTab] =
    viewerSettings.zoomLazy(s => LibraryTab.parse(s.libraryTab))((s, t) =>
      s.copy(libraryTab = Option.when(t != LibraryTab.default)(t.toString))
    )
  val tabSignal = tabVar.signal.distinct
  // The previews adapt their colors to a dark theme with the setting of the canvas.
  val darkColors: Signal[Boolean] = viewerSettings.signal.map(_.diagramDarkColors).distinct
  // The three choices of the Examples tab, with the same zoom.
  val examplesGroupByVar: Var[ExamplesGroupBy] =
    viewerSettings.zoomLazy(s => ExamplesGroupBy.parse(s.examplesGroupBy))((s, g) =>
      s.copy(examplesGroupBy = Option.when(g != ExamplesGroupBy.default)(g.toString))
    )
  // A new Engine chip clears the layout type if the chip does not keep it.
  val examplesEngineVar: Var[Option[ExampleEngine]] =
    viewerSettings.zoomLazy(ExampleFacets.engine)((s, e) =>
      s.copy(
        examplesEngine = e.map(_.toString),
        examplesLayoutType = s.examplesLayoutType.filter(ExampleFacets.layoutTypes(e).contains)
      )
    )
  val examplesLayoutTypeVar: Var[Option[String]] =
    viewerSettings.zoomLazy(ExampleFacets.layoutType)((s, t) => s.copy(examplesLayoutType = t))

  def tabId(t: LibraryTab)   = s"library-tab-${t.toString.toLowerCase}"
  def tabIcon(t: LibraryTab) = t match
    case LibraryTab.Library  => "bi bi-folder"
    case LibraryTab.Examples => "bi bi-collection"

  // The size and the weight of the tabs are those of the old "Library" title.
  // The colors come from the theme: daisyUI draws the line under the selected
  // tab in its text color.
  def tabButton(t: LibraryTab) =
    button(
      typ    := "button",
      role   := "tab",
      idAttr := tabId(t),
      cls    := "tab gap-2 text-2xl font-bold flex-nowrap shrink-0",
      cls("tab-active") <-- tabSignal.map(_ == t),
      aria.selected <-- tabSignal.map(_ == t),
      onClick --> tabVar.set(t),
      span(cls := tabIcon(t)),
      t.toString
    )

  // The controls of the list of the diagrams. They do nothing for the examples,
  // so only the Library tab shows them.
  def listControls =
    div(
      cls := "flex flex-wrap justify-end items-center gap-2",
      // Search input
      InputBox(
        InputVariant.sm,
        cls := "library-search",
        i(cls := "bi bi-search"),
        input(
          cls         := "grow",
          tpe         := "search",
          placeholder := "Search the library",
          controlled(
            value <-- searchTermVar,
            onInput.mapToValue --> searchTermVar
          )
        )
      ),
      // Kind filter: one chip per format, one click to filter, the choice
      // stays visible; the widget's reset button restores All kinds.
      FilterChips(
        groupName  = "library-kind-filter",
        options    = DiagramFormat.values.toSeq,
        labelOf    = _.toString,
        selected   = kindFilterVar,
        resetTitle = "All kinds"
      ),
      // Sort dropdown
      SelectBox(
        SelectVariant.sm,
        cls := "h-8 w-auto",
        SortOption.values.toSeq.map { opt =>
          option(
            value := opt.toString,
            opt.label
          )
        },
        value <-- sortOptionVar.signal.map(_.toString),
        onChange.mapToValue.map(SortOption.valueOf) --> sortOptionVar
      ),
      // Cards ⇄ rows, next to the sort it complements: rows are the mode
      // where sorting by date actually reads as a sorted column.
      IconRadioGroup(
        Seq(
          (LibraryViewMode.Cards, "bi bi-grid", "View as cards"),
          (LibraryViewMode.Rows, "bi bi-list-ul", "View as list")
        ),
        viewModeVar
      )
    )

  // The controls of the Examples tab: the two filters, then the facet of the
  // section headings. They look like the controls of the Library tab.
  def examplesControls =
    div(
      cls := "flex flex-wrap justify-end items-center gap-2",
      FilterChips(
        groupName  = "examples-engine-filter",
        options    = DotExamples.shownEngines,
        labelOf    = _.toString,
        selected   = examplesEngineVar,
        resetTitle = "All engines"
      ),
      // The options follow the Engine chip. The options come before the value,
      // so that the select has the option of the value when the value arrives.
      SelectBox(
        SelectVariant.sm,
        cls        := "h-8",
        aria.label := "Layout type",
        option(value := "", "All layout types"),
        children <-- examplesEngineVar.signal
          .map(ExampleFacets.layoutTypes)
          .split(identity)((t, _, _) => option(value := t, t)),
        value <-- examplesLayoutTypeVar.signal.map(_.getOrElse("")),
        onChange.mapToValue.map(v => Option.when(v.nonEmpty)(v)) --> examplesLayoutTypeVar
      ),
      SelectBox(
        SelectVariant.sm,
        // Wide enough for its longest option, "Group by layout type".
        cls        := "h-8 w-48 shrink-0",
        aria.label := "Group examples by",
        ExamplesGroupBy.values.toSeq.map(g => option(value := g.toString, g.label)),
        value <-- examplesGroupByVar.signal.map(_.toString),
        onChange.mapToValue.map(ExamplesGroupBy.valueOf) --> examplesGroupByVar
      )
    )

  // What the Library tab shows, from the library and the controls. It is one signal, so that the parts of the tab
  // always agree. The tab makes it at each visit.
  def libraryContent: Signal[ShownLibrary] =
    // The tab mounts again after a visit to the Examples tab, and the search box keeps its text. Thus the first value is
    // the current term. An empty term counts at once: "Clear the search" must not wait.
    val term = searchTermVar.signal.changes
      .flatMapSwitch(t => if t.isEmpty then EventStream.fromValue(t) else EventStream.fromValue(t).delay(300))
      .startWith(searchTermVar.now())
    val languages = DefaultDiagramLanguages(graphviz)
    // The key is only the library index. Each entry is a synchronous `localStorage` read and a JSON parse of the full
    // payload. Thus this must NOT be in the combine below, because each new term then reads the whole library again.
    val cardInfos: Signal[(LibraryIndex, Map[DiagramId, DiagramCardInfo])] =
      Library.index.map: index =>
        index -> index.diagrams.flatMap(d => Library.diagramCardInfo(d.id, languages).map(d.id -> _)).toMap
    val query = term.combineWithFn(kindFilterVar.signal, sortOptionVar.signal)(LibraryQuery(_, _, _)).distinct
    cardInfos.combineWithFn(Library.boards, query): (indexed, boards, query) =>
      val (index, infos) = indexed
      Telemetry.time(
        "home.projects.computeCards",
        "projectsTotal" -> index.diagrams.size,
        "searchLen"     -> query.words.length,
        "sort"          -> query.sort.toString,
        "kind"          -> query.kind.fold("AllKinds")(_.toString)
      )(ShownLibrary(LibraryContent.of(index.diagrams, boards, infos, query), infos, query.sort))

  // The Library tab: the diagrams and the boards, or what to do when there is nothing.
  def libraryTab =
    val library = libraryContent
    val content = library.map(_.content)
    // The dates are relative ("5 minutes ago"), so the clock of the page moves them.
    val now     = EventStream.periodic(60_000).map(_ => js.Date.now().toLong).startWith(js.Date.now().toLong)
    val sort    = sortOptionVar.signal.distinct
    div(
      child.maybe <-- content.map(_.emptyCause).distinct.map(_.map(emptyLibrary(
        graphviz,
        routerCmds,
        darkColors,
        _,
        showExamples = () => tabVar.set(LibraryTab.Examples),
        clearSearch = () => searchTermVar.set(""),
        showAllKinds = () => kindFilterVar.set(None)
      ))),
      sectionTag(
        cls := "library-section",
        cls("hidden") <-- content.map(!_.hasDiagramSection),
        sectionHead("Diagrams", content.map(_.shownDiagrams.size)),
        div(
          idAttr := "projects-grid",
          cls    := "library-grid",
          cls("list-mode") <-- viewModeVar.signal.map(_ == LibraryViewMode.Rows),
          children <-- library.combineWithFn(viewModeVar.signal.distinct): (shown, viewMode) =>
            val render = viewMode match
              case LibraryViewMode.Cards => diagramCard(graphviz, router, darkColors, _, _, shown.sort, now)
              case LibraryViewMode.Rows  => diagramRow(graphviz, router, darkColors, _, _, shown.sort, now)
            shown.content.shownDiagrams.map(d => render(shown.infos.get(d.id), d))
        ),
        child.maybe <-- content.map(_.shownDiagrams.isEmpty).distinct.map(Option.when(_)(
          p(cls := "library-section-empty", "There are no diagrams yet.")
        ))
      ),
      child.maybe <-- content.map(_.hasBoardSection).distinct.map(Option.when(_)(
        boardsSection(
          router,
          content.map(_.shownBoards).distinct,
          id => diagramDrawing(graphviz, id, id.value).map(d => d.amend(DiagramColors.follow(d.ref, darkColors))),
          sort,
          now,
          viewModeVar.signal.distinct
        )
      ))
    )

  // The grid of the examples: one section for each group, with a heading.
  // The tab names the grid, so it has no title. The split keeps the sections
  // and the cards that stay, so a filter does not draw their thumbnails again.
  def examplesGrid =
    div(
      idAttr := "examples-grid",
      children <-- examplesGroupByVar.signal
        .combineWithFn(examplesEngineVar.signal, examplesLayoutTypeVar.signal)(ExampleFacets.groups)
        .split(_._1): (group, _, groupSignal) =>
          exampleSection(graphviz, routerCmds, darkColors, group, groupSignal.map(_._2))
    )

  div(
    idAttr := "projects-body",
    libraryNotice,
    // The library navbar, with a background.
    div(
      cls := "navbar px-6 gap-2",
      // left side: the tab strip. It keeps one row and does not shrink: the
      // controls on the right wrap first in a narrow window.
      div(
        cls := "flex-1 shrink-0",
        div(
          role := "tablist",
          cls  := "tabs tabs-border tabs-lg flex-nowrap whitespace-nowrap",
          LibraryTab.values.toSeq.map(tabButton)
        )
      ),
      // right side
      div(
        cls := "flex flex-wrap justify-end items-center gap-2",
        // An empty library has nothing to search, to filter or to sort.
        child.maybe <-- tabSignal
          .combineWithFn(Library.index, Library.boards)((t, index, boards) =>
            t == LibraryTab.Library && !LibraryContent.isFirstStart(index.diagrams, boards)
          )
          .distinct
          .map(Option.when(_)(listControls)),
        child.maybe <-- tabSignal.map(t => Option.when(t == LibraryTab.Examples)(examplesControls)),
        // Both tabs have this button: a new diagram is a frequent start from either tab.
        createDiagramButton(routerCmds)
      )
    ),
    // The content of the selected tab. Only this tab is in the page.
    div(
      role := "tabpanel",
      aria.labelledBy <-- tabSignal.map(tabId),
      child <-- tabSignal.map:
        case LibraryTab.Library  => libraryTab
        case LibraryTab.Examples => examplesGrid
    )
  )

/** The Create Diagram button, with a menu at its right side.
  *
  * The button makes a general diagram in DOT, as before. The menu makes a specialized diagram in the home language
  * of its notation, with a starter text (docs/structure-editor/analysis.md, M.13). The ⌘K palette has the same
  * commands.
  */
private def createDiagramButton(routerCmds: RouterCommands) =
  val entries: Seq[MenuEntry[Command[Any]]] =
    routerCmds.createSpecializedDiagram.toSeq.map: (diagram, command) =>
      MenuOption(diagram.label, command, command.description)
  SplitButton(
    menuTitle = "Create a specialized diagram",
    entries   = entries,
    onSelect  = (command: Command[Any]) => command.execute(),
    menuId    = "create-diagram-menu"
  )(
    span().plusCircleIcon,
    "Create diagram",
    onClick --> routerCmds.createDiagram.execute()
  ).amend(idAttr := "create-diagram")

/** Clicking an example OPENS it; it lands in the library only if the reader asks
  * for it from the banner there. It used to create a copy on the way in, so
  * browsing the gallery silently filled the library with diagrams nobody chose.
  */
private val openExampleTitle = "Open this example (it is not added to your library)"

/** One group of the Examples tab: a heading with the name of the group and the
  * count of its cards, then the cards. The heading is smaller than the text of
  * the tabs, because the section is in the tab.
  */
private def exampleSection(
    graphviz:   Graphviz,
    routerCmds: RouterCommands,
    darkColors: Signal[Boolean],
    group:      String,
    examples:   Signal[Seq[(String, ExampleSource)]]
) =
  sectionTag(
    cls := "example-section",
    dataAttr("example-section") := group,
    h2(
      cls := "text-lg font-semibold mb-2",
      group,
      span(cls := "font-normal text-base-content/50", text <-- examples.map(e => s" · ${e.size}"))
    ),
    div(
      cls := "grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 gap-4",
      children <-- examples.split(_._1)((name, initial, _) => exampleCard(graphviz, routerCmds, darkColors, name, initial._2))
    )
  )

private def exampleCard(
    graphviz:   Graphviz,
    routerCmds: RouterCommands,
    darkColors: Signal[Boolean],
    name:       String,
    example:    ExampleSource
) = {

  val previewEnabled = Var(false)

  def enablePreview(): Unit =
    if !previewEnabled.now() then
      Telemetry.log("home.exampleThumb.visible", "example" -> name, "path" -> example.path)
      previewEnabled.set(true)

  div(
    cls := "example-card card",
    dataAttr("example-name") := name,
    figure(
      div(
        cls := "example-preview cursor-pointer",
        enableWhenFirstVisible(() => enablePreview()),
        // --- Generate SVG preview (lazy) ---
        child <-- previewEnabled.signal.map:
          case false =>
            div(
              cls   := "w-full h-full",
              title := openExampleTitle,
              onClick --> routerCmds.openExample.execute(Some(DotExamples.slugFor(name)))
            )
          case true =>
            div(
              cls := "w-full h-full",
              child <--
                DotExamples
                  .fetch(example)
                  .flatMapSwitch: (str, layout) =>
                    Telemetry.log("home.exampleThumb.start", "example" -> name, "path" -> example.path, "sourceChars" -> str.length)
                    ThumbnailRenderer
                      .processDotText(
                        graphviz,
                        DotText(str),
                        // An example with a layout file draws its card with that layout, as the example opens.
                        ThumbnailView.of(DiagramMetadata(), layout),
                        telemetryContext = Seq(
                          "example" -> name,
                          "path"    -> example.path
                        )
                      )
                  .map: svgElement =>
                    previewDrawing(svgElement, darkColors).amend(
                      title := openExampleTitle,
                      onClick --> routerCmds.openExample.execute(Some(DotExamples.slugFor(name)))
                    )
            )
      )
    ),
    div(
      cls := "card-body",
      // An h3: the h2 is the heading of the section. The title holds only the name, cut to two lines; the
      // `title` attribute shows the full name on hover.
      h3(
        cls := "text-sm font-semibold leading-snug line-clamp-2 break-words",
        dataAttr("card-title") := "",
        title                  := name,
        name
      ),
      // The badges are in their own row, so a long name cannot push them out of the card. The layout word
      // qualifies the format badge.
      div(
        cls := "card-badges",
        formatBadge(example.format),
        qualifierBadge(example.layoutWord)
      )
    )
  )
}

/** The lines of [[Library.notice]], until the person closes them: the report
  * of a migration, or a failure of an open.
  */
private[library] def libraryNotice =
  div(
    child.maybe <-- Library.notice.signal.map:
      _.map: lines =>
        AlertBox(
          AlertTone.Info,
          cls    := "mx-6 mt-4 flex items-start gap-2",
          idAttr := "library-notice",
          div(cls := "flex-1 text-sm", lines.map(line => p(line))),
          Button("Close", onClick --> Library.notice.set(None)).small
        )
  )

/** The boards: a control that makes a board, and one card for each board
  * (ADR 0003). The web app keeps a board in the browser. The desktop app
  * keeps it as a `.gxboard` file with a library entry.
  *
  * @param boards    the boards that the section shows
  * @param drawingOf the drawing of a diagram for the picture of a board
  */
private[library] def boardsSection(
    router:     Router,
    boards:     Signal[List[BoardSummary]] = Library.boards,
    drawingOf:  DiagramId => Signal[BoardPreview.Drawing] = _ => Val(svg.svg()),
    sort:       Signal[SortOption] = Val(SortOption.default),
    now:        Signal[Long] = Val(js.Date.now().toLong),
    viewMode:   Signal[LibraryViewMode] = Val(LibraryViewMode.Cards)
): HtmlElement =
  sectionTag(
    idAttr := "boards-grid",
    cls    := "library-section",
    sectionHead(
      "Boards",
      boards.map(_.size),
      Button(
        idAttr := "new-board",
        i(cls := "bi bi-plus-lg"),
        "New board",
        onClick --> (_ => showBoard(router, Library.newBoard()))
      ).small
    ),
    div(
      cls := "library-grid",
      cls("list-mode") <-- viewMode.map(_ == LibraryViewMode.Rows),
      children <-- boards.combineWithFn(sort, viewMode): (shown, sort, viewMode) =>
        shown.map: board =>
          val item             = boardItem(router, board, sort, now, drawingOf)
          val mods: Seq[Mods] = Seq(cls := "board-card", dataAttr("board-id") := board.id)
          viewMode match
            case LibraryViewMode.Cards => itemCard(item, mods*)
            case LibraryViewMode.Rows  => itemRow(item, mods*)
    ),
    child.maybe <-- boards.map(_.isEmpty).distinct.map(Option.when(_)(
      p(cls := "library-section-empty", "A board shows many diagrams on one canvas.")
    ))
  )

/** The heading of a section of the page: its name, the count of its objects, and its control. */
private def sectionHead(name: String, count: Signal[Int], control: Mods*): Div =
  div(
    cls := "library-section-head",
    h2(name, span(cls := "library-count", child.text <-- count.map(_.toString))),
    control
  )

/** The examples of the first start, in their order. Each name is a name of the Examples tab. */
private[library] val firstExamples: Seq[String] =
  Seq("Hierarchical: CI/CD pipeline", "Sequence Diagram", "Clustered: Cloud deployment", "Type hierarchy: Scala ADTs")

/** The Library tab with nothing in it: what is not here, and the next steps. */
private def emptyLibrary(
    graphviz:     Graphviz,
    routerCmds:   RouterCommands,
    darkColors:   Signal[Boolean],
    cause:        EmptyLibrary,
    showExamples: () => Unit,
    clearSearch:  () => Unit,
    showAllKinds: () => Unit
): HtmlElement =
  cause match
    case EmptyLibrary.FirstStart =>
      div(
        idAttr := "library-first-start",
        EmptyState(
          "bi-diagram-3",
          "Make your first diagram",
          Seq[Modifier[HtmlElement]](
            "Draw it on the canvas, or write it as text.",
            br(),
            if Library.isDesktop then "Each diagram is a file on this computer." else "Your diagrams stay in this browser."
          )
        )(
          Button("Create diagram", onClick --> (_ => routerCmds.createDiagram.execute())).primary.small
        ),
        sectionTag(
          cls := "library-section",
          div(
            cls := "library-section-head",
            h2("Or look at an example"),
            Button("See all the examples", onClick --> (_ => showExamples())).small.ghost
          ),
          div(
            cls := "library-grid library-grid-small",
            firstExamples.flatMap(name => DotExamples.shownExamples.get(name).map(exampleCard(graphviz, routerCmds, darkColors, name, _)))
          )
        )
      )
    case EmptyLibrary.NothingFound(words, kind) =>
      div(
        idAttr := "library-nothing-found",
        role   := "status",
        (words, kind) match
          case ("", Some(k)) =>
            EmptyState("bi-funnel", s"No $k diagrams", s"The list shows only $k diagrams now.")(
              Button("Show all kinds", onClick --> (_ => showAllKinds())).small
            )
          case (_, None) =>
            EmptyState("bi-search", s"Nothing found for “$words”", "The search reads the names of the diagrams and the boards.")(
              Button("Clear the search", onClick --> (_ => clearSearch())).small
            )
          case (_, Some(k)) =>
            EmptyState("bi-search", s"No $k diagram found for “$words”", s"The list shows only $k diagrams now.")(
              Button("Clear the search", onClick --> (_ => clearSearch())).small,
              Button("Show all kinds", onClick --> (_ => showAllKinds())).small
            )
      )
