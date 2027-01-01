package org.jpablo.graphexplorer.viewer.components.leftPanel

import org.jpablo.graphexplorer.viewer.extensions.*
import org.jpablo.graphexplorer.viewer.formats.dot.{LabelSummary, RecordTree}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements, VisibilityRules}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.HiddenElements
import org.scalajs.dom.KeyValue

/** A kind of element that the list can show alone. */
enum ElementKind(val title: String) derives CanEqual:
  case Nodes extends ElementKind("Nodes")
  case Arrows extends ElementKind("Arrows")
  case Groups extends ElementKind("Groups")

  /** The rank alignments. They have a list of their own (`LayoutAlignments`). */
  case Layout extends ElementKind("Rank alignments")

/** What the person asks the list for.
  *
  * @param kind       the one kind to list, or None for all the elements
  * @param text       the text of the filter
  * @param listHidden true to list the hidden elements also, with a dim row
  */
final case class ElementQuery(kind: Option[ElementKind], text: String, listHidden: Boolean) derives CanEqual:
  /** The text that a name must have, in small letters. An empty text matches each name. */
  val words: String = text.trim.toLowerCase

  /** True when the list leaves elements out because of the kind or the text. */
  def isNarrow: Boolean = kind.isDefined || words.nonEmpty

/** The identity of a row. */
enum RowKey derives CanEqual:
  case Section(kind: ElementKind)
  case Element(id: ElementId)

  /** A cell of a record or of a table. */
  case Cell(node: NodeId, path: RecordTree.Path)

/** The picture of a row. An arrow has no picture: its label has an arrow between the names of the nodes. */
enum RowPicture derives CanEqual:
  case NoPicture, Cell
  case Mark(mark: ElementMark)

/** A row of the list, with all that its view needs from the diagram. Two equal rows look the same.
  *
  * @param depth  0 for the title of a section, 1 for the rows below it, and one more for each group
  * @param isOpen None for a row that has no rows below it
  * @param tip    the text of the tooltip
  * @param tag    a dim text after the label
  * @param count  the number of elements in the section or in the group
  */
final case class ElementRow(
    key:     RowKey,
    depth:   Int,
    isOpen:  Option[Boolean],
    label:   String,
    tip:     String,
    picture: RowPicture,
    tag:     Option[String] = None,
    count:   Option[Int] = None
) derives CanEqual

/** A cell of a record or of a table, as the list shows it. */
final case class OutlineCell(path: RecordTree.Path, text: String, port: Option[String]) derives CanEqual

/** What a key does in the list. */
enum OutlineStep derives CanEqual:
  case GoTo(key: RowKey)
  case SetOpen(key: RowKey, isOpen: Boolean)

/** The elements of one diagram, as the list shows them. The functions are pure.
  *
  * @param graph   the graph of the source
  * @param drawn   the same graph with the look of its notation. The marks read it.
  * @param cellsOf the cells of a node. Empty for a node that is no record and no table.
  */
