package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import org.jpablo.graphexplorer.library.{FileText, Library, ShownFile}
import org.jpablo.graphexplorer.viewer.domUtils.{ariaActiveDescendant, ariaHasPopup}
import org.jpablo.graphexplorer.viewer.graph.VisibilityRules
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.{MenuKeys, SearchDialog, ShortcutKeys}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.scalajs.js

/** The search button of one view, and its command window. */
def CommandSearch(state: ViewerState, commands: Commands, isMac: Boolean = Platform.isMac): Div =
  CommandSearch(Val(DiagramView(state, commands)), isMac)

/** The search button of the title bar, and the command window that it opens (⌘K).
  *
  * The title bar mounts this part one time, and gives it the views one after the other in `views`. The window is in the
  * page only while it is open, so each opening starts with an empty search.
  *
  * @param isMac true on an Apple platform. It selects the command key of the shortcut (`Platform.commandKey`). A test
  *              can give either platform.
  */
def CommandSearch(views: Signal[DiagramView], isMac: Boolean): Div =
  val open = Var(false)
  div(
    cls := "gx-command-search",
    // The command key of the platform + K opens the window, and closes it: ⌘K on a Mac, Ctrl+K on Windows and Linux.
    // On a Mac, Ctrl+K stays with the focused field, where it deletes to the end of the line. A key with Shift or Alt
    // also stays: Shift+⌘K deletes the line in CodeMirror. A different dialog keeps the key while it is open.
    documentEvents(_.onKeyDown).filter(e =>
      e.key.toLowerCase == "k" && !e.shiftKey && !e.altKey && Platform.commandKey(e.metaKey, e.ctrlKey, isMac)
        && (open.now() || dom.document.querySelector("dialog[open]") == null)
    ) --> { e =>
      e.preventDefault()
      open.update(!_)
    },
    button(
      typ    := "button",
      idAttr := "command-search",
      cls    := "gx-search-button",
      title  := "Search the commands, the elements and the diagrams",
      ariaHasPopup := "dialog",
      aria.expanded <-- open.signal,
      i(cls := "bi bi-search", aria.hidden := true),
      span("Search"),
      ShortcutKeys(Shortcut("k", meta = true).text(isMac)),
      // The focus stays where it is. The window then gives it back at the close, so the keys of the canvas work again.
      onMouseDown.preventDefault --> Observer.empty,
      onClick --> open.set(true)
    ),
    child.maybe <-- open.signal.distinct.map(Option.when(_)(CommandWindow(views, () => open.set(false))))
  )

/** The command window: one field, and the results below it.
  *
  * The commands and the selection come from the current view through one `flatMapSwitch`. Thus the rows never show the
  * commands of one view with the selection of a different view.
  */
