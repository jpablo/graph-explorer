package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.gxcore.model.{Board, DiagramLayout, DiagramMetadata}
import org.jpablo.graphexplorer.library.{DiagramCardInfo, FileText, Library, LibraryIndex, ShownFile, diagramDrawing, exampleDrawing, lazyPicture, previewDrawing}
import org.jpablo.graphexplorer.router.Route
import org.jpablo.graphexplorer.viewer.backends.DiagramLanguages
import org.jpablo.graphexplorer.viewer.backends.graphviz.{DotExamples, Graphviz}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.desktop.{DesktopClose, DesktopDocumentRegistry}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DocumentSessionId, ThumbnailRenderer, ThumbnailView, ViewTarget}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** A thing that a selector of diagrams can open: the grid of the title bar ([[DiagramSwitcher]]), or the quick switch.
  */
enum Place derives CanEqual:
  /** A diagram of the library. On the desktop, it is a file with an entry in the library. */
  case InLibrary(id: DiagramId)

  /** A file that is open in this window, and that the library does not have: `gx open` makes no entry. */
  case OpenFile(session: DocumentSessionId)

  /** A built-in example. */
  case Example(slug: String)

object Place:

  /** The place that a route shows now. None for the library page, for a board, and for a file that is not open. */
  def of(route: Route): Option[Place] =
    route match
      case Route.Diagram(id, _)        => Some(InLibrary(DiagramId(id)))
      case Route.Example(slug)         => Some(Example(slug))
      case Route.File(session)         => DocumentSessionId.parse(session).flatMap(ofSession)
      case Route.Home | Route.Board(_) => None

  /** The place that a view shows now. */
  def of(target: ViewTarget): Option[Place] =
    target match
      case ViewTarget.Diagram(id)      => Some(InLibrary(id))
      case ViewTarget.Example(slug, _) => Some(Example(slug))
      case ViewTarget.File(session)    => ofSession(session)

  private def ofSession(id: DocumentSessionId): Option[Place] = DesktopDocumentRegistry.get(id).flatMap(ofFile)

  /** The library knows a file by its path. A board is also a file, and it is not a diagram (ADR 0003). */
  def ofFile(open: DesktopDocumentRegistry.Session): Option[Place] =
    Option.unless(Board.isBoardPath(open.path)):
      Library.desktop.flatMap(_.idOfPath(open.path)).fold(OpenFile(open.id))(InLibrary(_))

/** One diagram of a selector, as its card shows it.
  *
  * @param isOpen  true for the diagram that the view shows
  * @param problem the reason that the diagram does not open, for example a file that is missing
  * @param unsaved true for a file with changes that are not on disk
  * @param file    the file of the diagram. An example and a diagram of the web app have none.
  */
final case class DiagramChoice(
    place:   Place,
    name:    String,
    isOpen:  Boolean,
    problem: Option[String] = None,
    unsaved: Boolean = false,
    file:    Option[ShownFile] = None
) derives CanEqual

/** All the diagrams that a person can go to.
  *
  * @param diagrams the diagrams of the person. The last change is the first one.
  * @param examples the built-in examples, in the order of the Examples page
  */
final case class DiagramChoices(diagrams: Vector[DiagramChoice], examples: Vector[DiagramChoice]) derives CanEqual

