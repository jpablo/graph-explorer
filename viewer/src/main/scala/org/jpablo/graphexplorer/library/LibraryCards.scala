package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.graphviz.{DotExamples, Graphviz}
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples.ExampleSource
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{ThumbnailRenderer, ThumbnailView}
import org.jpablo.graphexplorer.viewer.telemetry.Telemetry
import org.jpablo.graphexplorer.viewer.widgets.{ConfirmDialog, IconButton, TooltipPos}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The parts of one object of the library. A diagram and a board have the same parts, so the two have the same card and
  * the same row.
  *
  * The value holds elements of the page, and an element has one place. Thus each card and each row needs its own value.
  *
  * @param file       the file of the object. An object of the web app has none.
  * @param address    the link of the name, or None when the object has no address
  * @param badges     the kind of the object, as small labels
  * @param detail     one quiet line: the date, and for a board also its count
  * @param detailTip  the full dates, for the pointer
  * @param picture    the preview. It is asked for only when the card is on the screen.
  * @param problem    the reason that the object does not open, or None
  * @param remove     the control that takes the object out of the library
  */
private final case class LibraryItem(
    name:      String,
    file:      Option[ShownFile],
    address:   Option[String],
    badges:    Seq[HtmlElement],
    detail:    Signal[String],
    detailTip: String,
    picture:   () => Signal[Option[Element]],
    problem:   Option[String],
    open:      () => Unit,
    remove:    HtmlElement
):
  def openIfPossible(): Unit = if problem.isEmpty then open()

  /** The quiet line with the file, or None when the name already says all. */
  def fileLine: Option[HtmlElement] = file.flatMap(FileText.line(_, name))

/** The colors of the format badge. The text comes from the format itself. A new
  * format gets the neutral color with no change here.
  */
private val badgeColorByFormat = Map[DiagramFormat, String](
  DiagramFormat.DOT      -> "badge-neutral",
  DiagramFormat.Mermaid  -> "badge-secondary",
  DiagramFormat.PlantUML -> "badge-accent"
)

private[library] def formatBadge(format: DiagramFormat): HtmlElement =
  val color = badgeColorByFormat.getOrElse(format, "badge-neutral")
  span(cls := s"badge badge-xs $color badge-outline shrink-0", format.toString)

/** A ghost badge that qualifies the format badge: the kind of a diagram, or the layout word of an example. */
private[library] def qualifierBadge(text: String): HtmlElement =
  span(cls := "badge badge-xs badge-ghost shrink-0", text)

/** The word for the kind of a diagram, or None when the kind says nothing new.
  *
  * Almost each DOT diagram is a `digraph`, so that word does not help a person to find a diagram. A `graph` has arrows
  * with no direction.
  */
private[library] def kindWord(info: DiagramCardInfo): Option[String] =
  (info.format, info.diagramKind) match
    case (DiagramFormat.DOT, Some("digraph")) => None
    case (DiagramFormat.DOT, Some("graph"))   => Some("undirected")
    case (_, kind)                            => kind

private[library] def diagramCard(
    graphviz:   Graphviz,
    router:     Router,
    darkColors: Signal[Boolean],
    info:       Option[DiagramCardInfo],
    diagram:    DiagramSummary,
    sort:       SortOption = SortOption.default,
    now:        Signal[Long] = Val(js.Date.now().toLong)
): Div =
  itemCard(diagramItem(graphviz, router, darkColors, info, diagram, sort, now), cls := "project-card")

private[library] def diagramRow(
    graphviz:   Graphviz,
    router:     Router,
    darkColors: Signal[Boolean],
    info:       Option[DiagramCardInfo],
    diagram:    DiagramSummary,
    sort:       SortOption = SortOption.default,
    now:        Signal[Long] = Val(js.Date.now().toLong)
): Div =
  itemRow(diagramItem(graphviz, router, darkColors, info, diagram, sort, now), cls := "project-row")

/** The date of the sort, as one line. The Title sort has no date, so it shows the last change. */
private def dateLine(sort: SortOption, created: Long, modified: Long, now: Signal[Long]): Signal[String] =
  sort match
    case SortOption.CreationDate => now.map(t => s"Created ${TimeText.since(created, t)}")
    case SortOption.LastModified | SortOption.Title => now.map(t => s"Modified ${TimeText.since(modified, t)}")