private def CommandWindow(views: Signal[DiagramView], close: () => Unit): HtmlElement =
  // These values belong to this opening.
  val term      = Var("")
  val highlight = Var(0)

  /** The diagrams of the library, with the names and the files that the library shows. Each name can cost a read of the
    * diagram, so the window reads them one time, at the first letter.
    */
  var knownDiagrams = Option.empty[List[SearchableDiagram]]
  def diagramsOf(state: ViewerState): List[SearchableDiagram] =
    val all = knownDiagrams.getOrElse:
      Library.indexNow().diagrams.map: diagram =>
        val card = Library.diagramCardInfo(diagram.id, state.languages)
        SearchableDiagram(diagram.id, card.fold(diagram.name)(_.displayName), card.flatMap(_.file))
    knownDiagrams = Some(all)
    all.filterNot(_.id == state.diagramId)

  /** The results now. The rows and the keys read this one value. A second computation in the key handler could disagree
    * with the rows, because some commands read more state than the term and the selection (for example the selected
    * record cell).
    */
  val groups: Signal[List[ResultGroup]] =
    views.flatMapSwitch: view =>
      val state = view.state
      term.signal
        .combineWithFn(view.commands.offerInputs, state.fullGraph.map(ElementIndex(_)), state.hiddenElements.signal):
          case (term, (selection, context), elements, hidden) =>
            val commands = SearchResults.offeredCommands(view.commands, selection, context)
            SearchResults.of(term, commands, elements, hidden, diagramsOf(state))
        .distinct

  val results: Signal[Vector[SearchResult]] = groups.map(_.flatMap(_.results).toVector)

  /** The row with the highlight: the row that Enter runs. There is one for each list with a row. */
  val active: Signal[Option[Int]] =
    highlight.signal.combineWithFn(results)((row, rows) => Option.when(rows.nonEmpty)(row.min(rows.size - 1))).distinct

  /** Close the window, and then run the result. The focus is back at that time, so a command can move it. */
  def run(result: SearchResult, view: DiagramView): Unit =
    close()
    result match
      case SearchResult.OfCommand(command, _) => command.execute()
      case SearchResult.OfDiagram(diagram)    => view.commands.routerCmds.openDiagram(diagram.id)
      case SearchResult.OfElement(element, isHidden) =>
        if isHidden then showElement(view.state, element.id)
        view.state.selection.set2(element.id)
        view.state.keyboardNav.reveal(element.id)

  val listId = "gx-search-results"

  def resultRow(result: SearchResult, row: Int): Div =
    val isActive = active.map(_.contains(row)).distinct
    val face     = ResultFace.of(result)
    div(
      role     := "option",
      idAttr   := rowId(result, row),
      tabIndex := -1,
      cls      := "gx-menu-row",
      cls("gx-menu-row-active") <-- isActive,
      aria.selected <-- isActive,
      title := face.description,
      i(cls := s"gx-menu-icon bi ${face.icon}", face.color.map(c => styleAttr := s"color: $c"), aria.hidden := true),
      face.file match
        case None       => span(cls := "gx-menu-text", face.label)
        case Some(file) => NameLine(face.label, file)
      ,
      face.detail.map(text => span(cls := "gx-menu-detail", text)),
      face.shortcut.map(ShortcutKeys),
      onMouseMove --> { _ => if highlight.now() != row then highlight.set(row) },
      onMouseDown.preventDefault --> Observer.empty,
      onClick(_.sample(views)) --> (view => run(result, view)),
      inContext { thisNode =>
        isActive --> { on =>
          // The first row goes to the top of the list, so its title shows too.
          if on then
            if row == 0 then Option(thisNode.ref.closest(s"#$listId")).foreach(_.scrollTop = 0)
            else thisNode.ref.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = "nearest"))
        }
      }
    )

  def groupBlock(group: ResultGroup, firstRow: Int): Div =
    val shown = group.results.size
    div(
      role       := "group",
      aria.label := group.title,
      div(
        cls := "gx-menu-title",
        group.title,
        Option.when(shown < group.total)(span(cls := "gx-menu-count", s"$shown of ${group.total}"))
      ),
      group.results.zipWithIndex.map((result, i) => resultRow(result, firstRow + i))
    )

  SearchDialog(onDismiss = close, name = "Search")(
    label(
      cls := "gx-search-field",
      i(cls := "bi bi-search", aria.hidden := true),
      input(
        typ                  := "text",
        idAttr               := "command-search-field",
        role                 := "combobox",
        autoFocus            := true,
        autoComplete         := "off",
        spellCheck           := false,
        placeholder          := "Search commands, elements and diagrams",
        aria.label           := "Search commands, elements and diagrams",
        aria.expanded        := true,
        aria.controls        := listId,
        ariaActiveDescendant <-- active.combineWithFn(results)((row, rows) => row.fold("")(i => rowId(rows(i), i))),
        onInput.mapToValue --> { text =>
          // The best match is the first row.
          Var.set(term -> text, highlight -> 0)
        },
        // A key that ends an input method (Japanese, Chinese) is not a key of the window.
        onKeyDown.filter(!isComposing(_)).compose(_.withCurrentValueOf(results, active, views)) -->
          { (e, results, active, view) =>
            e.key match
              case KeyValue.ArrowDown | KeyValue.ArrowUp =>
                e.preventDefault()
                MenuKeys.move(e.key, active, results.size).foreach(highlight.set)
              case KeyValue.Enter =>
                e.preventDefault()
                active.foreach(row => run(results(row), view))
              case _ => ()
          }
      ),
      ShortcutKeys("Esc")
    ),
    div(
      idAttr := listId,
      role   := "listbox",
      cls    := "gx-search-results",
      children <-- groups.map: groups =>
        val firstRows = groups.scanLeft(0)((row, group) => row + group.results.size)
        groups.zip(firstRows).map(groupBlock),
      child.maybe <-- groups.combineWithFn(term.signal)((groups, term) =>
        Option.when(groups.isEmpty)(p(cls := "gx-search-empty", s"No results for “${term.trim}”")))
    )
  )

