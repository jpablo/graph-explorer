package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.components.{AboutDialog, CanvasPattern, Command, PreferencesDialog, RouterCommands}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.widgets.Icons.*
import org.jpablo.graphexplorer.viewer.widgets.{AlertBox, AlertTone, Button, ConfirmDialog, Dropdown, IconButton, MenuEntry, MenuPlace, SplitButton, small}
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{MenuOption, Sep}
import org.jpablo.graphexplorer.viewer.widgets.{FilterChips, IconRadioGroup, InputBox, InputVariant, SelectBox, SelectVariant, TooltipPos}
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat}
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples.{ExampleEngine, ExampleSource}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.state.{ThumbnailRenderer, ThumbnailView}
import org.jpablo.graphexplorer.viewer.telemetry.Telemetry
import org.jpablo.graphexplorer.viewer.models.DiagramId

import org.scalajs.dom

import scala.scalajs.js
import scala.concurrent.ExecutionContext.Implicits.global

enum SortOption derives CanEqual:
  case LastModified, Title, CreationDate

  def label: String = this match
    case LastModified => "Last Modified"
    case Title        => "Title"
    case CreationDate => "Creation Date"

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

/** Badge marking a card's diagram kind, so DOT and Mermaid documents are
  * distinguishable at a glance in the library and the examples gallery.
  * Text comes from the format itself; only the accent color is per-format,
  * with a neutral default so a new backend is badged without editing here.
  */
private val badgeColorByFormat = Map[DiagramFormat, String](
  DiagramFormat.DOT      -> "badge-neutral",
  DiagramFormat.Mermaid  -> "badge-secondary",
  DiagramFormat.PlantUML -> "badge-accent"
)

private def formatBadge(format: DiagramFormat) =
  val color = badgeColorByFormat.getOrElse(format, "badge-neutral")
  span(cls := s"badge badge-xs $color badge-outline shrink-0", format.toString)

/** The diagram's kind beside its format: `digraph`/`graph` for DOT, the header
  * keyword (flowchart, sequence, ...) for Mermaid. Ghost, not outline — it
  * qualifies the format badge rather than competing with it.
  */
private def kindBadge(info: DiagramCardInfo) =
  info.diagramKind.map(qualifierBadge)

/** A ghost badge that qualifies the format badge: the kind of a diagram, or the layout word of an example. */
private def qualifierBadge(text: String) =
  span(cls := "badge badge-xs badge-ghost shrink-0", text)

