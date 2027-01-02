package org.jpablo.graphexplorer.board

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{title as titleAttr, *}
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.gxcore.model.BoardItem
import org.jpablo.graphexplorer.library.{FileText, Library, ShownFile}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.backends.RenderState
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.components.ErrorAlert
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerSettings, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.MenuOption
import org.jpablo.graphexplorer.viewer.widgets.{Button, Dropdown, EmptyState, IconButton, MenuEntry, MenuPlace, PrimaryDropdown, TooltipPos, ghost, small}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

/** What the frame of an item shows. */
private enum ItemContent derives CanEqual:
  /** The store did not give the data source of the item yet. */
  case Loading

  /** The data source is missing. The item stays on the board (ADR 0003). */
  case Missing

  /** The diagram of the item, with its own state: its source, its graph, its
    * metadata, and its drawing.
    */
  case Shown(target: ViewTarget, viewer: ViewerState)

  def isMissing: Boolean = this match
    case Missing => true
    case _       => false

/** The page of one board: many diagrams on one canvas (ADR 0003).
  *
  * A person moves an item by its title bar, and moves the view with the
  * wheel or with a drag of the background. Each item shows the drawing of its
  * diagram, with the metadata of the diagram: the hidden elements, the
  * collapsed groups, and the renderer. A double click opens the diagram in
  * its own view, where the person changes it.
  *
  * @param settings the settings of the window. Preferences can change them while the board shows.
  */