/** True while a person writes with an input method. The type of the DOM library does not have this property. */
private[components] def isComposing(e: dom.KeyboardEvent): Boolean =
  e.asInstanceOf[js.Dynamic].isComposing.asInstanceOf[js.UndefOr[Boolean]].contains(true)

/** Show an element that is hidden. A group shows with all its nodes. */
private def showElement(state: ViewerState, id: ElementId): Unit =
  id match
    case group: GroupId => state.showNodes(VisibilityRules.memberNodes(state.fullGraphNow(), group))
    case node: NodeId   => state.showNodes(Set(node))
    case arrow: ArrowId => state.hiddenElements.update(_ -- Set(arrow))

/** The id of a row. The row of a command keeps the name of the command, for scripts and tests. */
private def rowId(result: SearchResult, row: Int): String =
  result match
    case SearchResult.OfCommand(command, _) => s"cmd-${command.shortLabel.replace(" ", "-").toLowerCase}"
    case _                                  => s"gx-search-result-$row"

/** The name of a diagram and its file on one line. */
private def NameLine(name: String, file: ShownFile): HtmlElement =
  span(
    cls := "gx-name-line",
    span(cls := "gx-menu-text", name),
    FileText.afterName(file, name),
    FileText.line(file, name)
  )

/** What a row shows.
  *
  * @param file the file of a diagram. It shows beside the label.
  */
private final case class ResultFace(
    label:       String,
    description: String,
    icon:        String,
    color:       Option[String],
    detail:      Option[String],
    shortcut:    Option[String],
    file:        Option[ShownFile] = None
)

private object ResultFace:
  def of(result: SearchResult): ResultFace =
    result match
      case SearchResult.OfCommand(command, section) =>
        ResultFace(
          label = command.shortLabel,
          description = command.description.getOrElse(command.shortLabel),
          icon = command.icon.getOrElse(""),
          color = None,
          detail = section,
          shortcut = command.shortcut.map(_.text())
        )
      case SearchResult.OfDiagram(diagram) =>
        // The full path shows under the pointer.
        val tip = ("Open the diagram" +: diagram.file.map(_.path).toList).mkString("\n")
        ResultFace(diagram.name, tip, "bi-file-earmark", None, None, None, diagram.file)
      case SearchResult.OfElement(element, isHidden) =>
        // The icons of the Elements list.
        val (id, icon) = element.id match
          case node: NodeId   => (Some(node.value), if element.color.isDefined then "bi-square-fill" else "bi-square")
          case group: GroupId => (Some(group.value), if element.color.isDefined then "bi-folder-fill" else "bi-folder")
          case _: ArrowId     => (None, "bi-arrow-right")
        val detail = id.filter(_ != element.label).toList ++ Option.when(isHidden)("hidden")
        ResultFace(
          label = element.label,
          description = "Select the element",
          icon = icon,
          color = element.color,
          detail = Option.when(detail.nonEmpty)(detail.mkString(" · ")),
          shortcut = None
        )
