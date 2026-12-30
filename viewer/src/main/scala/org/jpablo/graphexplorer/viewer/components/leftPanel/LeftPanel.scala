package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.library.{DiagramSummary, Library, LibraryIndex, LibraryNavigation}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.DiagramLanguages
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{LeftPanelSection, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.widgets.{IconButton, Segment, TooltipPos}

/** The titles to show for the diagrams in the library. The rule is the same as on the
  * library page: the stored name, or the title that the diagram declares while it has no name.
  *
  * Each name costs a payload read and a title scan. Thus the map reads the names again only
  * when the SET of diagram ids changes, or when the open diagram (`open`) changes. It does
  * not read them for each value of the library index, because each keystroke writes the
  * index again (a new lastModified).
  *
  * Only the title of the open diagram can change while a person types. The row of the open
  * diagram reads that title directly from the `displayTitle` of the view. When the person
  * opens a different diagram, the row of the closed diagram reads this map again. A browser
  * diagram writes its payload at each change, so the read of the switch gets the last title
  * of the closed diagram. Before, the map kept the names of the last change of the id set, and
  * the closed row went back to an old name.
  */
private def displayNames(
    languages: DiagramLanguages,
    index:     Signal[LibraryIndex],
    open:      Signal[Option[DiagramId]]
): Signal[Map[DiagramId, String]] =
  index
    .map(_.diagrams.map(_.id))
    .distinct
    .combineWith(open)
    .map: (ids, _) =>
      ids.flatMap(id => Library.diagramCardInfo(id, languages).map(id -> _.displayName)).toMap

/** The diagram of the library that the view shows. On the desktop, the view
  * shows a file, and the library knows the file by its path.
  */
private def openId(state: ViewerState, index: Signal[LibraryIndex]): Signal[Option[DiagramId]] =
  state.target match
    case ViewTarget.File(_) =>
      state.documentSession.combineWith(index).map: (session, _) =>
        session.flatMap(s => Library.desktop.flatMap(_.idOfPath(s.path)))
    case _ => Signal.fromValue(Some(state.diagramId))

/** The open row of the list: the diagram that the view shows, and its title.
  *
  * One value holds the two, so a row never shows the mark of one view with the
  * title of a different view.
  */
private final case class OpenRow(id: Option[DiagramId], title: String)

/** The left panel of one view. An example uses it. */
def LeftPanel(
    state:    ViewerState,
    router:   Router,
    commands: Commands,
    elements: Modifier[HtmlElement] = emptyMod
): Div =
  LeftPanel(
    Val(state),
    state.leftPanelVisible.signal,
    state.leftPanelSection,
    state.languages,
    router,
    commands.routerCmds,
    elements
  )

/** The left panel of the view on the screen. It has two sections, and only one shows at a time:
  *
  *   - Library: the list of the diagrams.
  *   - Elements: the elements of the open diagram. The caller gives this part (`elements`), because it belongs to one
  *     diagram.
  *
  * Each section stays mounted while the other one shows, so a section keeps its state (a filter, the scroll).
  *
  * The diagram workspace mounts this panel one time, and gives it the views one
  * after the other in `views`. Thus a switch of diagrams keeps the DOM nodes of
  * the list and its scroll position.
  *
  * Each value that comes from a view comes through one `flatMapSwitch`. An
  * event handler reads the view at the time of the event, not at construction.
  */
def LeftPanel(
    views:      Signal[ViewerState],
    visible:    Signal[Boolean],
    section:    Var[LeftPanelSection],
    languages:  DiagramLanguages,
    router:     Router,
    routerCmds: RouterCommands,
    elements:   Modifier[HtmlElement]
): Div =
  // One signal of each for all the rows. On the desktop, `Library.index` makes a new
  // signal for each call, and each one builds the index again.
  val index   = Library.index
  val openRow = views.flatMapSwitch(state => openId(state, index).combineWithFn(state.displayTitle)(OpenRow(_, _)))
  val open    = openRow.map(_.id).distinct
  val names   = displayNames(languages, index, open)

  /** One row of the library list. The title and the mark of the row follow the signals,
    * so a change does not make the row again.
    *
    * The title of the open diagram can change while a person types, so the open row reads
    * it live from the `displayTitle` of the view. The other rows read the snapshot of
    * `displayNames`.
    */
  def libraryRow(id: DiagramId, diagram: Signal[DiagramSummary]): HtmlElement =
    val isOpen = open.map(_.contains(id)).distinct
    val shown = openRow.combineWithFn(names, diagram): (openRow, names, diagram) =>
      if openRow.id.contains(id) then openRow.title else names.getOrElse(id, diagram.name)
    li(
      // No wrap, here and on the list: a flex column that wraps is as wide as its longest name. The row then goes past
      // the edge of the panel, and `truncate` has nothing to cut.
      cls := "flex-nowrap",
      a(
        cls := "flex items-center gap-2",
        // Not daisyUI's `menu-active`: that inverts the row to near-black, which
        // shouts where the rest of the chrome marks "current" with a quiet tint.
        cls("gx-row-active") <-- isOpen,
        div(cls := "truncate", text <-- shown.distinct),
        onClick(_.sample(views)) --> (state => LibraryNavigation.open(router, id, state.errorBus.emit))
      )
    )

  div(
    cls := "gx-library-pane border-r border-base-300",
    cls("gx-pane-closed") <-- visible.map(!_),
    // Panel content
    div(
      idAttr := "left-panel",
      cls <-- visible.map(if _ then "opacity-100 visible" else "opacity-0 invisible"),
      styleAttr <-- visible.map(visible =>
        if visible then "--left-panel-width: 17rem; --left-panel-border-width: 0px;"
        else "--left-panel-width: 0px; --left-panel-border-width: 0px;"
      ),

      // Header section with margin-top to accommodate selection sidebar
      div(
        cls := "header-section flex flex-col h-full",
        div(
          cls := "gx-panel-head",
          Segment(
            name = "Section of the left panel",
            options = Seq(LeftPanelSection.library -> "Library", LeftPanelSection.elements -> "Elements"),
            selected = section.signal,
            onSelect = section.writer
          ),
          IconButton("bi-plus-circle", "Create Diagram", TooltipPos.bottomEnd)(
            routerCmds.createDiagram.execute()
          ).amend(cls("hidden") <-- section.signal.map(_ != LeftPanelSection.library))
        ),

        // The list of the diagrams. It takes the rest of the height.
        div(
          cls := "grow overflow-y-auto",
          cls("hidden") <-- section.signal.map(_ != LeftPanelSection.library),
          ul(
            cls := "menu menu-sm w-full flex-nowrap",
            // The split keys the rows by the diagram id. A row keeps its DOM node while its
            // diagram stays in the list. Each keystroke writes the index again (a new
            // lastModified), and before the split, each write made all the rows again.
            // A row shows only the id and the name, so a change of the order, the ids or
            // the names is the only change that gets to the split.
            children <-- index
              .map(_.diagrams.sortBy(-_.creationTime))
              .distinctBy(_.map(d => (d.id, d.name)))
              .split(_.id): (id, _, diagram) =>
                libraryRow(id, diagram)
          )
        ),

        // The elements of the open diagram. It takes the rest of the height.
        div(
          cls := "gx-panel-elements grow min-h-0 flex flex-col",
          cls("hidden") <-- section.signal.map(_ != LeftPanelSection.elements),
          elements
        )
      )
    )
  )