def BoardView(
    store:    BoardStore,
    graphviz: Graphviz,
    router:   Router,
    errors:   EventBus[String],
    settings: Signal[ViewerSettings],
    // The desktop connects the board to the open handshake here. The result
    // takes the connection away, and the unmount calls it.
    wire: BoardState => () => Unit = _ => () => ()
): Div =
  // One owner for this visit of the board. The unmount kills it.
  val viewOwner = new ManualOwner
  val state     = BoardState(store, errors.writer)(using viewOwner)
  val unwire    = wire(state)

  val candidates = Var(List.empty[BoardCandidate])
  def readCandidates(): Unit = store.candidates().foreach(candidates.set)

  // The entries of the add menu. `None` is the note of an empty library.
  val addEntries: Signal[Seq[MenuEntry[Option[BoardCandidate]]]] = candidates.signal.map:
    case Nil => Seq(MenuOption("The library has no diagrams.", None))
    case all => all.map(candidateRow)

  def add(selected: Option[BoardCandidate]): Unit =
    selected.foreach(candidate => state.add(candidate.location, Some(candidate.name)))

  // A drag of the background moves the view. The value is the last place of the pointer.
  var pan: Option[(Double, Double)] = None

  val layer = div(
    cls := "board-layer",
    styleAttr <-- state.viewport.signal.map(view => s"transform: ${view.css};"),
    children <-- state.board.signal
      .map(_.items)
      // A different location is a different data source, so it gets a new frame.
      .split(item => s"${item.id}\n${item.location}"): (_, initial, item) =>
        itemFrame(initial, item, state, graphviz, router, errors, settings)
  )

  lazy val canvas: Div = div(
    cls := "board-canvas",
    layer,
    onMountCallback: ctx =>
      state.canvasSize = () => (ctx.thisNode.ref.clientWidth.toDouble, ctx.thisNode.ref.clientHeight.toDouble)
    ,
    // The wheel moves the view. With Ctrl or Cmd, and for a pinch, it changes the scale.
    onWheel.preventDefault --> { event =>
      if event.ctrlKey || event.metaKey then
        val box = canvas.ref.getBoundingClientRect()
        state.zoomAt(event.clientX - box.left, event.clientY - box.top, math.exp(-event.deltaY / 300))
      else state.panBy(-event.deltaX, -event.deltaY)
    },
    onPointerDown --> { event =>
      val onBackground = (event.target eq canvas.ref) || (event.target eq layer.ref)
      if event.button == 0 && onBackground then
        pan = Some((event.clientX, event.clientY))
        state.selected.set(None)
        capturePointer(canvas.ref, event)
    },
    onPointerMove --> { event =>
      pan.foreach: (x, y) =>
        state.panBy(event.clientX - x, event.clientY - y)
        pan = Some((event.clientX, event.clientY))
    },
    onPointerUp --> (_ => pan = None),
    onPointerCancel --> (_ => pan = None),
    child.maybe <-- state.status.signal.combineWithFn(state.board.signal): (status, board) =>
      status match
        case BoardStatus.Failed(message) =>
          Some(EmptyState("bi-exclamation-triangle", "The app cannot read this board", message)())
        case BoardStatus.Ready if board.items.isEmpty =>
          Some(
            EmptyState("bi-easel", "This board is empty", "Put diagrams of your library side by side on one canvas.")(
              PrimaryDropdown[Option[BoardCandidate]](
                label = "Add diagram",
                options = addEntries,
                onSelect = add,
                onOpen = () => readCandidates()
              )
            ).amend(idAttr := "board-empty")
          )
        case _ => None
  )

  // A board of the desktop app shows its file, as the title of a diagram does. The name of a board is the name of its
  // file, so the file adds only the folder and the extension.
  def besideName(part: (ShownFile, String) => Option[HtmlElement]) =
    child.maybe <-- store.path.combineWithFn(store.name)((path, name) => path.map(Library.shownFile).flatMap(part(_, name)))

  div(
    idAttr := "board-view",
    div(
      cls := "board-bar",
      Button(
        aria.label := "Back to the library",
        i(cls := "bi bi-arrow-left"),
        "Library",
        onClick --> (_ => router.navigateTo(Route.Home))
      ).ghost.small,
      span(
        cls    := "board-name",
        idAttr := "board-name",
        i(cls := "bi bi-easel mr-2"),
        besideName(FileText.beforeTitle),
        child.text <-- store.name,
        besideName(FileText.afterName)
      ),
      div(cls := "flex-1"),
      IconButton("bi-dash", "Zoom out", TooltipPos.bottom)(state.zoomBy(1 / 1.25)),
      Button(
        idAttr    := "board-zoom",
        cls       := "tabular-nums",
        titleAttr := "Go to the scale 100%",
        child.text <-- state.viewport.signal.map(view => s"${(view.scale * 100).round}%"),
        onClick --> (_ => state.resetZoom())
      ).ghost.small,
      IconButton("bi-plus", "Zoom in", TooltipPos.bottom)(state.zoomBy(1.25)),
      Button(idAttr := "board-fit", "Fit", onClick --> (_ => state.fit())).ghost.small,
      Dropdown[Option[BoardCandidate]](
        title = Seq[Modifier.Base](
          i(cls := "bi bi-plus-circle mr-1"),
          "Add diagram"
        ),
        options = addEntries,
        onPick = _ --> add,
        menuCls = "board-add-menu",
        place = MenuPlace.belowEnd,
        // The list is read at each open, because the library can change.
        onOpen = () => readCandidates()
      ).amend(idAttr := "board-add")
    ),
    canvas,
    ErrorAlert(errors),
    onUnmountCallback: _ =>
      unwire()
      viewOwner.killSubscriptions()
  )

/** The row of a diagram in the add menu. A diagram with a file shows the file under its name, as a card of the library
  * does. The full path shows under the pointer.
  */
private def candidateRow(candidate: BoardCandidate): MenuEntry[Option[BoardCandidate]] =
  val name = candidate.name
  candidate.file match
    case None => MenuOption(name, Some(candidate))
    case Some(file) =>
      val lines = div(
        cls := "gx-menu-lines",
        div(cls := "gx-card-title", span(cls := "gx-menu-text", name), FileText.afterName(file, name)),
        FileText.line(file, name)
      )
      // The letters that a person types in the menu find the start of the description, so the name is first.
      MenuOption(lines, Some(candidate), description = Some(s"$name\n${file.path}"))

/** Send each later event of this pointer to `element`, also when the pointer
  * leaves it. Thus a fast drag does not lose its element.
  */
private def capturePointer(element: dom.EventTarget, event: dom.PointerEvent): Unit =
  // The browser refuses a pointer that is not active, for example the pointer
  // of an event that code made. The drag then works while the pointer is on
  // the element.
  try
    element.asInstanceOf[js.Dynamic].setPointerCapture(event.pointerId)
    ()
  catch case _: js.JavaScriptException => ()

/** The frame of one item: a title bar, and the drawing of the diagram.
  *
  * The frame makes the `ViewerState` of its diagram, on an owner of its own.
  * The unmount kills the owner, so an item that leaves the board releases the
  * state of its diagram.
  */