final class ElementOutline(graph: ViewerGraph, drawn: ViewerGraph, cellsOf: NodeId => Vector[OutlineCell]):
  import ElementOutline.*
  import ElementText.*
  import RowKey.*

  private val members = graph.membersInOrder

  private def isListedGroup(id: GroupId): Boolean =
    id != ViewerGraphElements.defaultRootId && !graph.isLayoutOnlyAlignment(id)

  /** The groups of the tree, each one before its members. */
  private lazy val groups: Vector[GroupId] =
    def below(parent: Option[GroupId]): Vector[GroupId] =
      members.getOrElse(parent, Vector.empty).flatMap:
        case id: GroupId if isListedGroup(id) => id +: below(Some(id))
        case _                                => Vector.empty
    below(None)

  /** The place of each node in the tree. The arrows have the order of their nodes. */
  private lazy val nodePlace: Map[NodeId, Int] =
    def below(parent: Option[GroupId]): Vector[NodeId] =
      members.getOrElse(parent, Vector.empty).flatMap:
        case id: GroupId if isListedGroup(id) => below(Some(id))
        case id: NodeId                       => Vector(id)
        case _                                => Vector.empty
    below(None).zipWithIndex.toMap

  private lazy val arrows: Vector[Arrow] =
    def place(id: NodeId) = nodePlace.getOrElse(id, Int.MaxValue)
    graph.arrows.values.toVector.sortBy(a => (place(a.source), place(a.target)))

  private lazy val nodeLabels: Map[NodeId, String] = graph.nodes.keys.map(id => id -> nodeLabel(graph, id)).toMap

  private lazy val nodeTexts: Map[NodeId, String] = graph.nodes.keys.map(id => id -> nodeSearchText(graph, id)).toMap

  private lazy val nodeMarks: Map[NodeId, ElementMark] =
    drawn.nodes.keys.map: id =>
      val mark = ElementMark.ofNode(drawn, id)
      // The table is the only thing that such a node draws.
      id -> (if mark.figure == MarkFigure.Text && cells.contains(id) then mark.copy(figure = MarkFigure.Table) else mark)
    .toMap

  private lazy val groupSizes: Map[GroupId, Int] = groups.map(id => id -> VisibilityRules.memberNodes(graph, id).size).toMap

  /** The labels of more than one node. The rows of these nodes also show the id. */
  private lazy val sharedLabels: Set[String] =
    nodeLabels.values.groupBy(identity).collect { case (label, uses) if uses.sizeIs > 1 => label }.toSet

  // A node with fewer than two cells has nothing to open. `shape=record` is often a default of the graph, so a node with
  // one line is a record with one cell, and the cell repeats the label of the node.
  private lazy val cells: Map[NodeId, Vector[OutlineCell]] =
    graph.nodes.keys.map(id => id -> cellsOf(id)).filter(_._2.sizeIs >= 2).toMap

  private def isListed(id: ElementId, query: ElementQuery, hidden: HiddenElements): Boolean =
    query.listHidden || (id notIn hidden)

  private def showsNode(query: ElementQuery, hidden: HiddenElements)(id: NodeId): Boolean =
    nodeMatches(graph, id, query.words) && isListed(id, query, hidden)

  private def showsArrow(query: ElementQuery, hidden: HiddenElements)(arrow: Arrow): Boolean =
    arrowMatches(graph, arrow, query.words) && isListed(arrow.id, query, hidden)

  /** A group is hidden when all its nodes are. */
  private def showsGroup(query: ElementQuery, hidden: HiddenElements)(id: GroupId): Boolean =
    groupMatches(graph, id, query.words) && (query.listHidden || VisibilityRules.groupVisible(graph, id, hidden))

  /** The elements that match the query. The footer, the titles of the sections, and the keys that select the matches read
    * this one definition.
    */
  def matches(query: ElementQuery, hidden: HiddenElements): ElementMatches =
    def of[A](kind: ElementKind)(ids: => Vector[A]): Vector[A] = if query.kind.forall(_ == kind) then ids else Vector.empty
    ElementMatches(
      nodes = of(ElementKind.Nodes)(graph.nodes.keys.toVector.filter(showsNode(query, hidden))),
      arrows = of(ElementKind.Arrows)(arrows.filter(showsArrow(query, hidden))),
      groups = of(ElementKind.Groups)(groups.filter(showsGroup(query, hidden)))
    )

  /** The rows that show, from top to bottom. */
  def rows(query: ElementQuery, hidden: HiddenElements, isOpen: RowKey => Boolean): Vector[ElementRow] =
    val found = matches(query, hidden)

    /** A section with no row does not show. */
    def section(kind: ElementKind, count: Int, rows: Vector[ElementRow]): Vector[ElementRow] =
      if rows.isEmpty then Vector.empty
      else
        val key = Section(kind)
        ElementRow(key, 0, Some(isOpen(key)), kind.title, kind.title, RowPicture.NoPicture, count = Some(count)) +:
          (if isOpen(key) then rows else Vector.empty)

    def nodeRows(id: NodeId, depth: Int): Vector[ElementRow] =
      val label = nodeLabels.getOrElse(id, id.value)
      val full  = nodeTexts.getOrElse(id, "")
      val key   = Element(id)
      val own   = cells.getOrElse(id, Vector.empty)
      val row = ElementRow(
        key,
        depth,
        isOpen = Option.when(own.nonEmpty)(isOpen(key)),
        label = label,
        // The label is a summary of a table, so the tooltip gives all its text. For a short label, it gives the id.
        tip = if full.nonEmpty && full != label then full else id.toString,
        picture = nodeMarks.get(id).fold(RowPicture.NoPicture)(RowPicture.Mark(_)),
        tag = Option.when(sharedLabels(label) && id.value != label)(s"#${id.value}")
      )
      val below =
        if !row.isOpen.contains(true) then Vector.empty
        else
          own.map: cell =>
            val text = if cell.text.nonEmpty then cell.text else "—"
            ElementRow(Cell(id, cell.path), depth + 1, None, text, cell.text, RowPicture.Cell, tag = cell.port.map(p => s"<$p>"))
      row +: below

    def groupRow(id: GroupId, depth: Int, open: Option[Boolean]): ElementRow =
      ElementRow(
        Element(id),
        depth,
        open,
        label = groupLabel(graph, id),
        tip = id.toString,
        picture = RowPicture.Mark(ElementMark.ofGroup(drawn, id)),
        count = groupSizes.get(id)
      )

    /** A group with no listed member shows when its own name matches and the group is not hidden. */
    def groupRows(id: GroupId, depth: Int): Vector[ElementRow] =
      val below = memberRows(Some(id), depth + 1)
      if below.nonEmpty then
        val open = isOpen(Element(id))
        groupRow(id, depth, Some(open)) +: (if open then below else Vector.empty)
      else if showsGroup(query, hidden)(id) then Vector(groupRow(id, depth, None))
      else Vector.empty

    def memberRows(parent: Option[GroupId], depth: Int): Vector[ElementRow] =
      members.getOrElse(parent, Vector.empty).flatMap:
        case id: GroupId if isListedGroup(id)             => groupRows(id, depth)
        case id: NodeId if showsNode(query, hidden)(id)   => nodeRows(id, depth)
        case _                                            => Vector.empty

    def arrowRow(arrow: Arrow): ElementRow =
      ElementRow(
        Element(arrow.id),
        1,
        None,
        label = arrowLabel(graph, arrow),
        tip = arrow.id.toString,
        picture = RowPicture.NoPicture,
        tag = Some(LabelSummary.short(arrow.label)).filter(_.nonEmpty)
      )

    val nodes  = if query.kind.forall(_ == ElementKind.Nodes) then memberRows(None, 1) else Vector.empty
    val inList = if query.kind.contains(ElementKind.Groups) then found.groups.map(groupRow(_, 1, None)) else Vector.empty
    section(ElementKind.Nodes, found.nodes.size, nodes)
      ++ section(ElementKind.Arrows, found.arrows.size, found.arrows.map(arrowRow))
      ++ section(ElementKind.Groups, found.groups.size, inList)

  /** The rows that must be open to show the row `key`. */
  def parentsOf(key: RowKey): Set[RowKey] =
    def groupsOf(id: GroupMemberId, seen: Set[RowKey]): Set[RowKey] =
      graph.membership(id) match
        // A cycle in the memberships stops the walk.
        case Some(parent) if !seen(Element(parent)) => groupsOf(parent, seen + Element(parent))
        case _                                      => seen
    key match
      case Section(_)           => Set.empty
      case Cell(node, _)        => parentsOf(Element(node)) + Element(node)
      case Element(id: NodeId)  => groupsOf(id, Set(Section(ElementKind.Nodes)))
      case Element(id: GroupId) => groupsOf(id, Set(Section(ElementKind.Nodes), Section(ElementKind.Groups)))
      case Element(_)           => Set(Section(ElementKind.Arrows))

  /** Each row of the tree that can close, without the sections. */
  lazy val branches: Set[RowKey] = (groups.map(Element(_)) ++ cells.keys.map(Element(_))).toSet