object DiagramChoices:

  /** The facts that the choices need. The function [[of]] is pure, so [[Known.signal]] reads them.
    *
    * @param cards     the names and the files of the diagrams, as the library page shows them
    * @param openFiles the open files that the library does not have, with their names and their files
    * @param unsaved   the files with changes that are not on disk
    */
  final case class Known(
      index:     LibraryIndex,
      cards:     Map[DiagramId, DiagramCardInfo],
      openFiles: Vector[(DocumentSessionId, DiagramCardInfo)] = Vector.empty,
      unsaved:   Set[Place] = Set.empty
  )

  object Known:

    def signal(languages: DiagramLanguages): Signal[Known] =
      // One signal for all the parts. On the desktop, `Library.index` makes a new signal for each call, and each one
      // builds the index again.
      val index = Library.index
      index.combineWithFn(cardsOf(languages, index), openFiles(languages, index), unsavedFiles(index))(Known(_, _, _, _))

    /** Each card costs a payload read and a title scan. Thus the map reads the cards again only when the SET of diagram
      * ids changes. It does not read them for each value of the library index, because each keystroke writes the index
      * again (a new lastModified).
      */
    private def cardsOf(languages: DiagramLanguages, index: Signal[LibraryIndex]): Signal[Map[DiagramId, DiagramCardInfo]] =
      index
        .map(_.diagrams.map(_.id))
        .distinct
        .map(_.flatMap(id => Library.diagramCardInfo(id, languages).map(id -> _)).toMap)

    private def openFiles(languages: DiagramLanguages, index: Signal[LibraryIndex]): Signal[Vector[(DocumentSessionId, DiagramCardInfo)]] =
      DesktopDocumentRegistry.allSignal
        .combineWithFn(index)((sessions, _) => openFilesOf(sessions.toVector, languages))
        .distinct

    /** The files of `sessions` that the library does not have, with their cards. */
    def openFilesOf(
        sessions:  Vector[DesktopDocumentRegistry.Session],
        languages: DiagramLanguages
    ): Vector[(DocumentSessionId, DiagramCardInfo)] =
      sessions.flatMap: open =>
        Place.ofFile(open).collect:
          case Place.OpenFile(id) => id -> DiagramCardInfo.ofFile(Library.shownFile(open.path), open.sourceText, languages)

    private def unsavedFiles(index: Signal[LibraryIndex]): Signal[Set[Place]] =
      DesktopDocumentRegistry.allSignal
        .combineWithFn(index)((_, _) => DesktopClose.unsaved.flatMap(Place.ofFile).toSet)
        .distinct

  /** @param open      the place that the view shows, if it shows one
    * @param openTitle the title of the view. It is newer than the name of the open diagram in the library.
    */
  def of(known: Known, open: Option[Place], openTitle: Option[String]): DiagramChoices =
    def choice(place: Place, name: String, card: Option[DiagramCardInfo] = None): DiagramChoice =
      val isOpen = open.contains(place)
      val shown  = if isOpen then openTitle.getOrElse(name) else name
      DiagramChoice(place, shown, isOpen, card.flatMap(_.problem), known.unsaved(place), card.flatMap(_.file))
    val stored = known.index.diagrams
      .sortBy(-_.lastModified)
      .map: diagram =>
        val card = known.cards.get(diagram.id)
        choice(Place.InLibrary(diagram.id), card.fold(diagram.name)(_.displayName), card)
    DiagramChoices(
      known.openFiles.map((session, card) => choice(Place.OpenFile(session), card.displayName, Some(card))) ++ stored,
      DotExamples.shownExamples.keys.toVector.map(name => choice(Place.Example(DotExamples.slugFor(name)), name))
    )

  /** The choices for `places`, in the same order. This reads only the names of these places: each one can cost a read of
    * a diagram, and the quick switch opens between two keys.
    */
  def forPlaces(places: Vector[Place], languages: DiagramLanguages, open: Option[Place]): Vector[DiagramChoice] =
    val ids   = places.collect { case Place.InLibrary(id) => id }
    val index = Library.indexNow()
    val known = Known(
      index = index.copy(diagrams = index.diagrams.filter(diagram => ids.contains(diagram.id))),
      cards = ids.flatMap(id => Library.diagramCardInfo(id, languages).map(id -> _)).toMap,
      openFiles = Known.openFilesOf(places.collect { case Place.OpenFile(id) => id }.flatMap(DesktopDocumentRegistry.get), languages),
      unsaved = DesktopClose.unsaved.flatMap(Place.ofFile).toSet
    )
    val all     = of(known, open, openTitle = None)
    val byPlace = (all.diagrams ++ all.examples).map(choice => choice.place -> choice).toMap
    places.flatMap(byPlace.get)

  /** The choices with the visited places first, and the last visit is the first one. The other choices keep their order. */
  def recentFirst(choices: Vector[DiagramChoice], visited: Vector[Place]): Vector[DiagramChoice] =
    val visitOf = visited.distinct.zipWithIndex.toMap
    choices.sortBy(choice => visitOf.getOrElse(choice.place, visited.size))