private def itemFrame(
    initial:  BoardItem,
    item:     Signal[BoardItem],
    state:    BoardState,
    graphviz: Graphviz,
    router:   Router,
    errors:   EventBus[String],
    settings: Signal[ViewerSettings]
): Div =
  val id      = initial.id
  val owner   = new ManualOwner
  val content = Var[ItemContent](ItemContent.Loading)
  // False after the unmount. The store can give the target after it.
  var mounted = true

  state.store
    .target(initial)
    .foreach: target =>
      if mounted then
        content.set(target match
          // An item is an embedded view: it does not change the viewer settings of the window.
          case Some(shown) => ItemContent.Shown(shown, ViewerState(shown, graphviz, errorBus = errors, embedded = true)(using owner))
          case None        => ItemContent.Missing
        )

  def open(): Unit =
    content.now() match
      case ItemContent.Shown(target, _) => BoardStore.routeOf(target).foreach(router.navigateTo)
      case _                            => ()

  /** A value of the viewer of the item, or `otherwise` while the item has no viewer. */
  def ofViewer[A](value: ViewerState => Signal[A], otherwise: A): Signal[A] = content.signal.flatMapSwitch:
    case ItemContent.Shown(_, viewer) => value(viewer)
    case _                            => Val(otherwise)

  val title: Signal[String] = ofViewer(_.displayTitle, otherwise = initial.location)

  /** The drawing with the size that the item gives it. `last` is true when no
    * render comes after this drawing. Then the size of the frame goes to the
    * board, for the first fit of the view. The old drawing of a pending render
    * gives no size, so the fit waits for the new drawing.
    */
  def sized(drawing: ReactiveSvgElement[dom.svg.SVG], width: Option[Double], last: Boolean): ReactiveSvgElement[dom.svg.SVG] =
    val box     = drawing.ref.viewBox.baseVal
    val natural = if box != null && box.width > 0 && box.height > 0 then (box.width, box.height) else BoardState.DefaultSize
    val factor  = width.fold(1.0)(_ / natural._1)
    drawing.ref.setAttribute("width", (natural._1 * factor).toString)
    drawing.ref.setAttribute("height", (natural._2 * factor).toString)
    // Mermaid sets a maximum width in the style of the drawing.
    drawing.ref.style.maxWidth = "none"
    if last then state.itemSize(id, natural._1 * factor, natural._2 * factor + BoardFrame.TitleHeight)
    drawing

  /** The text in the place of a drawing. `last` is true when no drawing comes
    * after it. Then its size is the size of the item, for the first fit of
    * the view. A text for the wait gives no size, so the fit waits.
    */
  def placeholder(icon: String, text: String, last: Boolean): Div =
    if last then state.itemSize(id, BoardState.DefaultSize._1, BoardState.DefaultSize._2)
    div(cls := "board-item-placeholder", i(cls := s"bi $icon mr-1"), text)

  def waiting: Div = placeholder("bi-hourglass", "Loading…", last = false)

  /** The body of an item that has a diagram.
    *
    * The body uses the status of the last parse that ended. Before the first
    * parse ends, the graph of the state is a placeholder graph, and Graphviz
    * draws it at once. A failed parse also sets that graph. Thus a drawing
    * counts only after a parse that gave a graph or a render-only kind. A
    * later parse sets the status to Loading, and the body then keeps the last
    * result.
    *
    * The renderer tells the state of its render ([[RenderState]]). A render
    * can wait for a long time, for example in the queue of the Mermaid
    * renderer. While it waits, the body shows the earlier drawing, or the text
    * for the wait. A render that ended with no drawing shows a placeholder
    * with the cause of the renderer. An empty source also gives no drawing.
    * These placeholders give a size, so that the first fit of the board can
    * come.
    */
  def diagramBody(viewer: ViewerState): Signal[Node] =
    def ended(status: DiagramLoadStatus): Option[DiagramLoadStatus] = status match
      case DiagramLoadStatus.Loading => None
      case other                     => Some(other)
    val lastResult = viewer.loadStatus.signal.scanLeft(ended)((last, next) => ended(next).orElse(last)).distinct
    val emptySource = viewer.sourceText.signal.map(_.trim.isEmpty).distinct
    viewer.renderState.combineWithFn(lastResult, emptySource, item.map(_.width).distinct):
      (render, result, empty, width) =>
        val node: Node = (result, render) match
          case (None, _)                                  => waiting
          case (Some(DiagramLoadStatus.Failed(reason)), _) => placeholder("bi-exclamation-triangle", reason, last = true)
          case (Some(_), _) if empty                      => placeholder("bi-file-earmark", "This diagram is empty.", last = true)
          case (Some(_), RenderState.Drawn(drawn))        => sized(drawn.svg, width, last = true)
          case (Some(_), RenderState.Pending(Some(earlier))) => sized(earlier.svg, width, last = false)
          case (Some(_), RenderState.Pending(None))       => waiting
          case (Some(_), RenderState.NoDrawing(cause)) =>
            placeholder("bi-exclamation-triangle", RenderState.noDrawingText(cause), last = true)
        node

  def bodyOf(shown: ItemContent): Signal[Node] = shown match
    case ItemContent.Loading          => Val(waiting)
    case ItemContent.Missing          => Val(placeholder("bi-exclamation-triangle", s"Missing: ${initial.location}", last = true))
    case ItemContent.Shown(_, viewer) => diagramBody(viewer)

  // A drag of the title bar moves the item. The value is the place of the
  // pointer and the place of the item at the start of the drag.
  var drag: Option[(Double, Double, Double, Double)] = None

  def endDrag(): Unit =
    if drag.isDefined then
      drag = None
      state.commit()

  div(
    cls := "board-item",
    dataAttr("item-id") := id,
    cls("selected") <-- state.selected.signal.map(_.contains(id)),
    cls("missing") <-- content.signal.map(_.isMissing),
    styleAttr <-- item.map(placed => s"left: ${placed.x}px; top: ${placed.y}px;"),
    onPointerDown --> (_ => state.selected.set(Some(id))),
    div(
      cls := "board-item-title",
      span(cls := "board-item-name", child.text <-- title),
      button(
        cls        := "board-item-button",
        typ        := "button",
        titleAttr  := "Open the diagram",
        aria.label := "Open the diagram",
        i(cls := "bi bi-box-arrow-up-right"),
        disabled <-- content.signal.map(_.isMissing),
        onClick --> (_ => open())
      ),
      button(
        cls        := "board-item-button",
        typ        := "button",
        titleAttr  := "Remove from the board",
        aria.label := "Remove from the board",
        i(cls := "bi bi-x-lg"),
        onClick --> (_ => state.remove(id))
      ),
      onPointerDown --> { event =>
        val onButton = event.target match
          case element: dom.Element => element.closest("button") != null
          case _                    => false
        if event.button == 0 && !onButton then
          state.board.now().item(id).foreach: placed =>
            drag = Some((event.clientX, event.clientY, placed.x, placed.y))
            capturePointer(event.currentTarget, event)
      },
      onPointerMove --> { event =>
        drag.foreach: (pointerX, pointerY, itemX, itemY) =>
          val scale = state.viewport.now().scale
          state.move(id, itemX + (event.clientX - pointerX) / scale, itemY + (event.clientY - pointerY) / scale)
      },
      onPointerUp --> (_ => endDrag()),
      onPointerCancel --> (_ => endDrag())
    ),
    div(
      cls := "board-item-body",
      // The item follows two settings, as the canvas does: the sheet behind a
      // Mermaid drawing, and the diagram colors on a dark theme. They come from
      // the window and not from the embedded viewer. That viewer reads the
      // settings one time, so it does not see a change in Preferences.
      cls(MermaidBackend.noSheetClass) <-- settings.map(!_.mermaidSheet),
      DiagramColors.followDrawing(
        ofViewer(_.drawing.map(_.map(_.ref)), otherwise = None),
        settings.map(_.diagramDarkColors).distinct
      ),
      child <-- content.signal.flatMapSwitch(bodyOf),
      onDblClick --> (_ => open())
    ),
    onUnmountCallback: _ =>
      mounted = false
      content.now() match
        case ItemContent.Shown(_, viewer) => viewer.closePersistence()
        case _                            => ()
      owner.killSubscriptions()
  )

private object BoardFrame:
  /** The height of the title bar of an item, as the style sheet gives it. */
  val TitleHeight = 28.0