private def diagramItem(
    graphviz:   Graphviz,
    router:     Router,
    darkColors: Signal[Boolean],
    info:       Option[DiagramCardInfo],
    diagram:    DiagramSummary,
    sort:       SortOption,
    now:        Signal[Long]
): LibraryItem =
  val problem = info.flatMap(_.problem)
  LibraryItem(
    name = info.map(_.displayName).getOrElse(diagram.name),
    file = info.flatMap(_.file),
    address = Some(s"#/${diagram.id.value}"),
    badges = Seq(
      info.map(i => formatBadge(i.format)),
      info.flatMap(kindWord).map(qualifierBadge),
      problem.map(why => span(cls := "badge badge-xs badge-warning shrink-0", title := why, "missing"))
    ).flatten,
    detail = dateLine(sort, diagram.creationTime, diagram.lastModified, now),
    detailTip = s"Modified: ${TimeText.full(diagram.lastModified)}\nCreated: ${TimeText.full(diagram.creationTime)}",
    picture = () =>
      Telemetry.log("home.thumb.visible", "projectId" -> diagram.id.value, "name" -> diagram.name)
      diagramDrawing(graphviz, diagram.id, diagram.name).map(d => Some(previewDrawing(d, darkColors)))
    ,
    problem = problem,
    open = () => LibraryNavigation.open(router, diagram.id, message => Library.showNotice(Vector(message))),
    // On the desktop, the file stays, so the control says "Remove from library".
    remove = removeControl(LibraryNavigation.removeLabel, LibraryNavigation.removeQuestion)(Library.deleteDiagram(diagram.id))
  )

/** A board of the library. `drawingOf` gives the drawing of an item for the picture of the board. */
private[library] def boardItem(
    router:    Router,
    board:     BoardSummary,
    sort:      SortOption,
    now:       Signal[Long],
    drawingOf: DiagramId => Signal[BoardPreview.Drawing]
): LibraryItem =
  // The board follows its store, so that the card shows the count after a save.
  val content = Library.board(board.id)
  val count   = content.map(_.map(_.items.size match
    case 0 => "Empty"
    case 1 => "1 item"
    case n => s"$n items"
  ))
  // On the desktop, the time of the entry is not the time of the board file.
  val date = if Library.isDesktop then Val(None) else dateLine(sort, board.createdAt, board.lastModified, now).map(Some(_))
  LibraryItem(
    name = board.name,
    file = Library.fileOfBoard(board.id),
    address = None,
    badges = Nil,
    detail = count.combineWithFn(date)((c, d) => (c ++ d).mkString(" · ")),
    detailTip =
      if Library.isDesktop then ""
      else s"Modified: ${TimeText.full(board.lastModified)}\nCreated: ${TimeText.full(board.createdAt)}",
    picture = () =>
      content.flatMapSwitch: known =>
        known.fold(Val(None))(
          BoardPreview(_, item => Library.diagramOfBoard(board.id, item).fold(Val(None))(drawingOf(_).map(Some(_))))
        ).map(_.orElse(Some(i(cls := "bi bi-easel library-no-picture"))))
    ,
    problem = None,
    open = () => showBoard(router, Library.openBoard(board.id)),
    remove =
      if Library.isDesktop then
        removeControl("Remove from library", "Remove this board from the library? The board file stays where it is.")(
          Library.deleteBoard(board.id)
        )
      else
        removeControl("Delete board", "Delete this board? Its diagrams stay in the library.")(Library.deleteBoard(board.id))
  )

/** Go to the board of `result`. A failure goes to the notice of the home page. */
private[library] def showBoard(router: Router, result: Future[Either[String, Route]]): Unit =
  result.foreach:
    case Right(route)  => router.navigateTo(route)
    case Left(message) => Library.showNotice(Vector(message))

/** The control that removes an object, after a question. */
private def removeControl(label: String, question: String)(remove: => Unit): HtmlElement =
  IconButton(if Library.isDesktop then "bi-x-circle" else "bi-trash", label, TooltipPos.left, cls := "danger")(
    ConfirmDialog.ask(question, label)(remove)
  )

// ------------------------------------------------------------ the two looks

/** A card: a big preview, and under it the name, the badges, the file and one quiet line. */
private[library] def itemCard(item: LibraryItem, mods: Mods*): Div =
  div(
    cls := "library-card card",
    mods,
    figure(
      div(
        cls := "library-preview",
        item.problem match
          case Some(why) => Seq[Modifier[HtmlElement]](problemPlaceholder(why))
          case None      => Seq[Modifier[HtmlElement]](cls := "cursor-pointer", lazyPicture(item.picture), onClick --> (_ => item.open()))
      )
    ),
    div(
      cls := "card-body",
      div(
        cls := "library-card-head",
        // The title holds only the name, cut to two lines. The `title` attribute shows the full name on hover.
        h3(cls := "card-title", nameLink(item, cls := "line-clamp-2 break-words", dataAttr("card-title") := "")),
        // Quiet until a person reaches for it: many cards must not read as many red buttons.
        div(cls := "library-remove", item.remove)
      ),
      // The badges are in their own box, so a long name cannot push them out of the card.
      Option.when(item.badges.nonEmpty)(div(cls := "card-badges", item.badges)),
      item.fileLine.map(_.amend(cls := "library-file")),
      detailLine(item)
    )
  )