def LibraryView(
    graphviz:       Graphviz,
    router:         Router,
    routerCmds:     RouterCommands,
    viewerSettings: Var[ViewerSettings],
    setTheme:       String => Unit
) =
  val aboutDialogOpen       = Var(false)
  val preferencesDialogOpen = Var(false)
  // Same zoom trick as the view mode of `libraryBody` for the one editing
  // preference the dialog carries. It only takes effect on the detail page,
  // but a preference the user can see in one place and not the other is the
  // inconsistency this whole change is about.
  val promptLabelVar: Var[Boolean] =
    viewerSettings.zoomLazy(_.promptLabelBeforeNewNode)((s, b) => s.copy(promptLabelBeforeNewNode = b))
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
        MenuOption("Preferences…", () => preferencesDialogOpen.set(true), Some("Theme and editing preferences"), icon = Some("bi-sliders")),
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
    libraryNavbar(gearMenu),
    AboutDialog(aboutDialogOpen),
    // The question before a removal of a diagram or a board.
    ConfirmDialog(),
    PreferencesDialog(
      open = preferencesDialogOpen,
      currentTheme = viewerSettings.signal.map(_.currentTheme),
      onSelectTheme = theme =>
        viewerSettings.update(_.copy(currentTheme = Some(theme)))
        setTheme(theme)
      ,
      promptLabelBeforeNewNode = promptLabelVar,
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
      cls := "flex flex-wrap md:flex-nowrap justify-end items-center gap-2",
      // Search input
      InputBox(
        InputVariant.sm,
        i(cls := "bi bi-search"),
        input(
          cls         := "grow",
          tpe         := "search",
          placeholder := "Search library...",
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
        cls := "h-8",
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
      cls := "flex flex-wrap md:flex-nowrap justify-end items-center gap-2",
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

  // The grid of the diagrams, with the search filter.
  def projectsGrid =
    div(
      idAttr := "projects-grid",
      cls("list-mode") <-- viewModeVar.signal.map(_ == LibraryViewMode.Rows),
      children <-- {
        // The grid mounts again after a visit to the Examples tab, and the
        // search box keeps its text. Thus the first value is the current term.
        val debouncedSearch = searchTermVar.signal.changes
          .debounce(300)
          .startWith(searchTermVar.now())

        val languages = DefaultDiagramLanguages(graphviz)

        // The key is only the library index. Each entry is a synchronous
        // `localStorage` read and a JSON parse of the full payload. Thus this
        // must NOT be in the search, sort and filter combine below, because each
        // debounce tick then reads the whole library again. The thumbnails stay
        // lazy behind the IntersectionObserver in all cases.
        val cardInfoSignal: Signal[Map[DiagramId, DiagramCardInfo]] =
          Library.index.map: index =>
            index.diagrams.flatMap(d => Library.diagramCardInfo(d.id, languages).map(d.id -> _)).toMap

        Library.index
          .combineWithFn(debouncedSearch, sortOptionVar.signal, kindFilterVar.signal, cardInfoSignal, viewModeVar.signal):
            (index, searchTerm, sortOption, kindFilter, infos, viewMode) =>
              Telemetry.time(
                "home.projects.computeCards",
                "projectsTotal" -> index.diagrams.size,
                "searchLen"     -> searchTerm.length,
                "sort"          -> sortOption.toString,
                "kind"          -> kindFilter.fold("AllKinds")(_.toString),
                "view"          -> viewMode.toString
              ):
                // The search and the Title sort use the name that the card shows.
                // For a diagram that a person did not rename, that is the title of
                // the diagram. The stored name also still matches.
                def shownName(d: DiagramSummary) = infos.get(d.id).map(_.displayName).getOrElse(d.name)
                val filteredDiagrams = index.diagrams
                  .filter(d => s"${d.name} ${shownName(d)}".toLowerCase.contains(searchTerm.toLowerCase))
                  .filter(d => kindFilter.forall(k => infos.get(d.id).exists(_.format == k)))
                val sorted =
                  sortOption match
                    case SortOption.LastModified => filteredDiagrams.sortBy(-_.lastModified)
                    case SortOption.Title        => filteredDiagrams.sortBy(shownName(_).toLowerCase)
                    case SortOption.CreationDate => filteredDiagrams.sortBy(-_.creationTime)
                Telemetry.log("home.projects.cardsReady", "projectsShown" -> sorted.size)
                val render = viewMode match
                  case LibraryViewMode.Cards => diagramCard(graphviz, router, darkColors, _, _)
                  case LibraryViewMode.Rows  => diagramRow(graphviz, router, darkColors, _, _)
                sorted.map(d => render(infos.get(d.id), d))
      }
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
        child.maybe <-- tabSignal.map(t => Option.when(t == LibraryTab.Library)(listControls)),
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
        case LibraryTab.Library =>
          div(
            projectsGrid,
            // -------- Boards Section --------
            boardsSection(router)
          )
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
    "Create Diagram",
    onClick --> routerCmds.createDiagram.execute()
  ).amend(idAttr := "create-diagram")

/** Mount hooks that call `enable` the first time the element scrolls into view,
  * then disconnect. Falls back to eager when IntersectionObserver is absent.
  * Every thumbnail shell on this page mounts these, so the library only renders
  * previews the user actually scrolls to.
  */
private def enableWhenFirstVisible(enable: () => Unit): Seq[Modifier[HtmlElement]] =
  var observerOpt: Option[js.Dynamic] = None
  Seq(
    onMountCallback: ctx =>
      val ioCtor = js.Dynamic.global.selectDynamic("IntersectionObserver")
      if js.typeOf(ioCtor) == "function" then
        var obs: js.Dynamic = null
        obs = js.Dynamic.newInstance(ioCtor)(
          (entries: js.Array[js.Dynamic], _: js.Dynamic) =>
            val entry0 = entries(0)
            if entry0 != null && entry0.selectDynamic("isIntersecting").asInstanceOf[Boolean] then
              enable()
              if obs != null then obs.disconnect()
        )
        obs.observe(ctx.thisNode.ref)
        observerOpt = Some(obs)
      else
        enable()
    ,
    onUnmountCallback: _ =>
      observerOpt.foreach(_.disconnect())
      observerOpt = None
  )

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
    cls := "example-card card card-sm", // v5: card-compact became card-sm
    dataAttr("example-name") := name,
    figure(
      div(
        cls := "w-full h-32 overflow-hidden bg-base-200 flex items-center justify-center cursor-pointer",
        enableWhenFirstVisible(() => enablePreview()),
        // --- Generate SVG preview (lazy) ---
        child <-- previewEnabled.signal.map:
          case false =>
            div(
              cls := "w-full h-full p-1 flex items-center justify-center text-base-content/40 text-xs",
              "Loading preview…",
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
      cls := "card-body p-2",
      // An h3: the h2 is the heading of the section. The title holds only the name, cut to two lines; the
      // `title` attribute shows the full name on hover.
      h3(
        cls := "text-sm font-semibold text-center line-clamp-2 break-words",
        dataAttr("card-title") := "",
        title                  := name,
        name
      ),
      // The badges are in their own row, so a long name cannot push them out of the card. The layout word
      // qualifies the format badge.
      div(
        cls := "card-badges flex flex-wrap items-center justify-center gap-1",
        formatBadge(example.format),
        qualifierBadge(example.layoutWord)
      )
    )
  )
}

/** The rendered thumbnail of a diagram. The function reads the source and the
  * view of the diagram (the parts of its metadata and its layout that change
  * the drawing), renders them as the view does, and wraps the drawing to fill
  * the box of the caller. The card and the list row both use it, so the two
  * modes show a diagram preview in the same way.
  */
private def diagramThumbnail(graphviz: Graphviz, darkColors: Signal[Boolean], diagram: DiagramSummary): Signal[Div] =
  Library.diagramSource(diagram.id)
    .combineWith(Library.diagramView(diagram.id))
    .distinct
    .flatMapSwitch: (str, view) =>
      Telemetry.log(
        "home.thumb.start",
        "projectId"   -> diagram.id.value,
        "name"        -> diagram.name,
        "sourceChars" -> str.length
      )
      ThumbnailRenderer.processDotText(
        graphviz,
        DotText(str),
        view,
        telemetryContext = Seq(
          "projectId" -> diagram.id.value,
          "name"      -> diagram.name
        )
      )
    .map(previewDrawing(_, darkColors))

/** The drawing of a preview, which fills the box of the caller. Its colors
  * follow the theme and the setting `darkColors`, as on the canvas of the
  * editor.
  */
private def previewDrawing(drawing: ReactiveSvgElement[dom.svg.SVG], darkColors: Signal[Boolean]): Div =
  div(
    cls := "w-full h-full p-1 flex items-center justify-center",
    div(
      cls := "w-full h-full relative",
      div(
        cls := "absolute inset-0 w-full h-full",
        drawing.amend(
          svg.width               := "100%",
          svg.height              := "100%",
          svg.preserveAspectRatio := "xMidYMid meet",
          DiagramColors.follow(drawing.ref, darkColors)
        )
      )
    )
  )

private def logThumbVisible(diagram: DiagramSummary): Unit =
  Telemetry.log("home.thumb.visible", "projectId" -> diagram.id.value, "name" -> diagram.name)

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
  */
private[library] def boardsSection(router: Router) =
  div(
    idAttr := "boards-grid",
    div(
      cls := "flex items-center gap-3 mb-4",
      h1(
        cls := "text-2xl font-bold gap-2 flex",
        span(cls := "bi bi-easel"),
        "Boards"
      ),
      Button(
        idAttr := "new-board",
        span().plusCircleIcon,
        "New board",
        onClick --> (_ => showBoard(router, Library.newBoard()))
      ).small
    ),
    div(
      cls := "grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 gap-4",
      children <-- Library.boards.map(_.map(boardCard(router, _)))
    ),
    child.maybe <-- Library.boards.map: boards =>
      Option.when(boards.isEmpty):
        p(cls := "text-sm text-base-content/60", "A board shows many diagrams on one canvas.")
  )

/** Go to the board of `result`. A failure goes to the notice of the home page. */
private def showBoard(router: Router, result: scala.concurrent.Future[Either[String, Route]]): Unit =
  result.foreach:
    case Right(route)  => router.navigateTo(route)
    case Left(message) => Library.showNotice(Vector(message))

private def boardCard(router: Router, board: BoardSummary) =
  // The count follows the board, so that the card shows the count after a save.
  val items = Library.boardItemCount(board.id).map(_.map(count => if count == 1 then "1 item" else s"$count items"))
  // On the desktop, the time of the entry is not the time of the board file.
  val modified = Option.when(!Library.isDesktop)(s"Modified ${formatDate(board.lastModified)}")
  val removeLabel = if Library.isDesktop then "Remove from library" else "Delete board"
  val removeQuestion =
    if Library.isDesktop then "Remove this board from the library? The board file stays where it is."
    else "Delete this board? Its diagrams stay in the library."
  div(
    cls := "board-card card card-sm",
    dataAttr("board-id") := board.id,
    div(
      cls := "card-body p-3 flex-row items-center gap-3",
      a(
        cls  := "flex-1 min-w-0 flex items-center gap-3 cursor-pointer hover:text-primary transition-colors",
        role := "button",
        onClick --> (_ => showBoard(router, Library.openBoard(board.id))),
        i(cls := "bi bi-easel text-lg"),
        div(
          cls := "min-w-0",
          div(cls := "font-medium truncate", board.name),
          div(cls := "text-xs text-base-content/70", text <-- items.map(count => (count ++ modified).mkString(" · ")))
        )
      ),
      IconButton(if Library.isDesktop then "bi-x-circle" else "bi-trash", removeLabel, TooltipPos.left, cls := "danger")(
        ConfirmDialog.ask(removeQuestion, removeLabel)(Library.deleteBoard(board.id))
      )
    )
  )

/** Open a diagram of the list. A failure goes to the notice of the home page. */
private def openDiagram(router: Router, diagram: DiagramSummary): Unit =
  LibraryNavigation.open(router, diagram.id, message => Library.showNotice(Vector(message)))

/** The control that takes a diagram out of the library. On the desktop, the
  * file stays, so the control says "Remove from library".
  */
private def removeButton(diagram: DiagramSummary) =
  IconButton(if Library.isDesktop then "bi-x-circle" else "bi-trash", LibraryNavigation.removeLabel, TooltipPos.left, cls := "danger")(
    ConfirmDialog.ask(LibraryNavigation.removeQuestion, LibraryNavigation.removeLabel)(Library.deleteDiagram(diagram.id))
  )

/** The place of the thumbnail of a diagram whose file is missing or cannot be
  * read. It says why, and it does not open the diagram.
  */
private def problemPlaceholder(problem: String) =
  div(
    cls := "w-full h-full p-2 flex items-center justify-center text-center text-warning text-xs",
    i(cls := "bi bi-exclamation-triangle mr-1"),
    problem
  )

private[library] def diagramCard(
    graphviz:   Graphviz,
    router:     Router,
    darkColors: Signal[Boolean],
    info:       Option[DiagramCardInfo],
    diagram:    DiagramSummary
) =
  val previewEnabled = Var(false)
  val problem        = info.flatMap(_.problem)
  val shownName      = info.map(_.displayName).getOrElse(diagram.name)

  def enablePreview(): Unit =
    if !previewEnabled.now() then
      logThumbVisible(diagram)
      previewEnabled.set(true)

  div(
    cls := "project-card card",
    figure(
      // Preview SVG
      div(
        cls := "w-full h-48 overflow-hidden bg-base-200 flex items-center justify-center cursor-pointer",
        enableWhenFirstVisible(() => enablePreview()),
        problem match
          case Some(why) => Seq[Modifier[HtmlElement]](problemPlaceholder(why))
          case None =>
            Seq[Modifier[HtmlElement]](
              child <-- previewEnabled.signal.flatMapSwitch:
                case false =>
                  Signal.fromValue(
                    div(
                      cls := "w-full h-full p-1 flex items-center justify-center text-base-content/40 text-xs",
                      "Loading preview…"
                    )
                  )
                case true =>
                  diagramThumbnail(graphviz, darkColors, diagram)
              ,
              onClick.preventDefault --> openDiagram(router, diagram)
            )
      )
    ),
    div(
      cls := "card-body p-3 pt-2",

      // The header has the title and the remove button. The title holds only the name, cut to two lines; the
      // `title` attribute shows the full name on hover. min-w-0 lets the title shrink, so the button stays in the card.
      div(
        cls := "flex items-start justify-between gap-2",
        h2(
          cls := "card-title min-w-0 flex-1",
          a(
            href := s"#/${diagram.id.value}",
            cls  := "min-w-0 line-clamp-2 break-words hover:text-primary transition-colors",
            dataAttr("card-title") := "",
            title                  := shownName,
            shownName,
            onClick.preventDefault --> (if problem.isEmpty then openDiagram(router, diagram))
          )
        ),
        // Neutral until you reach for it: a wall of cards should not read as a wall of red
        // buttons, but the hover has to say plainly what this one does.
        div(cls := "shrink-0", removeButton(diagram))
      ),

      // The badges are in their own row, so a long title cannot push them out of the card.
      div(
        cls := "card-badges flex flex-wrap items-center gap-1",
        info.map(i => formatBadge(i.format)),
        info.flatMap(kindBadge),
        problem.map(_ => span(cls := "badge badge-xs badge-warning shrink-0", "missing"))
      ),

      // Last modified and created at dates
      div(
        cls := "text-sm text-base-content/70 flex flex-col gap-1",
        div(
          cls := "flex items-center gap-1",
          span().listIcon,
          s"Last modified: ${formatDate(diagram.lastModified)}"
        ),
        div(
          cls := "flex items-center gap-1",
          span().fileCodeIcon,
          s"Created: ${formatDate(diagram.creationTime)}"
        )
      )
    )
  )

/** A diagram in list mode: one compact row that a person can click at any
  * point. The row has a small lazy thumbnail, then the name, the badge, and
  * the dates in columns. It shows the same information as the card, without
  * the date icons. The remove control works the same as on the card.
  */
private[library] def diagramRow(
    graphviz:   Graphviz,
    router:     Router,
    darkColors: Signal[Boolean],
    info:       Option[DiagramCardInfo],
    diagram:    DiagramSummary
) =
  val previewEnabled = Var(false)
  val problem        = info.flatMap(_.problem)

  def enablePreview(): Unit =
    if !previewEnabled.now() then
      logThumbVisible(diagram)
      previewEnabled.set(true)

  div(
    cls := "project-row",
    onClick --> (if problem.isEmpty then openDiagram(router, diagram)),
    div(
      cls := "row-thumb",
      enableWhenFirstVisible(() => enablePreview()),
      // Too small a box for a "Loading preview…" legend; the bg reads as a placeholder.
      child.maybe <-- previewEnabled.signal.flatMapSwitch:
        case _ if problem.isDefined => Signal.fromValue(None)
        case false                  => Signal.fromValue(None)
        case true                   => diagramThumbnail(graphviz, darkColors, diagram).map(Some(_))
    ),
    div(
      cls := "flex-1 min-w-0 flex items-center gap-2",
      // The name is cut to one line, so the badges stay in the row. The `title` attribute shows the full name.
      a(
        href  := s"#/${diagram.id.value}",
        cls   := "font-medium truncate hover:text-primary transition-colors",
        title := info.map(_.displayName).getOrElse(diagram.name),
        info.map(_.displayName).getOrElse(diagram.name),
        // The row already navigates; the anchor exists so middle-click and
        // "open in new tab" keep their usual meaning.
        onClick.preventDefault.stopPropagation --> (if problem.isEmpty then openDiagram(router, diagram))
      ),
      info.map(i => formatBadge(i.format)),
      info.flatMap(kindBadge),
      problem.map(why => span(cls := "badge badge-xs badge-warning shrink-0", title := why, "missing"))
    ),
    span(cls := "row-date hidden sm:block", s"Modified ${formatDate(diagram.lastModified)}"),
    span(cls := "row-date hidden md:block", s"Created ${formatDate(diagram.creationTime)}"),
    span(
      // A click on the row opens the diagram. Without this fence, a remove
      // also opens the diagram, or a dead route after the remove.
      onClick.stopPropagation --> Observer.empty,
      removeButton(diagram)
    )
  )

private def formatDate(timestamp: Long): String =
  val date = new js.Date(timestamp.toDouble)
  date.toLocaleDateString()
