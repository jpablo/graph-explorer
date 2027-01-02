package org.jpablo.graphexplorer.viewer.components

import org.jpablo.graphexplorer.library.ShownFile
import org.jpablo.graphexplorer.viewer.components.leftPanel.ElementText
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, VisibilityRules}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.settings.CommandContext
import org.jpablo.graphexplorer.viewer.state.HiddenElements

/** One result of the command window. The value only names the thing. The window runs it. */
enum SearchResult derives CanEqual:
  /** @param section the section of the command, or None when the title above the row already says it */
  case OfCommand(command: Command[Any], section: Option[String])
  case OfElement(element: SearchableElement, isHidden: Boolean)
  case OfDiagram(diagram: SearchableDiagram)

/** Some results with a title.
  *
  * @param total the number of all results of this kind. It can be more than the results that show.
  */
final case class ResultGroup(title: String, results: List[SearchResult], total: Int) derives CanEqual

/** An element of the diagram, as the search sees it.
  *
  * @param label the text of its row
  * @param more  more text that the search reads: the id, and the full text of a long label
  * @param color the fill color, if the element has one
  */
final case class SearchableElement(id: ElementId, label: String, more: String, color: Option[String]) derives CanEqual

/** A diagram of the library, as the search sees it. A diagram of the web app has no file. */
final case class SearchableDiagram(id: DiagramId, name: String, file: Option[ShownFile] = None) derives CanEqual

/** The elements of one diagram. The list is made at the first search, because a large diagram has many labels. */
final class ElementIndex(graph: ViewerGraph):

  /** The nodes, then the groups, then the arrows. Results with the same rank keep this order. */
  lazy val elements: List[SearchableElement] =
    import ElementText.*
    val nodes = graph.nodeIds.toList.map: id =>
      SearchableElement(id, nodeLabel(graph, id), s"${id.value} ${nodeSearchText(graph, id)}", nodeFill(graph, id))
    val groups = realGroupIds(graph).toList.map: id =>
      SearchableElement(id, groupLabel(graph, id), id.value, groupFill(graph, id))
    val arrows = graph.arrows.values.toList.map: arrow =>
      SearchableElement(arrow.id, arrowLabel(graph, arrow), arrow.label.toString, None)
    nodes ++ groups ++ arrows

  def isHidden(id: ElementId, hidden: HiddenElements): Boolean =
    id match
      case group: GroupId => !VisibilityRules.groupVisible(graph, group, hidden)
      case other          => hidden.contains(other)

/** What the command window shows for a search term. The functions are pure. */
object SearchResults:

  /** The largest number of elements, and of diagrams, in the results. */
  val shownElements = 7
  val shownDiagrams = 5

  /** How well a text matches the words of a search, or None for no match. A smaller number is a better match.
    *
    * @param text the text that the row shows
    * @param more more text that belongs to the row, for example its section
    */
  def rank(words: List[String], text: String, more: String): Option[Int] =
    val shown  = text.toLowerCase
    val starts = shown.map(c => if c.isLetterOrDigit then c else ' ').split(' ').toList
    if words.isEmpty then None
    else if shown.startsWith(words.mkString(" ")) then Some(0)
    else if words.forall(word => starts.exists(_.startsWith(word))) then Some(1)
    else if words.forall(shown.contains) then Some(2)
    else if words.forall(word => shown.contains(word) || more.toLowerCase.contains(word)) then Some(3)
    else None

  def words(term: String): List[String] = term.trim.toLowerCase.split("\\s+").toList.filter(_.nonEmpty)

  /** The items that match, and the best match is the first one. Items with the same rank keep their order. */
  private[components] def best[A](words: List[String], items: List[A])(text: A => String, more: A => String): List[A] =
    items.flatMap(item => rank(words, text(item), more(item)).map(_ -> item)).sortBy(_._1).map(_._2)

  /** The commands that apply now, with their sections. Some commands are in two sections, for example New node. The
    * window shows such a command one time, in its first section.
    */
  def offeredCommands(commands: Commands, selection: ElementIds, context: CommandContext): List[(String, List[Command[Any]])] =
    commands.byHeader.toList
      .foldLeft((List.empty[(String, List[Command[Any]])], Set.empty[String])):
        case ((sections, seen), (title, cmds)) =>
          val fresh = cmds.filter(cmd => !seen(cmd.shortLabel) && cmd.offered(selection, context))
          ((title -> fresh) :: sections, seen ++ fresh.map(_.shortLabel))
      ._1
      .reverse
      .filter(_._2.nonEmpty)

  /** The results for `term`. With no term, the results are the commands in their sections. With a term, they are the
    * commands, the elements of the diagram and the diagrams that match.
    *
    * @param diagrams the diagrams of the library. The function reads them only for a term.
    */
  def of(
      term:     String,
      commands: List[(String, List[Command[Any]])],
      elements: ElementIndex,
      hidden:   HiddenElements,
      diagrams: => List[SearchableDiagram]
  ): List[ResultGroup] =
    val searched = words(term)
    if searched.isEmpty then
      commands.map((title, cmds) => ResultGroup(title, cmds.map(SearchResult.OfCommand(_, None)), cmds.size))
    else
      val foundCommands =
        best(searched, commands.flatMap((title, cmds) => cmds.map(title -> _)))(
          _._2.shortLabel,
          (title, cmd) => s"$title ${cmd.description.getOrElse("")}"
        )
      val foundElements = best(searched, elements.elements)(_.label, _.more)
      // A row shows the file of its diagram, so a word can also be a part of the path.
      val foundDiagrams = best(searched, diagrams)(_.name, _.file.fold("")(_.text))
      List(
        ResultGroup(
          "Commands",
          foundCommands.map((title, cmd) => SearchResult.OfCommand(cmd, Some(title))),
          foundCommands.size
        ),
        ResultGroup(
          "Elements",
          foundElements.take(shownElements).map(e => SearchResult.OfElement(e, elements.isHidden(e.id, hidden))),
          foundElements.size
        ),
        ResultGroup("Diagrams", foundDiagrams.take(shownDiagrams).map(SearchResult.OfDiagram(_)), foundDiagrams.size)
      ).filter(_.results.nonEmpty)
