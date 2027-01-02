package org.jpablo.graphexplorer.library

import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.models.DiagramId

/** What a person asks the Library tab to show.
  *
  * @param term the text of the search box
  * @param kind the kind chip, or None for all kinds
  */
private[library] final case class LibraryQuery(term: String, kind: Option[DiagramFormat], sort: SortOption)
    derives CanEqual:
  val words: String = term.trim

  /** True when the query can leave something out. */
  def filters: Boolean = words.nonEmpty || kind.isDefined

/** The cause of a Library tab with nothing in it. */
private[library] enum EmptyLibrary derives CanEqual:

  /** The library has no diagram and no board: the first start of the app. */
  case FirstStart

  /** The library has something, and the query leaves all of it out. One of the two values is always present. */
  case NothingFound(words: String, kind: Option[DiagramFormat])

/** What the Library tab shows.
  *
  * The invariants: the tab is never empty with no cause ([[Empty]] has the cause), and [[Shown]] has at least one
  * diagram or one board. [[LibraryContent.of]] is the only function that makes a value.
  */
private[library] enum LibraryContent:
  case Empty(cause: EmptyLibrary)
  case Shown(diagrams: List[DiagramSummary], boards: List[BoardSummary], filtered: Boolean)

  def emptyCause: Option[EmptyLibrary] = this match
    case Empty(cause) => Some(cause)
    case _: Shown     => None

  def shownDiagrams: List[DiagramSummary] = this match
    case Shown(diagrams, _, _) => diagrams
    case _: Empty              => Nil

  def shownBoards: List[BoardSummary] = this match
    case Shown(_, boards, _) => boards
    case _: Empty            => Nil

  /** The two sections of the tab. With no filter, a section with nothing in it shows how to start it. With a filter, it
    * goes away.
    */
  def hasDiagramSection: Boolean = this match
    case Shown(diagrams, _, filtered) => diagrams.nonEmpty || !filtered
    case _: Empty                     => false

  def hasBoardSection: Boolean = this match
    case Shown(_, boards, filtered) => boards.nonEmpty || !filtered
    case _: Empty                   => false

private[library] object LibraryContent:

  /** True for a library with no diagram and no board. */
  def isFirstStart(diagrams: List[DiagramSummary], boards: List[BoardSummary]): Boolean =
    diagrams.isEmpty && boards.isEmpty

  /** The diagrams and the boards that `query` keeps, in the order of its sort.
    *
    * The search and the Title sort use the name that the card shows. For a diagram that a person did not rename, that is
    * the title of the diagram. The stored name also still matches. The search also reads the path of the file as the
    * card shows it, for example `demo/orders.dot`. It does not read the full path, because each diagram has the same
    * first folders. A board has no kind, so a kind chip leaves the boards out.
    *
    * @param boardFiles the file of each board that has one
    */
  def of(
      diagrams:   List[DiagramSummary],
      boards:     List[BoardSummary],
      infos:      Map[DiagramId, DiagramCardInfo],
      query:      LibraryQuery,
      boardFiles: Map[String, ShownFile] = Map.empty
  ): LibraryContent =
    val words                        = query.words.toLowerCase
    def shownName(d: DiagramSummary) = infos.get(d.id).map(_.displayName).getOrElse(d.name)
    def finds(names: String, file: Option[ShownFile]): Boolean =
      names.toLowerCase.contains(words) || file.exists(f => slashes(f.text.toLowerCase).contains(slashes(words)))
    val kept = diagrams
      .filter(d => finds(s"${d.name} ${shownName(d)}", infos.get(d.id).flatMap(_.file)))
      .filter(d => query.kind.forall(k => infos.get(d.id).exists(_.format == k)))
    val sorted = query.sort match
      case SortOption.LastModified => kept.sortBy(-_.lastModified)
      case SortOption.Title        => kept.sortBy(shownName(_).toLowerCase)
      case SortOption.CreationDate => kept.sortBy(-_.creationTime)
    val keptBoards = if query.kind.isDefined then Nil else boards.filter(b => finds(b.name, boardFiles.get(b.id)))
    if isFirstStart(diagrams, boards) then Empty(EmptyLibrary.FirstStart)
    else if sorted.isEmpty && keptBoards.isEmpty then Empty(EmptyLibrary.NothingFound(query.words, query.kind))
    else Shown(sorted, keptBoards, query.filters)

  /** A path of Windows has a different separator, and a person can write each of the two. */
  private def slashes(text: String): String = text.replace('\\', '/')

/** The content of the tab, with the facts and the order that its cards show. */
private[library] final case class ShownLibrary(
    content: LibraryContent,
    infos:   Map[DiagramId, DiagramCardInfo],
    sort:    SortOption
)