/** The previews of the cards of one opening of a selector.
  *
  * They use the same drawings and the same cache as the library page. The settings of the drawings do not change while a
  * selector is open.
  */
private[components] final class DiagramPictures(graphviz: Graphviz):

  private val settings   = Library.readViewerSettings()
  private val darkColors = Val(settings.diagramDarkColors)

  /** For the box around the cards: the setting for the sheet behind a Mermaid drawing. */
  val look: Mods = cls(MermaidBackend.noSheetClass) := !settings.mermaidSheet

  def of(choice: DiagramChoice): Signal[Option[HtmlElement]] =
    choice.place match
      case Place.InLibrary(id) => diagramDrawing(graphviz, id, choice.name).map(shown)
      case Place.Example(slug) =>
        DotExamples.bySlug.get(slug).fold(Val(None)): (name, example) =>
          exampleDrawing(graphviz, name, example)
            .map(shown)
            .recover: error =>
              dom.console.warn(s"The example ${example.path} does not load: ${error.getMessage}")
              Some(Some(noPicture))
            .startWith(None)
      case Place.OpenFile(session) =>
        DesktopDocumentRegistry.get(session).fold(Val(None)): open =>
          ThumbnailRenderer
            .processDotText(graphviz, DotText(open.sourceText), ThumbnailView.of(DiagramMetadata(), DiagramLayout.empty, Some(open.path)))
            .map(shown)

  private def shown(drawing: ReactiveSvgElement[dom.svg.SVG]): Option[HtmlElement] = Some(previewDrawing(drawing, darkColors))

/** The picture of a diagram that does not load. */
private def noPicture: HtmlElement = i(cls := "bi bi-exclamation-triangle", aria.hidden := true)

/** The point at the name of a file that has changes that are not on disk. A person can leave such a file with no
  * question, so the title and the cards show it.
  */
private[components] def UnsavedMark(unsaved: Signal[Boolean]): Modifier[HtmlElement] =
  child.maybe <-- unsaved.distinct.map:
    Option.when(_)(span(cls := "gx-unsaved-mark", role := "img", aria.label := "Not saved to disk", title := "Not saved to disk"))

/** A card of a selector: the preview, and under it the name and the file. The caller gives the role, the highlight and the events.
  *
  * @param choice the value of the card now. Its place does not change.
  */
private[components] def DiagramCard(first: DiagramChoice, choice: Signal[DiagramChoice], pictures: DiagramPictures)(mods: Mods*): Div =
  val fileParts = choice.map(c => (c.name, c.file)).distinct
  div(
    cls := "gx-card",
    title <-- choice.map(c => c.problem.getOrElse((c.name +: c.file.map(_.path).toList).mkString("\n"))),
    aria.current <-- choice.map(c => if c.isOpen then "true" else "false"),
    div(
      cls := "gx-card-picture",
      child <-- choice
        .map(_.problem.isDefined)
        .distinct
        .map:
          case true  => noPicture
          case false => div(cls := "gx-card-drawing", lazyPicture(() => pictures.of(first)))
    ),
    div(
      cls := "gx-card-name",
      child.maybe <-- choice.map(_.isOpen).distinct.map(Option.when(_)(i(cls := "bi bi-check2", aria.hidden := true))),
      span(
        cls := "gx-card-title",
        span(cls := "gx-menu-text", text <-- choice.map(_.name)),
        child.maybe <-- fileParts.map((name, file) => file.flatMap(FileText.afterName(_, name)))
      ),
      UnsavedMark(choice.map(_.unsaved))
    ),
    child.maybe <-- fileParts.map((name, file) => file.flatMap(FileText.line(_, name)).map(_.amend(cls := "gx-card-file"))),
    mods
  )
