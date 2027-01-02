package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.domUtils.ariaActiveDescendant
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, VisibilityRules}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{HiddenElements, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{Button, EmptySize, EmptyState, IconButtonTitled, IconMenu, MenuEntry, Search, small}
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
  case ListHidden
  case SetGroups(isOpen: Boolean)
  case SetNodes(isOpen: Boolean)

/** The Elements list: the groups and the nodes of the diagram as one tree, and the arrows of each node below it. It is
  * the content of the left panel.
  *
  * A row has the mark of the element (its shape and its color on the canvas), its name, and the number of its members or
  * of its arrows. The controls of a row show on the row under the pointer and on a selected row. A control also shows
  * while it says something: a hidden element has a struck eye, and a folded group has its arrows.
  *
  * [[ElementOutline]] decides which rows there are, and what a key does. This view draws the rows, and it keeps two
  * things: the rows that the person opened or closed, and the row with the highlight of the keys.
  *
  *   - The list follows the selection. One selected element always has its row in the view.
  *   - A click on a row selects its element, and the arrow keys then move in the list.
  *   - An arrow is below each of its two nodes. Its row leads to the node at the other end: with a double click, with the
  *     control at its end, or with the right arrow key.
  *   - While the filter has a text or the list has one kind, the rows have a state of their own. The tree comes back as it
  *     was.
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

  // The rows that the person opened (true) or closed (false), in the tree and in a search. A new search starts with none.
  val chosenV         = Var(Map.empty[RowKey, Boolean])
  val chosenInSearchV = Var(Map.empty[RowKey, Boolean])
  val chosen          = query.combineWithFn(chosenV.signal, chosenInSearchV.signal)((q, tree, search) => if q.isNarrow then search else tree)
  def chosenNow       = if queryNow().isNarrow then chosenInSearchV else chosenV

  val outline: Signal[ElementOutline] =
    state.fullGraph.combineWithFn(state.drawnFullGraph, state.isDrawnByMermaid): (graph, drawn, isDrawnByMermaid) =>
      ElementOutline(
        graph,
        drawn,
        isDrawnByMermaid,
        ElementOutline.cellsOf(state, _)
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

  /** The selected elements and cells. The canvas draws a folded group as a box with an id of its own, and the list has a
    * row for the group.
    */
  val selected: Signal[Picked] =
    state.selection.signal.combineWithFn(state.fullGraph, state.visibleGraph, state.cellSelectionV.signal): (ids, _, _, cells) =>
      Picked(state.editTargets(ids), cells.cells.iterator.map(c => Cell(c.nodeId, c.path): RowKey).toSet)
    .distinct

  /** The one row that the list must show for the selection. A selected cell stands for its node. */
  def rowOf(selected: Picked): Option[RowKey] =
    def one[A](values: Iterable[A]) = Option.when(values.sizeIs == 1)(values.head)
    if selected.cells.nonEmpty then one(selected.cells)
    else
      for
        id      <- one(selected.ids.ids)
        outline <- outlineV.now()
        key     <- outline.rowOf(id, queryNow(), cursorV.now(), rowsV.now())
      yield key

  def select(key: RowKey, extend: Boolean): Unit =
    cursorV.set(Some(key))
    key match
      // A cell stays selected only while its node is the whole selection.
      case Cell(node, path) =>
        state.selection.set2(node)
        state.recordCells.selectCell(node, path)
      case _ => key.element.foreach(id => state.selection.updateSelectionStatus(state.renderedId(id))(extend))

  def setOpen(key: RowKey, isOpen: Boolean): Unit =
    chosenNow.update(_ + (key -> isOpen))

  /** The colors of the page for the marks. */
  val page = DiagramColors.pageColors(state.diagramDarkColors.signal)

  // ── the scroll ─────────────────────────────────────────────────────────────

  lazy val rowEnds = RowEnds(scrollBox.ref, rowsBox.ref)

  lazy val rowsBox: Div = div(
    // As wide as the widest row, so the color of each row has the full width also after a scroll to the side.
    cls        := "el-rows",
    role       := "tree",
    aria.label := "Elements of the diagram",
    tabIndex   := 0,
    cls("hidden") <-- gap.map(_.isDefined),
    cls("el-wide") <-- rowEnds.isWide,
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
    rowsBox,
    rowEnds.followList
  )

  /** Scroll the list to the row `key`. Only the list scrolls: `scrollIntoView` also moves the containers of the panel. The
    * page gets the new rows first.
    */
  def scrollTo(key: RowKey): Unit =
    setTimeout(0):
      val index = rowsV.now().indexWhere(_.key == key)
      Option(rowsBox.ref.children.item(index)).foreach: row =>
        val list = scrollBox.ref
        val box  = row.getBoundingClientRect()
        val top  = box.top - list.getBoundingClientRect().top + list.scrollTop
        ElementOutline.scrollTo(list.scrollTop, list.clientHeight, top, box.height).foreach(list.scrollTop = _)

  /** Show the row `key`: open the rows above it in the tree, and scroll to it. When the row shows now, the rows above it
    * are open. Then nothing opens, because each change of the open rows calculates and compares all the rows again.
    */
  def reveal(key: RowKey): Unit =
    cursorV.set(Some(key))
    if !rowsV.now().exists(_.key == key) then
      outlineV.now().foreach: outline =>
        chosenNow.update(_ ++ outline.parentsOf(key).map(_ -> true))
    scrollTo(key)

  /** Go to the node at the other end of an arrow: select it, and show it in the list and on the canvas. When the filter
    * leaves the node out, the filter becomes empty, because the person asked for this node.
    */
  def follow(node: NodeId): Unit =
    if !outlineV.now().exists(_.lists(node, queryNow(), state.hiddenElements.now())) then textV.set("")
    val key = Element(node)
    select(key, extend = false)
    reveal(key)
    state.keyboardNav.reveal(state.renderedId(node))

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
        case OutlineStep.Follow(node)         => follow(node)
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
      case Element(id)             => s"element-$id"
      case Connection(node, arrow) => s"arrow-$node-$arrow"
      case Cell(node, path)        => s"cell-$node-${path.mkString(".")}"
    s"el-row-${js.URIUtils.encodeURIComponent(name)}"

  def visibility(graph: ViewerGraph, id: ElementId): Signal[Boolean] =
    id match
      case group: GroupId => state.hiddenElements.signal.map(VisibilityRules.groupVisible(graph, group, _)).distinct
      case arrow: ArrowId =>
        state.hiddenElements.signal.map(hidden => graph.arrows.get(arrow).exists(VisibilityRules.arrowVisible(_, hidden))).distinct
      case node: NodeId => state.isElementVisible(node)

  def setVisible(graph: ViewerGraph, id: ElementId, visible: Boolean): Unit =
    def set(nodes: Set[NodeId]) = if visible then state.showNodes(nodes) else state.hideNodes(nodes)
    id match
      // The eye of a group hides its members.
      case group: GroupId => set(VisibilityRules.memberNodes(graph, group))
      case node: NodeId   => set(Set(node))
      // An arrow shows only with its two nodes, so the eye also shows them.
      case arrow: ArrowId =>
        val parts = graph.arrows.get(arrow).fold(Set[ElementId](arrow))(VisibilityRules.arrowParts)
        state.hiddenElements.update(hidden => if visible then hidden -- parts else hidden ++ Set[ElementId](arrow))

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

  /** The control of an arrow: go to the node at its other end. */
  def goTo(row: ElementRow, node: NodeId): HtmlElement =
    span(
      cls   := "el-go",
      title := s"Go to ${row.label}",
      i(cls := "bi bi-crosshair"),
      onClick.stopPropagation --> (_ => follow(node))
    )

  def sidePicture(side: ArrowSide): HtmlElement =
    val (icon, name) = side match
      case ArrowSide.Out  => ("bi-arrow-right", "Arrow to")
      case ArrowSide.In   => ("bi-arrow-left", "Arrow from")
      case ArrowSide.Loop => ("bi-arrow-repeat", "Arrow to the same node")
      case ArrowSide.Line => ("bi-dash-lg", "Arrow with")
    span(cls := "el-kind", role := "img", aria.label := name, i(cls := s"bi $icon"))

  def chevron(key: RowKey, isOpen: Boolean): HtmlElement =
    span(
      cls := "el-chevron",
      cls("el-closed") := !isOpen,
      i(cls := (if isOpen then "bi bi-chevron-down" else "bi bi-chevron-right")),
      onClick.stopPropagation --> { _ =>
        cursorV.set(Some(key))
        setOpen(key, !isOpen)
      },
      // Two fast clicks on the chevron are not a double click on the row.
      onDblClick.stopPropagation --> Observer.empty
    )

  def rowView(row: ElementRow): HtmlElement =
    val element = row.key.element
    val visible = element.map(id => id -> visibility(state.fullGraphNow(), id))
    div(
      cls    := "el-row",
      idAttr := rowId(row.key),
      role   := "treeitem",
      aria.level := row.depth + 1,
      row.isOpen.map(aria.expanded := _),
      cls("el-cell-row") := row.picture == RowPicture.Cell,
      cls("el-selected") <-- selected.map(_.has(row.key)).distinct,
      cls("el-cursor") <-- cursorV.signal.map(_.contains(row.key)).distinct,
      visible.map((_, v) => cls("el-hidden") <-- v.map(!_)),
      Option.when(row.depth > 0)(span(cls := "el-guides", width.px := row.depth * guideStep)),
      row.isOpen.map(chevron(row.key, _)),
      row.picture match
        case RowPicture.NoPicture  => emptyMod
        case RowPicture.Cell       => span(cls := "el-kind", i(cls := "bi bi-dash-lg"))
        case RowPicture.Side(side) => sidePicture(side)
        // A node with no arrow has no chevron. Its mark keeps the column of the other marks.
        case RowPicture.Mark(mark) =>
          List(Option.when(row.isOpen.isEmpty)(span(cls := "el-no-chevron")), Some(ElementMarkView(mark, page))).flatten
      ,
      span(cls := "el-label", title := row.tip, row.label),
      row.tag.map(span(cls := "el-id", _)),
      span(
        cls := "el-end",
        // Each end has the value. WebKit gives an inherited variable of the list to each element of each row, and for 660
        // rows this took five times as long.
        right <-- rowEnds.right,
        row.note.map(span(cls := "el-count", _)),
        element.collect { case group: GroupId => fold(group) },
        row.leadsTo.map(goTo(row, _)),
        visible.map(eye(_, _))
      ),
      onClick --> (e => select(row.key, extend = e.shiftKey)),
      row.leadsTo.map(node => onDblClick.preventDefault.stopPropagation --> (_ => follow(node))),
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
      case ListOption.Show(kind)        => kindV.set(kind)
      case ListOption.ListHidden        => listHiddenV.update(!_)
      case ListOption.SetGroups(isOpen) => outlineV.now().foreach(o => chosenNow.update(_ ++ o.groupRows.map(_ -> isOpen)))
      case ListOption.SetNodes(isOpen)  => outlineV.now().foreach(o => chosenNow.update(_ ++ o.nodeRows.map(_ -> isOpen)))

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
          MenuEntry.MenuOption("Open all groups", ListOption.SetGroups(true)),
          MenuEntry.MenuOption("Close all groups", ListOption.SetGroups(false)),
          MenuEntry.MenuOption("Open all nodes", ListOption.SetNodes(true)),
          MenuEntry.MenuOption("Close all nodes", ListOption.SetNodes(false))
        )

  // No visible title: the panel has it. The region has the name for a screen reader.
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
    outline.combineWithFn(query, state.hiddenElements.signal, chosen)(_.rows(_, _, _)) --> rowsV,
    query.map(q => (q.kind, q.words)).changes.distinct --> (_ => chosenInSearchV.set(Map.empty)),
    // The list also goes to the row when the panel opens, because a closed panel cannot scroll.
    selected.combineWith(state.leftPanelVisible.signal) --> { (selected, isVisible) =>
      if isVisible then rowOf(selected).foreach(reveal)
    },
    div(
      cls := "el-tools flex-none",
      div(
        cls := "el-field",
        i(cls := "bi bi-search", aria.hidden := true),
        searchBox,
        IconMenu("bi-sliders2", "List options", options, choose, isOn = query.map(q => q.kind.isDefined || !q.listHidden))
      ),
      // The same nodes as a table, below the canvas.
      IconButtonTitled("bi bi-table", "Table of the nodes", cls("active") <-- state.nodeTable.signal.map(_.isOpen))(
        state.nodeTable.update(t => t.copy(isOpen = !t.isOpen))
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
      cls("hidden") <-- gap.combineWithFn(isLayout)((gap, isLayout) => gap.isDefined || isLayout),
      span(child.text <-- matches.combineWithFn(query)((found, query) => if query.isNarrow then s"${found.size} found" else found.summary)),
      a(
        cls   := "el-select-shown",
        cls("hidden") <-- query.map(!_.isNarrow),
        title := "Select each element that the filter finds (Enter in the filter does the same)",
        "Select all",
        onClick --> (_ => selectMatches())
      )
    )
  )

/** The selected elements and cells, as the list sees them. */
private final case class Picked(ids: ElementIds, cells: Set[RowKey]) derives CanEqual:

  /** An arrow has two rows, and each of them has the color of the selection. */
  def has(key: RowKey): Boolean = cells(key) || key.element.exists(ids.contains)

/** The width of one level of the tree, in pixels. The style of the guide lines has the same value. */
private val guideStep = 16

/** Keeps the ends of the rows (the counts and the controls) at the visible edge of the list, when a row is wider than the
  * list. It owns the state of the scroll to the side.
  *
  * A sticky box does this with no code, but it has a cost. WebKit makes a layer for each sticky box, and it examines all
  * of them after each change of the list and after each scroll. Thus the ends have two states:
  *
  *   - At rest, each end has a relative position, and [[right]] puts it at the edge. No end is sticky.
  *   - While the list moves to the side, the rows near the view stick. WebKit scrolls the list apart from the page, so only
  *     a sticky box stays at the edge. The other rows do not show, so they keep the value from before the move.
  *
  * @param listBox the box that scrolls
  * @param rowsBox the box of the rows, in `listBox`
  */
private final class RowEnds(listBox: => dom.html.Element, rowsBox: => dom.html.Element):

  /** The last widths and the last scroll. A scroll changes only this value, and it writes no shift. */
  private var sideScroll = SideScroll(rows = 0, view = 0, left = 0)

  /** The rows that stick now. They are elements and not indexes, because the rows can change during a move. */
  private var stuck = Vector.empty[dom.Element]

  private val shiftV = Var(Option.empty[Double])
  private val moves  = EventBus[Unit]()

  /** True when a row is wider than the list. */
  val isWide: Signal[Boolean] = shiftV.signal.map(_.isDefined).distinct

  /** The `right` of each end at rest. It is empty when no row is wider than the list. */
  val right: Signal[String] = shiftV.signal.distinct.map(_.fold("")(shift => s"${shift}px"))

  /** The modifiers of `listBox`. */
  val followList: Seq[Modifier[HtmlElement]] = Seq(
    onMountUnmountCallbackWithState(
      mount = _ =>
        // The browser calls the observer before it paints, so no picture shows an end at the wrong place. A new shift
        // changes no width, so it does not call the observer again.
        val observer = dom.ResizeObserver((entries, _) => readWidths(entries))
        observer.observe(listBox)
        observer.observe(rowsBox)
        observer
      ,
      unmount = (_, observer) =>
        observer.foreach(_.disconnect())
        unstick()
    ),
    onScroll --> (_ => readScroll()),
    moves.events.debounce(RowEnds.pauseMs) --> (_ => rest())
  )

  private def readWidths(entries: js.Array[dom.ResizeObserverEntry]): Unit =
    sideScroll = entries.foldLeft(sideScroll.copy(left = listBox.scrollLeft)): (scroll, entry) =>
      // `contentRect` has the fractions of a pixel, and it leaves the scrollbar out.
      val width = entry.contentRect.width
      if entry.target eq listBox then scroll.copy(view = width) else scroll.copy(rows = width)
    shiftV.set(sideScroll.shift)

  /** A scroll up or down at rest only reads `scrollLeft`. During a move, it brings other rows near the view, and they must
    * also stick.
    */
  private def readScroll(): Unit =
    val left     = listBox.scrollLeft
    val isToSide = left != sideScroll.left
    if isToSide then
      sideScroll = sideScroll.copy(left = left)
      moves.emit(())
    if isToSide || stuck.nonEmpty then stickNearRows()

  /** The marks of a move only grow, so each row gets one write. The write goes directly to the element, because a signal
    * for each row costs more.
    */
  private def stickNearRows(): Unit =
    val rows = rowsBox.children
    val near = ElementOutline.nearRows(listBox.scrollTop, listBox.clientHeight, rowsBox.offsetHeight, rows.length)
    val next = near.map(rows(_)).filterNot(_.hasAttribute(RowEnds.sticks))
    next.foreach(_.setAttribute(RowEnds.sticks, ""))
    stuck = stuck ++ next

  private def unstick(): Unit =
    stuck.foreach(_.removeAttribute(RowEnds.sticks))
    stuck = Vector.empty

  /** The end of a move. The browser paints nothing between the two steps. */
  private def rest(): Unit =
    unstick()
    sideScroll = sideScroll.copy(left = listBox.scrollLeft)
    shiftV.set(sideScroll.shift)

private object RowEnds:

  /** The mark of a row that sticks. */
  val sticks = "data-sticks"

  /** The time from the last move to the side until the list is at rest, in milliseconds. */
  val pauseMs = 150