object ElementOutline:
  import ElementText.*

  /** `words` is in small letters (see [[ElementQuery.words]]). */
  def nodeMatches(graph: ViewerGraph, id: NodeId, words: String): Boolean =
    words.isEmpty || id.value.toLowerCase.contains(words) || nodeSearchText(graph, id).toLowerCase.contains(words)

  def groupMatches(graph: ViewerGraph, id: GroupId, words: String): Boolean =
    words.isEmpty || id.value.toLowerCase.contains(words) || groupLabel(graph, id).toLowerCase.contains(words)

  /** An arrow matches when its label or one of its two nodes does. The row of an arrow shows the names of the nodes. */
  def arrowMatches(graph: ViewerGraph, arrow: Arrow, words: String): Boolean =
    words.isEmpty
      || LabelSummary.full(arrow.label).toLowerCase.contains(words)
      || nodeMatches(graph, arrow.source, words)
      || nodeMatches(graph, arrow.target, words)

  /** What `key` (a `KeyboardEvent.key`) does in the list `rows` while the row `cursor` has the highlight. None when it
    * does nothing. The keys are those of a tree in ARIA: right opens a row or goes into it, and left closes it or goes to
    * its parent.
    */
  def step(key: String, rows: Vector[ElementRow], cursor: Option[RowKey]): Option[OutlineStep] =
    val now                                     = rows.indexWhere(row => cursor.contains(row.key))
    def goTo(index: Int)                        = rows.lift(index).filter(_ => index != now).map(row => OutlineStep.GoTo(row.key))
    def parent(index: Int)                      = rows.lastIndexWhere(_.depth < rows(index).depth, index)
    def set(row: ElementRow, isOpen: Boolean) = Some(OutlineStep.SetOpen(row.key, isOpen))
    (key, rows.lift(now)) match
      case (KeyValue.Home, _)                                                    => goTo(0)
      case (KeyValue.End, _)                                                     => goTo(rows.size - 1)
      case (KeyValue.ArrowDown | KeyValue.ArrowUp, None)                         => goTo(0)
      case (KeyValue.ArrowDown, _)                                               => goTo(now + 1)
      case (KeyValue.ArrowUp, _)                                                 => goTo(now - 1)
      case (KeyValue.ArrowRight, Some(row)) if row.isOpen.contains(false)        => set(row, isOpen = true)
      case (KeyValue.ArrowRight, Some(row)) if row.isOpen.contains(true)         => goTo(now + 1)
      case (KeyValue.ArrowLeft, Some(row)) if row.isOpen.contains(true)          => set(row, isOpen = false)
      case (KeyValue.ArrowLeft, Some(_))                                         => goTo(parent(now))
      case (KeyValue.Enter | " ", Some(row))                                     => row.isOpen.flatMap(open => set(row, !open))
      case _                                                                     => None

  /** The new scroll of the list that shows a row, or None when the row shows now. All values are pixels.
    *
    * A row near the edge moves to the edge, so the arrow keys scroll one row at a time. A row far away moves to the
    * middle, so the rows around it also show.
    *
    * @param scroll the scroll of now
    * @param view   the height of the list
    * @param top    the place of the row in the rows
    * @param height the height of the row. The title of a section has the same height, and it covers the first row.
    */
  def scrollTo(scroll: Double, view: Double, top: Double, height: Double): Option[Double] =
    val isAbove = top < scroll + height
    val isBelow = top + height > scroll + view
    // A list with no room, for example in a closed panel, has no good place for the row.
    if view < 2 * height || (!isAbove && !isBelow) then None
    else
      val edge = if isAbove then top - height else top + height - view
      val next = if (edge - scroll).abs <= 2 * height then edge else top - (view - height) / 2
      Some(next.max(0)).filter(_ != scroll)

/** The elements that match a query. */
final case class ElementMatches(nodes: Vector[NodeId], arrows: Vector[Arrow], groups: Vector[GroupId]) derives CanEqual:
  def ids: Set[ElementId] = (nodes ++ arrows.map(_.id) ++ groups).toSet
  def size: Int           = nodes.size + arrows.size + groups.size
