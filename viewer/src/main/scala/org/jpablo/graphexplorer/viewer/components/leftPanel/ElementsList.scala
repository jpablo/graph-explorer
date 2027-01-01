package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.domUtils.ariaActiveDescendant
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, VisibilityRules}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{HiddenElements, LeftPanelSection, SelectedCell, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{Button, EmptySize, EmptyState, IconMenu, MenuEntry, Search, small}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.scalajs.js
import scala.scalajs.js.timers.setTimeout

/** The cause of an Elements list with no row. */
private enum ElementsGap derives CanEqual:

  /** The diagram has no element of the selected kind. */
  case NoElements(kind: Option[ElementKind])

  /** The diagram has such elements, and the text of the filter matches none of them. */
  case NoMatch(filter: String)

  /** Each match is hidden, and the list leaves the hidden elements out. */
  case OnlyHidden

/** The rows of the menu of the list. */
private enum ListOption derives CanEqual:
  case Show(kind: Option[ElementKind])
  case ListHidden, OpenAll, CloseAll

/** The Elements list: the groups, the nodes and the arrows of the diagram as one tree. It is a section of the left panel.
  *
  * A row has the mark of the element (its shape and its color on the canvas), its name, and the number of its members. The
  * controls of a row show on the row under the pointer and on a selected row. A control also shows while it says
  * something: a hidden element has a struck eye, and a folded group has its arrows.
  *
  * [[ElementOutline]] decides which rows there are, and what a key does. This view draws the rows, and it keeps two
  * things: the closed rows, and the row with the highlight of the keys.
  *
  *   - The list follows the selection. One selected element always has its row in the view.
  *   - A click on a row selects its element, and the arrow keys then move in the list.
  *   - While the filter has a text or the list has one kind, all the rows are open. The tree comes back as it was.
  *   - The command "Find elements" (`/`) puts the focus in the filter. Enter in the filter selects each match.
  */
def ElementsList(state: ViewerState): Div =
  import RowKey.*

  val textV       = Var("")
  val kindV       = Var(Option.empty[ElementKind])
  val listHiddenV = Var(true)
  val query       = kindV.signal.combineWithFn(textV.signal, listHiddenV.signal)(ElementQuery(_, _, _)).distinct
  val queryNow    = () => ElementQuery(kindV.now(), textV.now(), listHiddenV.now())
  val isLayout    = kindV.signal.map(_.contains(ElementKind.Layout)).distinct

  // The closed rows of the tree, and the closed rows of a search. A new search starts with all the rows open.
  val closedV         = Var(Set[RowKey](Section(ElementKind.Arrows)))
  val closedInSearchV = Var(Set.empty[RowKey])
  val closed          = query.combineWithFn(closedV.signal, closedInSearchV.signal)((q, tree, search) => if q.isNarrow then search else tree)
  def closedNow       = if queryNow().isNarrow then closedInSearchV else closedV

  val outline: Signal[ElementOutline] =
    state.fullGraph.combineWithFn(state.drawnFullGraph): (graph, drawn) =>
      ElementOutline(
        graph,
        drawn,
        id =>
          state.recordCells
            .cellBoxes(id)
            .map(box => OutlineCell(box.path, state.recordCells.cellRowText(SelectedCell(id, box.path)), box.port))
      )

  // The list on the page shows this value, so an event handler reads the same rows as the person sees.
  val outlineV = Var(Option.empty[ElementOutline])
  val rowsV    = Var(Vector.empty[ElementRow])
  val cursorV  = Var(Option.empty[RowKey])

  val matches = outline.combineWithFn(query, state.hiddenElements.signal)(_.matches(_, _)).distinct

  def gapOf(found: ElementMatches, outline: ElementOutline, query: ElementQuery, hidden: HiddenElements): Option[ElementsGap] =
    def exists(text: String) = outline.matches(ElementQuery(query.kind, text, listHidden = true), hidden).size > 0
    if found.size > 0 || query.kind.contains(ElementKind.Layout) then None
    else if !exists("") then Some(ElementsGap.NoElements(query.kind))
    else if exists(query.text) then Some(ElementsGap.OnlyHidden)
    else Some(ElementsGap.NoMatch(query.text.trim))

  val gap: Signal[Option[ElementsGap]] =
    matches.combineWithFn(outline, query, state.hiddenElements.signal)(gapOf).distinct

  def gapView(gap: ElementsGap): Div =
    gap match
      case ElementsGap.NoElements(None) =>
        EmptyState("bi-diagram-3", "No elements yet", "The nodes and the arrows of the diagram show here.", EmptySize.Section)()
      case ElementsGap.NoElements(Some(kind)) =>
        EmptyState("bi-diagram-3", s"No ${kind.title.toLowerCase}", s"This diagram has no ${kind.title.toLowerCase}.", EmptySize.Section)()
      case ElementsGap.NoMatch(filter) =>
        EmptyState("bi-search", s"Nothing found for “$filter”", "The filter reads the names of the elements.", EmptySize.Section)(
          Button("Clear the filter", onClick --> (_ => textV.set(""))).small
        )
      case ElementsGap.OnlyHidden =>
        EmptyState("bi-eye-slash", "Only hidden elements", "The list leaves the hidden elements out.", EmptySize.Section)(
          Button("List the hidden elements", onClick --> (_ => listHiddenV.set(true))).small
        )

  def selectMatches(): Unit =
    outlineV.now().foreach(o => state.selection.set1(o.matches(queryNow(), state.hiddenElements.now()).ids))

  // ── the selection ──────────────────────────────────────────────────────────

  /** The rows of the selected elements. The canvas draws a folded group as a box with an id of its own, and the list has a
    * row for the group.
    */
  val selected: Signal[Set[RowKey]] =
    state.selection.signal.combineWithFn(state.fullGraph, state.visibleGraph, state.cellSelectionV.signal): (ids, _, _, cells) =>
      state.editTargets(ids).ids.map(Element(_): RowKey) ++ cells.cells.map(c => Cell(c.nodeId, c.path))
    .distinct

  /** The one row that the list must show for the selection. A selected cell stands for its node. */
  def rowOf(selected: Set[RowKey]): Option[RowKey] =
    val cells = selected.filter { case Cell(_, _) => true; case _ => false }
    val rows  = if cells.nonEmpty then cells else selected
    Option.when(rows.sizeIs == 1)(rows.head)

  def select(key: RowKey, extend: Boolean): Unit =
    cursorV.set(Some(key))
    key match
      case Section(_) => ()
      case Element(id) =>
        state.selection.updateSelectionStatus(state.renderedId(id))(extend)
      // A cell stays selected only while its node is the whole selection.
      case Cell(node, path) =>
        state.selection.set2(node)
        state.recordCells.selectCell(node, path)

  def setOpen(key: RowKey, isOpen: Boolean): Unit =
    closedNow.update(set => if isOpen then set - key else set + key)

  /** The colors of the page for the marks. */
  val page = DiagramColors.pageColors(state.diagramDarkColors.signal)

  // ── the scroll ─────────────────────────────────────────────────────────────

  lazy val rowsBox: Div = div(
    // As wide as the widest row, so the color of each row has the full width also after a scroll to the side.
    cls        := "el-rows",
    role       := "tree",
    aria.label := "Elements of the diagram",
    tabIndex   := 0,
    cls("hidden") <-- gap.map(_.isDefined),
    ariaActiveDescendant <-- cursorV.signal.map(_.fold("")(rowId)),
    // The rows are values. An equal row keeps its element in the page.
    children <-- rowsV.signal.split(identity)((row, _, _) => rowView(row)),
    onFocus --> { _ =>
      if !rowsV.now().exists(row => cursorV.now().contains(row.key)) then cursorV.set(rowsV.now().headOption.map(_.key))
    },
    onKeyDown --> handleKey
  )

  lazy val scrollBox: Div = div(
    // A long name does not end with an ellipsis: the list scrolls to the side.
    cls := "el-contents grow overflow-y-auto overflow-x-auto",
    cls("hidden") <-- isLayout,
    child.maybe <-- gap.map(_.map(gapView)),
    rowsBox
  )

  /** Scroll the list to the row `key`. Only the list scrolls: `scrollIntoView` also moves the containers of the panel. The
    * page gets the new rows first.
    */
  def scrollTo(key: RowKey): Unit =
    setTimeout(0):
      val rows  = rowsV.now()
      val index = rows.indexWhere(_.key == key)
      def rowAt(i: Int): Option[dom.Element] = Option(rowsBox.ref.children.item(i))
      rowAt(index).foreach: row =>
        val list   = scrollBox.ref
        val height = row.getBoundingClientRect().height
        // The title of a section stays at the top of the list, so its box does not give its place. The rows before it do.
        val before = rows.lastIndexWhere(_.depth > 0, index - 1)
        val bottom = rowAt(before).fold(0.0)(_.getBoundingClientRect().bottom - list.getBoundingClientRect().top + list.scrollTop)
        val top    = bottom + (index - before - 1) * height
        ElementOutline.scrollTo(list.scrollTop, list.clientHeight, top, height).foreach(list.scrollTop = _)

  /** Show the row `key`: open the rows above it in the tree, and scroll to it. */
  def reveal(key: RowKey): Unit =
    cursorV.set(Some(key))
    outlineV.now().foreach: outline =>
      val parents = outline.parentsOf(key)
      closedNow.update(set => if set.exists(parents) then set -- parents else set)
    scrollTo(key)

  // ── the keys ───────────────────────────────────────────────────────────────

  def handleKey(e: dom.KeyboardEvent): Unit =
    val isPlain = !e.metaKey && !e.ctrlKey && !e.altKey
    val isMove  = Set(KeyValue.ArrowDown, KeyValue.ArrowUp, KeyValue.ArrowLeft, KeyValue.ArrowRight, KeyValue.Home, KeyValue.End, KeyValue.Enter, " ")(e.key)
    if isPlain && isMove then
      // The browser scrolls the list for these keys, and the canvas moves its selection.
      e.preventDefault()
      e.stopPropagation()
      ElementOutline.step(e.key, rowsV.now(), cursorV.now()).foreach:
        case OutlineStep.SetOpen(key, isOpen) => setOpen(key, isOpen)
        case OutlineStep.GoTo(key) =>
          select(key, extend = e.shiftKey)
          scrollTo(key)
    else if isPlain && e.key == KeyValue.Escape then
      e.preventDefault()
      e.stopPropagation()
      state.canvasContainerFocus.emit(true)

  // ── the rows ───────────────────────────────────────────────────────────────

  def rowId(key: RowKey): String =
    val name = key match
      case Section(kind)    => s"section-$kind"
      case Element(id)      => s"element-$id"
      case Cell(node, path) => s"cell-$node-${path.mkString(".")}"
    s"el-row-${js.URIUtils.encodeURIComponent(name)}"

  def visibility(graph: ViewerGraph, id: ElementId): Signal[Boolean] =
    id match
      case group: GroupId => state.hiddenElements.signal.map(VisibilityRules.groupVisible(graph, group, _)).distinct
      case other          => state.isElementVisible(other)

  def setVisible(graph: ViewerGraph, id: ElementId, visible: Boolean): Unit =
    def set(nodes: Set[NodeId]) = if visible then state.showNodes(nodes) else state.hideNodes(nodes)
    id match
      // The eye of a group hides its members.
      case group: GroupId => set(VisibilityRules.memberNodes(graph, group))
      case node: NodeId   => set(Set(node))
      case other          => state.hiddenElements.update(hidden => if visible then hidden -- Set(other) else hidden ++ Set(other))

  /** The eye: hide or show the element. A hidden element keeps its struck eye. */
  def eye(id: ElementId, visible: Signal[Boolean]): HtmlElement =
    span(
      cls := "el-eye",
      title <-- visible.map(if _ then "Hide" else "Show"),
      i(cls := "bi", cls("bi-eye") <-- visible, cls("bi-eye-slash") <-- visible.map(!_)),
      onClick.stopPropagation(_.sample(visible)) --> (isVisible => setVisible(state.fullGraphNow(), id, !isVisible))
    )

  /** The arrows: fold the group on the canvas into one box, or unfold it. A folded group keeps its arrows, because its box
    * is easy to lose in a large diagram. The arrows point to where the group goes: in to fold, and out to unfold.
    */
  def fold(id: GroupId): HtmlElement =
    val isFolded = state.isGroupCollapsed(id)
    span(
      cls := "el-collapse",
      cls("el-is-collapsed") <-- isFolded,
      title <-- isFolded.map(if _ then "Unfold the group on the canvas" else "Fold the group on the canvas"),
      i(cls := "bi", cls("bi-arrows-angle-expand") <-- isFolded, cls("bi-arrows-angle-contract") <-- isFolded.map(!_)),
      onClick.stopPropagation --> (_ => state.toggleGroupCollapsed(id))
    )

  def chevron(key: RowKey, isOpen: Boolean): HtmlElement =
    span(
      cls := "el-chevron",
      cls("el-closed") := !isOpen,
      i(cls := "bi bi-chevron-down"),
      onClick.stopPropagation --> { _ =>
        cursorV.set(Some(key))
        setOpen(key, !isOpen)
      },
      // Two fast clicks on the chevron are not a double click on the row.
      onDblClick.stopPropagation --> Observer.empty
    )

  def rowView(row: ElementRow): HtmlElement =
    val element = row.key match
      case Element(id) => Some(id)
      case _           => None
    val visible = element.map(id => id -> visibility(state.fullGraphNow(), id))
    div(
      cls    := "el-row",
      idAttr := rowId(row.key),
      role   := "treeitem",
      aria.level := row.depth + 1,
      row.isOpen.map(aria.expanded := _),
      cls("el-section")  := row.depth == 0,
      cls("el-cell-row") := row.picture == RowPicture.Cell,
      cls("el-text-row") := row.depth > 0 && row.picture == RowPicture.NoPicture,
      cls("el-selected") <-- selected.map(_(row.key)).distinct,
      cls("el-cursor") <-- cursorV.signal.map(_.contains(row.key)).distinct,
      visible.map((_, v) => cls("el-hidden") <-- v.map(!_)),
      Option.when(row.depth > 1)(span(cls := "el-guides", width.px := (row.depth - 1) * guideStep)),
      row.isOpen.map(chevron(row.key, _)),
      row.picture match
        case RowPicture.NoPicture  => emptyMod
        case RowPicture.Cell       => span(cls := "el-kind", i(cls := "bi bi-dash-lg"))
        case RowPicture.Mark(mark) => ElementMarkView(mark, page)
      ,
      span(cls := "el-label", title := row.tip, row.label),
      row.tag.map(span(cls := "el-id", _)),
      span(
        cls := "el-end",
        row.count.map(n => span(cls := "el-count", n.toString)),
        element.collect { case group: GroupId => fold(group) },
        visible.map(eye(_, _))
      ),
      onClick --> { e =>
        row.key match
          case Section(_) =>
            cursorV.set(Some(row.key))
            row.isOpen.foreach(open => setOpen(row.key, !open))
          case _ => select(row.key, extend = e.shiftKey)
      },
      element.collect { case node: NodeId =>
        onDblClick.preventDefault.stopPropagation(_.sample(state.isElementVisible(node))) --> { isVisible =>
          setVisible(state.fullGraphNow(), node, !isVisible)
        }
      }
    )

  // ── the page ───────────────────────────────────────────────────────────────

  val searchBox: Input =
    Search(
      placeholder := "Filter elements",
      controlled(value <-- textV, onInput.mapToValue --> textV),
      onKeyDown --> { e =>
        e.key match
          case KeyValue.Enter if !kindV.now().contains(ElementKind.Layout) =>
            e.preventDefault()
            selectMatches()
          case KeyValue.ArrowDown if rowsV.now().nonEmpty =>
            e.preventDefault()
            rowsBox.ref.focus(new dom.FocusOptions { preventScroll = true })
          case _ => ()
      }
    )

  def choose(option: ListOption): Unit =
    option match
      case ListOption.Show(kind) => kindV.set(kind)
      case ListOption.ListHidden => listHiddenV.update(!_)
      case ListOption.OpenAll    => outlineV.now().foreach(o => closedNow.update(_ -- o.branches))
      case ListOption.CloseAll   => outlineV.now().foreach(o => closedNow.update(_ ++ o.branches))

  val options: Signal[Seq[MenuEntry[ListOption]]] =
    query.map: query =>
      def check(text: String, option: ListOption, isOn: Boolean) =
        MenuEntry.MenuOption(text, option, icon = Option.when(isOn)("bi-check2"))
      val kinds = None +: ElementKind.values.toSeq.map(Some(_))
      (MenuEntry.Heading("Show") +: kinds.map(kind => check(kind.fold("All elements")(_.title), ListOption.Show(kind), query.kind == kind)))
        ++ Seq(
          MenuEntry.Sep,
          check("Hidden elements", ListOption.ListHidden, query.listHidden),
          MenuEntry.Sep,
          MenuEntry.MenuOption("Open all groups", ListOption.OpenAll),
          MenuEntry.MenuOption("Close all groups", ListOption.CloseAll)
        )

  val isShown = state.leftPanelVisible.signal.combineWithFn(state.leftPanelSection.signal)(_ && _ == LeftPanelSection.elements).distinct

  // No visible title: the word Elements at the top of the panel shows the section. The region has the name for a screen reader.
  div(
    idAttr     := "elements-list",
    cls        := "flex flex-col min-h-0",
    role       := "region",
    aria.label := "Elements",
    // "Find elements" focuses the filter. Deferred a tick: when the command opens
    // the mode, the `hidden` class of the mode has not been lifted yet, and a
    // hidden input silently refuses focus.
    // preventScroll: the filter is at the top of the list, so it needs no scroll. At this time the panel has only
    // started to open, and a scroll to the filter moved the row of the panels to the side.
    state.elementsFilterFocus.events --> { _ =>
      setTimeout(0) {
        searchBox.ref.focus(new dom.FocusOptions { preventScroll = true })
      }
    },
    outline --> (o => outlineV.set(Some(o))),
    outline.combineWithFn(query, state.hiddenElements.signal, closed)((o, q, hidden, closed) => o.rows(q, hidden, !closed(_))) --> rowsV,
    query.map(q => (q.kind, q.words)).changes.distinct --> (_ => closedInSearchV.set(Set.empty)),
    // The list also goes to the row when the panel opens, because a closed panel cannot scroll.
    selected.combineWith(isShown) --> { (selected, isShown) =>
      if isShown then rowOf(selected).foreach(reveal)
    },
    div(
      cls := "el-tools flex-none",
      div(
        cls := "el-field",
        i(cls := "bi bi-search", aria.hidden := true),
        searchBox,
        IconMenu("bi-sliders2", "List options", options, choose, isOn = query.map(q => q.kind.isDefined || !q.listHidden))
      )
    ),
    // A list of one kind says so, and it gives the way back.
    child.maybe <-- kindV.signal.map(_.map: kind =>
      button(
        typ := "button",
        cls := "el-only flex-none",
        title := "Show all the elements",
        s"Only ${kind.title.toLowerCase}",
        i(cls := "bi bi-x"),
        onClick --> (_ => kindV.set(None))
      )),
    scrollBox,
    LayoutAlignments(state, textV.signal, ElementText.nodeLabel, (graph, id, text) => ElementOutline.nodeMatches(graph, id, text.trim.toLowerCase))
      .amend(cls("hidden") <-- isLayout.map(!_)),
    div(
      cls := "el-footer flex-none flex items-center justify-between",
      cls("hidden") <-- query.combineWithFn(gap, isLayout)((q, gap, isLayout) => !q.isNarrow || gap.isDefined || isLayout),
      span(child.text <-- matches.map(found => s"${found.size} found")),
      a(
        cls   := "el-select-shown",
        title := "Select each element that the filter finds (Enter in the filter does the same)",
        "Select all",
        onClick --> (_ => selectMatches())
      )
    )
  )

/** The width of one level of the tree, in pixels. The style of the guide lines has the same value. */
private val guideStep = 16