/** A row of the list: one line that a person can click at any point. The same information as the card. */
private[library] def itemRow(item: LibraryItem, mods: Mods*): Div =
  div(
    cls := "library-row",
    mods,
    onClick --> (_ => item.openIfPossible()),
    div(cls := "row-thumb", Option.when(item.problem.isEmpty)(lazyPicture(item.picture))),
    // The name is cut to one line. The `title` attribute shows the full name.
    div(cls := "library-row-name", nameLink(item, cls := "truncate"), item.fileLine.map(_.amend(cls := "library-file"))),
    div(cls := "card-badges", item.badges),
    detailLine(item),
    // A click on the row opens the object. Without this fence, a remove also opens it.
    div(cls := "library-remove", onClick.stopPropagation --> Observer.empty, item.remove)
  )

private def detailLine(item: LibraryItem): Div =
  div(cls := "library-detail", title := item.detailTip, child.text <-- item.detail)

/** The name of the object. It opens the object. A name with an address is a link, so that a middle click and "open in
  * new tab" work.
  *
  * A name that is the name of a file has the extension of the file after it, and the full path under the pointer. Such
  * an object can have no line for its file.
  */
private def nameLink(item: LibraryItem, mods: Mods*): HtmlElement =
  // The row also opens the object, so the click stops here.
  val open: Mods = onClick.preventDefault.stopPropagation --> (_ => item.openIfPossible())
  val extension  = item.file.flatMap(FileText.afterName(_, item.name))
  val tip        = item.file.filter(_ => extension.isDefined).fold(item.name)(_.path)
  item.address match
    case Some(address) => a(cls := "library-name", href := address, title := tip, item.name, extension, open, mods)
    case None          => button(cls := "library-name", typ := "button", title := tip, item.name, extension, open, mods)

/** A picture, from the time when its box is on the screen for the first time. */
private[graphexplorer] def lazyPicture(picture: () => Signal[Option[Element]]): Seq[Modifier[HtmlElement]] =
  val seen = Var(false)
  enableWhenFirstVisible(() => seen.set(true)) :+ (
    child.maybe <-- seen.signal.distinct.flatMapSwitch(if _ then picture() else Val(None))
  )

/** The place of the preview of a diagram whose file is missing or cannot be
  * read. It says why, and it does not open the diagram.
  */
private def problemPlaceholder(problem: String): Div =
  div(
    cls := "w-full h-full p-2 flex items-center justify-center text-center text-warning text-xs",
    i(cls := "bi bi-exclamation-triangle mr-1"),
    problem
  )

// ------------------------------------------------------------ the drawings

/** The drawing of a diagram of the library, as its view draws it: from its
  * source, and from the parts of its metadata and its layout that change the
  * drawing.
  */
private[graphexplorer] def diagramDrawing(graphviz: Graphviz, id: DiagramId, name: String): Signal[BoardPreview.Drawing] =
  Library.diagramSource(id)
    .combineWith(Library.diagramView(id))
    .distinct
    .flatMapSwitch: (str, view) =>
      Telemetry.log("home.thumb.start", "projectId" -> id.value, "name" -> name, "sourceChars" -> str.length)
      ThumbnailRenderer.processDotText(
        graphviz,
        DotText(str),
        view,
        telemetryContext = Seq("projectId" -> id.value, "name" -> name)
      )

/** The drawing of a built-in example. An example with a layout file draws with that layout, as the example opens. */
private[graphexplorer] def exampleDrawing(graphviz: Graphviz, name: String, example: ExampleSource): EventStream[BoardPreview.Drawing] =
  DotExamples
    .fetch(example)
    .flatMapSwitch: (str, layout) =>
      Telemetry.log("home.exampleThumb.start", "example" -> name, "path" -> example.path, "sourceChars" -> str.length)
      ThumbnailRenderer.processDotText(
        graphviz,
        DotText(str),
        ThumbnailView.of(DiagramMetadata(), layout),
        telemetryContext = Seq("example" -> name, "path" -> example.path)
      )

/** The drawing of a preview, which fills the box of the caller. Its colors
  * follow the theme and the setting `darkColors`, as on the canvas of the
  * editor.
  */
private[graphexplorer] def previewDrawing(drawing: ReactiveSvgElement[dom.svg.SVG], darkColors: Signal[Boolean]): Div =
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

/** Mount hooks that call `enable` the first time the element scrolls into view,
  * then disconnect. Falls back to eager when IntersectionObserver is absent.
  * Every thumbnail shell on this page mounts these, so the library only renders
  * previews the user actually scrolls to.
  */
private[library] def enableWhenFirstVisible(enable: () => Unit): Seq[Modifier[HtmlElement]] =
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
