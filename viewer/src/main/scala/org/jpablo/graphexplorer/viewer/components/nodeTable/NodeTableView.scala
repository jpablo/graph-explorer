package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.viewer.components.CanvasBarsPlacement
import org.jpablo.graphexplorer.viewer.components.leftPanel.{ElementMark, ElementMarkView, ElementOutline, NodeFacts}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.domUtils.ariaActiveDescendant
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{NodeTablePanel, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.jpablo.graphexplorer.viewer.widgets.*
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.scalajs.js
import scala.scalajs.js.timers.setTimeout

/** A filter on the page. The `id` is the identity of its field. */
private final case class NodeFilter(id: Int, condition: NodeCondition) derives CanEqual

/** The table of the nodes: a panel below the canvas with one row for each node. It is for the work with many nodes: to
  * compare them, to sort them, and to select the ones that match some filters.
  *
  * [[NodeTable]] decides which rows there are, and in which order. This view draws them, and it keeps the filters and the
  * sort. The filters stay while the panel is closed.
  *
  *   - The selection of the table is the selection of the canvas. Thus the inspector and the commands act on the rows that
  *     the person selects here.
  *   - A click selects one row, with Shift all the rows from the last one, and with the command key one row more.
  *   - A double click, Enter and the control at the end of a row go to the node on the canvas.
  *
  * All the rows are in the page, and each click on the canvas is a selection. Thus a selection writes only in the rows that
  * change ([[NodeFlags]]), and the style gives a row at rest no box that needs a layer.
  */
def NodeTablePane(state: ViewerState): Div =
  val filtersV = Var(Vector.empty[NodeFilter])
  val sortV    = Var(Option.empty[NodeSort])
  val isOpen   = state.nodeTable.signal.map(_.isOpen).distinct
  div(
    cls := "gx-node-table print:hidden",
    cls("gx-node-table-closed") <-- isOpen.map(!_),
    // The canvas has a different height, so the drawing gets a new fit.
    CanvasBarsPlacement.onHeightChange(() => state.fitSpaceChanged()),
    child.maybe <-- isOpen.map(Option.when(_)(OpenNodeTable(state, filtersV, sortV)))
  )

/** Keeps the class `nt-aside` on the scroll box of the table while the table is wider than it. Only then the style makes the
  * end of a row sticky.
  *
  * This is not a container query: WebKit does the layout of a query container before the rows that moved have boxes again.
  * Then the table has no length for a moment, and a sort moves its scroll to the top.
  *
  * The browser calls the observer after the layout and before the picture, so the widths cost nothing. The observer sees
  * each change of the box, also when a scrollbar takes a part of it. The columns cannot change the answer: the table has a
  * fixed smallest width, and the columns with a width need less than that.
  */
private val markAside: Modifier[HtmlElement] =
  onMountUnmountCallbackWithState(
    mount = ctx =>
      val box = ctx.thisNode.ref
      val observer = dom.ResizeObserver: (_, _) =>
        if box.scrollWidth > box.clientWidth then box.classList.add("nt-aside") else box.classList.remove("nt-aside")
      observer.observe(box)
      observer
    ,
    unmount = (_, observer) => observer.foreach(_.disconnect())
  )

private def OpenNodeTable(state: ViewerState, filtersV: Var[Vector[NodeFilter]], sortV: Var[Option[NodeSort]]): Div =
  val outline: Signal[(Vector[NodeFacts], Vector[NodeColumn])] =
    state.fullGraph.combineWithFn(state.drawnFullGraph, state.isDrawnByMermaid): (graph, drawn, isDrawnByMermaid) =>
      val nodes = ElementOutline(graph, drawn, isDrawnByMermaid, id => ElementOutline.cellsOf(state, id)).nodeFacts
      (nodes, NodeTable.columns(nodes, graph.tpe.isDirected))
  val nodes   = outline.map(_._1).distinct
  val columns = outline.map(_._2).distinct

  // The table on the page shows this value, so an event handler reads the same rows as the person sees.
  val rowsV = Var(Vector.empty[NodeFacts])
  // The row with the highlight of the keys, and the row where a range starts.
  val cursorV = Var(Option.empty[NodeId])
  var anchor  = Option.empty[NodeId]
  // The filter that the person added last. Its field takes the focus one time.
  var added = Option.empty[Int]

  val page = DiagramColors.pageColors(state.diagramDarkColors.signal)

  // ── the selection ──────────────────────────────────────────────────────────

  val selectedIds: Signal[Set[NodeId]] =
    state.selection.signal.map(_.ids.collect { case id: NodeId => id }.toSet).distinct

  // The state of each row, for its look.
  val isSelected = NodeFlags()
  val isCursor   = NodeFlags()

  def rowIds(): Vector[NodeId] = rowsV.now().map(_.id)

  def selectOne(id: NodeId): Unit =
    cursorV.set(Some(id))
    anchor = Some(id)
    state.selection.updateSelectionStatus(id)(false)

  def selectTo(id: NodeId): Unit =
    cursorV.set(Some(id))
    if anchor.isEmpty then anchor = Some(id)
    state.selection.set1(NodeTable.range(rowIds(), anchor, id).toSet)

  def selectRows(): Unit = state.selection.set1(rowIds().toSet)

  def click(id: NodeId, e: dom.MouseEvent): Unit =
    if e.shiftKey then selectTo(id)
    else if Platform.commandKey(e.metaKey, e.ctrlKey, Platform.isMac) then
      cursorV.set(Some(id))
      anchor = Some(id)
      state.selection.toggle(id)
    else selectOne(id)

  def goTo(id: NodeId): Unit =
    selectOne(id)
    state.keyboardNav.reveal(id)

  // ── the rows ───────────────────────────────────────────────────────────────

  def rowId(id: NodeId): String = s"nt-row-${js.URIUtils.encodeURIComponent(id.value)}"

  def swatch(mark: ElementMark): HtmlElement =
    span(
      cls := "nt-swatch",
      styleAttr <-- page.map(page => ElementMark.colors(mark, page)._1.fold("display: none")(color => s"background-color: $color"))
    )

  def orBlank(text: String): HtmlElement =
    if text.isEmpty then span(cls := "nt-blank", "—") else span(cls := "nt-text", title := text, text)

  // The group of the node and the groups around it are two parts, because a narrow column cuts the outer part first.
  def groupCell(node: NodeFacts): HtmlElement =
    node.groups.map(_.label) match
      case outer :+ inner if outer.nonEmpty =>
        div(
          cls := "nt-group",
          span(cls := "nt-outer", outer.mkString(" › ")),
          span(cls := "nt-between", "›"),
          span(cls := "nt-inner", inner)
        )
      case groups => orBlank(groups.mkString)

  def cell(node: NodeFacts, column: NodeColumn): HtmlElement =
    column match
      case NodeColumn.Name =>
        td(
          div(
            cls := "nt-name",
            ElementMarkView(node.mark, page),
            span(cls := "nt-label", title := (if node.text.nonEmpty && node.text != node.label then node.text else node.id.value), node.label),
            node.tag.map(span(cls := "nt-tag", _))
          )
        )
      case NodeColumn.Shape => td(cls := "nt-shape", orBlank(node.shape))
      case NodeColumn.Fill  => td(div(cls := "nt-fill", node.fill.map(_ => swatch(node.mark)), orBlank(node.fill.getOrElse(""))))
      case NodeColumn.Group => td(title := NodeTable.groupText(node), groupCell(node))
      case c: (NodeColumn.In.type | NodeColumn.Out.type | NodeColumn.Arrows.type) =>
        val n = NodeTable.count(node, c)
        td(cls := "nt-number", cls("nt-zero") := n == 0, n.toString)

  def rowView(node: NodeFacts, columns: Vector[NodeColumn]): HtmlElement =
    val visible = state.isElementVisible(node.id)
    tr(
      cls    := "nt-row",
      idAttr := rowId(node.id),
      cls("nt-selected") <-- isSelected.of(node.id),
      aria.selected <-- isSelected.of(node.id),
      cls("nt-cursor") <-- isCursor.of(node.id),
      cls("nt-hidden") <-- visible.map(!_),
      columns.map(cell(node, _)),
      td(
        cls := "nt-controls",
        div(
          span(
            cls   := "nt-go",
            title := s"Go to ${node.label}",
            i(cls := "bi bi-crosshair"),
            onClick.stopPropagation --> (_ => goTo(node.id))
          ),
          span(
            cls := "nt-eye",
            title <-- visible.map(if _ then "Hide" else "Show"),
            i(cls := "bi", cls("bi-eye") <-- visible, cls("bi-eye-slash") <-- visible.map(!_)),
            onClick.stopPropagation(_.sample(visible)) --> { isVisible =>
              if isVisible then state.hideNodes(Set(node.id)) else state.showNodes(Set(node.id))
            }
          )
        )
      ),
      onClick --> (click(node.id, _)),
      onDblClick.preventDefault.stopPropagation --> (_ => goTo(node.id))
    )

  def titleView(column: NodeColumn): HtmlElement =
    val sort = sortV.signal.map(_.filter(_.column == column)).distinct
    th(
      cls("nt-number") := NodeTable.isCount(column),
      aria.sort <-- sort.map(_.fold("none")(s => if s.isDown then "descending" else "ascending")),
      button(
        typ := "button",
        cls("nt-sorted") <-- sort.map(_.isDefined),
        title <-- sort.map:
          case None                   => s"Sort by ${column.title.toLowerCase}"
          case Some(s) if !s.isDown   => s"Sort by ${column.title.toLowerCase}, down"
          case Some(_)                => "Back to the order of the source"
        ,
        span(column.title),
        i(cls := "bi", cls("bi-arrow-up") <-- sort.map(!_.exists(_.isDown)), cls("bi-arrow-down") <-- sort.map(_.exists(_.isDown))),
        onClick --> (_ => sortV.update(NodeTable.nextSort(_, column)))
      )
    )

  // ── the keys ───────────────────────────────────────────────────────────────

  def handleKey(e: dom.KeyboardEvent): Unit =
    def take(action: => Unit): Unit =
      // The browser scrolls the table for these keys, and the canvas moves its selection.
      e.preventDefault()
      e.stopPropagation()
      action
    val isCommand = Platform.commandKey(e.metaKey, e.ctrlKey, Platform.isMac)
    val onTitle   = e.target.isInstanceOf[dom.html.Button]
    e.key match
      case "a" if isCommand && !e.shiftKey && !e.altKey                     => take(selectRows())
      case _ if e.metaKey || e.ctrlKey || e.altKey                          => ()
      case KeyValue.Escape                                                  => take(state.canvasContainerFocus.emit(true))
      case KeyValue.Enter if !onTitle                                       => take(cursorV.now().filter(rowIds().contains).foreach(goTo))
      case KeyValue.ArrowDown | KeyValue.ArrowUp | KeyValue.Home | KeyValue.End =>
        take:
          NodeTable.step(e.key, rowIds(), cursorV.now()).foreach: id =>
            if e.shiftKey then selectTo(id) else selectOne(id)
            scrollTo(id)
      case _ => ()

  // ── the filters ────────────────────────────────────────────────────────────

  def addFilter(column: NodeColumn): Unit =
    val id = filtersV.now().map(_.id).maxOption.getOrElse(0) + 1
    added = Some(id)
    filtersV.update(_ :+ NodeFilter(id, NodeCondition.of(column)))

  def filterView(filter: NodeFilter): HtmlElement =
    def set(condition: NodeCondition): Unit =
      filtersV.update(_.map(f => if f.id == filter.id then f.copy(condition = condition) else f))

    /** The value of a new filter takes the focus, so the person can write or choose at once. */
    val focusWhenNew: Mods = onMountCallback: ctx =>
      if added.contains(filter.id) then
        added = None
        ctx.thisNode.ref.asInstanceOf[dom.html.Element].focus()

    val fieldKeys: Mods = onKeyDown --> { e =>
      e.key match
        case KeyValue.Enter =>
          e.preventDefault()
          selectRows()
        case KeyValue.ArrowDown if rowsV.now().nonEmpty =>
          e.preventDefault()
          tableView.ref.focus(new dom.FocusOptions { preventScroll = true })
        case _ => ()
    }

    def tests[A](values: Array[A], now: A, text: A => String)(onPick: A => Unit)(using CanEqual[A, A]): HtmlElement =
      SelectBox(
        SelectVariant.xs,
        cls        := "nt-test",
        aria.label := s"Test of ${filter.condition.title.toLowerCase}",
        values.toSeq.zipWithIndex.map((v, i) => option(value := i.toString, selected := v == now, text(v))),
        onChange.mapToValue --> (i => i.toIntOption.flatMap(values.lift).foreach(onPick))
      )

    val valueLabel = aria.label := s"Value of ${filter.condition.title.toLowerCase}"

    val fields: Seq[HtmlElement] = filter.condition match
      case c: NodeCondition.ByName =>
        val own = Var(c)
        Seq(
          tests(TextTest.values, c.test, _.title)(t => own.update(_.copy(test = t))),
          InputField(
            InputVariant.xs,
            cls := "nt-value",
            valueLabel,
            placeholder  := "text",
            defaultValue := c.text,
            onInput.mapToValue --> (text => own.update(_.copy(text = text))),
            own.signal.changes --> (set(_)),
            fieldKeys,
            focusWhenNew
          )
        )
      case c: NodeCondition.ByChoice =>
        val own                    = Var(c)
        def keyOf(pick: Pick)    = pick match
          case Pick.Nothing    => "-"
          case Pick.Value(key) => s"=$key"
        def pickOf(key: String) = if key == "-" then Pick.Nothing else Pick.Value(key.drop(1))
        Seq(
          tests(ChoiceTest.values, c.test, _.title)(t => own.update(_.copy(test = t))),
          SelectBox(
            SelectVariant.xs,
            cls := "nt-value",
            cls("nt-unset") <-- own.signal.map(_.pick.isEmpty),
            valueLabel,
            children <-- nodes.map: nodes =>
              val now = own.now().pick
              option(value := "", disabled := true, hidden := true, selected := now.isEmpty, "choose…")
                +: NodeTable
                  .choices(nodes, c.column, now)
                  .map((pick, text) => option(value := keyOf(pick), selected := now.contains(pick), text))
            ,
            onChange.mapToValue --> (key => own.update(_.copy(pick = Some(pickOf(key))))),
            own.signal.changes --> (set(_)),
            focusWhenNew
          )
        )
      case c: NodeCondition.ByCount =>
        val own = Var(c)
        Seq(
          tests(CountTest.values, c.test, _.title)(t => own.update(_.copy(test = t))),
          InputField(
            InputVariant.xs,
            cls := "nt-value nt-value-number",
            valueLabel,
            typ          := "number",
            minAttr      := "0",
            placeholder  := "0",
            defaultValue := c.number.fold("")(_.toString),
            onInput.mapToValue --> (text => own.update(_.copy(number = text.trim.toIntOption))),
            own.signal.changes --> (set(_)),
            fieldKeys,
            focusWhenNew
          )
        )

    div(
      cls := "nt-filter",
      cls("nt-shape") := filter.condition.title == NodeColumn.Shape.title,
      span(cls := "nt-filter-name", filter.condition.title),
      fields,
      IconButtonTitled("bi bi-x", "Remove the filter")(filtersV.update(_.filterNot(_.id == filter.id)))
    )

  // ── the page ───────────────────────────────────────────────────────────────

  lazy val tableView: HtmlElement = table(
    cls        := "nt-table",
    role       := "grid",
    aria.label := "Nodes of the diagram",
    aria.multiSelectable := true,
    tabIndex   := 0,
    ariaActiveDescendant <-- cursorV.signal.map(_.fold("")(rowId)),
    htmlTag("colgroup")(
      children <-- columns.map(columns => (columns.map(c => s"nt-col-${c.title.toLowerCase}") :+ "nt-col-controls").map(c => htmlTag("col")(cls := c)))
    ),
    thead(tr(children <-- columns.map(_.map(titleView) :+ th()))),
    // The rows are values. An equal row keeps its element in the page.
    tbody(children <-- rowsV.signal.combineWithFn(columns)((rows, columns) => rows.map(_ -> columns)).split(identity) { case ((node, columns), _, _) =>
      rowView(node, columns)
    }),
    onFocus --> { _ =>
      if !cursorV.now().exists(rowIds().contains) then cursorV.set(rowsV.now().headOption.map(_.id))
    },
    onKeyDown --> handleKey
  )

  lazy val scrollBox: Div = div(cls := "nt-scroll", markAside, tableView)

  /** Scroll the table to the row of `id`. The titles cover the top of the table, so a row below them does not show. The page
    * gets the new rows first.
    */
  def scrollTo(id: NodeId): Unit =
    setTimeout(0):
      Option(dom.document.getElementById(rowId(id))).foreach: row =>
        val list   = scrollBox.ref
        val titles = list.querySelector("thead").getBoundingClientRect().height
        val box    = row.getBoundingClientRect()
        val top    = box.top - list.getBoundingClientRect().top - titles + list.scrollTop
        ElementOutline.scrollTo(list.scrollTop, list.clientHeight - titles, top, box.height).foreach(list.scrollTop = _)

  /** Show the row of a node that is selected on the canvas. */
  def follow(id: NodeId): Unit =
    if !cursorV.now().contains(id) then
      cursorV.set(Some(id))
      anchor = Some(id)
    scrollTo(id)

  val isNarrow = filtersV.signal.map(_.nonEmpty).distinct

  val gap: Signal[Option[HtmlElement]] =
    nodes.map(_.isEmpty).combineWithFn(rowsV.signal.map(_.isEmpty))((_, _)).distinct.map:
      case (true, _) => Some(EmptyState("bi-table", "No nodes yet", "The nodes of the diagram show here.", EmptySize.Section)())
      case (_, true) =>
        Some(
          EmptyState("bi-funnel", "No node matches", "A node must match all the filters.", EmptySize.Section)(
            Button("Clear the filters", onClick --> (_ => filtersV.set(Vector.empty))).small
          )
        )
      case _ => None

  div(
    cls        := "nt-open",
    role       := "region",
    aria.label := "Table of the nodes",
    height.px <-- state.nodeTable.signal.map(_.height).distinct,
    nodes.combineWithFn(filtersV.signal, sortV.signal)((nodes, filters, sort) => NodeTable.rows(nodes, filters.map(_.condition), sort)) --> rowsV,
    selectedIds --> (isSelected.set(_)),
    cursorV.signal --> (cursor => isCursor.set(cursor.toSet)),
    // The table follows the canvas: one selected node always has its row in the view.
    selectedIds --> (ids => if ids.sizeIs == 1 then ids.foreach(follow)),
    PanelResizer(
      PanelEdge.Top,
      size = () => state.nodeTable.now().height,
      setSize = px => state.nodeTable.update(_.copy(height = NodeTablePanel.clampHeight(px, dom.window.innerHeight))),
      reset = () => state.nodeTable.update(_.copy(height = NodeTablePanel.defaultHeight)),
      cls := "nt-resizer"
    ),
    div(
      cls := "nt-box",
      div(
        cls := "nt-bar",
        div(
          cls := "nt-title",
          "Nodes",
          span(
            cls := "nt-count",
            text <-- rowsV.signal.combineWithFn(nodes, isNarrow)((rows, nodes, isNarrow) =>
              if isNarrow then s"${rows.size} of ${nodes.size}" else nodes.size.toString
            )
          )
        ),
        div(
          cls := "nt-filters",
          children <-- filtersV.signal.split(_.id)((_, filter, _) => filterView(filter)),
          Dropdown[NodeColumn](
            title = span(i(cls := "bi bi-plus"), "Filter"),
            options = columns.map(_.map(c => MenuEntry.MenuOption(c.title, c))),
            onPick = _ --> (addFilter(_)),
            icon = emptyMod
          ).amend(cls := "nt-add")
        ),
        div(
          cls := "nt-bar-end",
          span(cls := "nt-count", text <-- selectedIds.map(ids => if ids.isEmpty then "" else s"${ids.size} selected")),
          a(
            cls := "nt-select-all",
            cls("hidden") <-- isNarrow.combineWithFn(rowsV.signal)((narrow, rows) => !narrow || rows.isEmpty),
            title := "Select each node that the filters find",
            "Select all",
            onClick --> (_ => selectRows())
          ),
          IconButtonTitled("bi bi-x-lg", "Close the table")(state.nodeTable.update(_.copy(isOpen = false)))
        )
      ),
      child.maybe <-- gap,
      scrollBox.amend(cls("hidden") <-- gap.map(_.isDefined))
    )
  )
