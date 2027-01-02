package org.jpablo.graphexplorer.viewer.components.leftPanel

import org.jpablo.graphexplorer.viewer.extensions.*
import org.jpablo.graphexplorer.viewer.formats.dot.{LabelSummary, RecordTree}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, VisibilityRules}
import org.jpablo.graphexplorer.viewer.inspector.FocusPath
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.{HiddenElements, SelectedCell, ViewerState}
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
  case Element(id: ElementId)

  /** An arrow below one of its two nodes. An arrow has a row below each of them, so the key has the node also. */
  case Connection(node: NodeId, arrow: ArrowId)

  /** A cell of a record or of a table. */
  case Cell(node: NodeId, path: RecordTree.Path)

  /** The element that the row stands for. None for a cell. */
  def element: Option[ElementId] =
    this match
      case Element(id)          => Some(id)
      case Connection(_, arrow) => Some(arrow)
      case Cell(_, _)           => None

/** What an arrow is for the node that it is below. */
enum ArrowSide derives CanEqual:

  /** The arrow leaves the node, or it comes to the node. */
  case Out, In

  /** The arrow goes from the node to the same node. */
  case Loop

  /** The graph is undirected, so the arrow is a line with no head. */
  case Line

/** The picture of a row. In the flat list of the arrows, a row has no picture: its label has an arrow between the names
  * of the nodes.
  */
enum RowPicture derives CanEqual:
  case NoPicture, Cell
  case Mark(mark: ElementMark)
  case Side(side: ArrowSide)

/** A row of the list, with all that its view needs from the diagram. Two equal rows look the same.
  *
  * @param depth   0 for a row at the top of the tree, and one more for each row above it in the tree
  * @param isOpen  None for a row that has no rows below it
  * @param tip     the text of the tooltip
  * @param tag     a dim text after the label
  * @param note    a dim text at the end of the row: the members of a group, the arrows of a node, or the group of a node
  * @param leadsTo the node at the other end of the arrow. Only the row of an arrow below a node has it.
  */
final case class ElementRow(
    key:     RowKey,
    depth:   Int,
    isOpen:  Option[Boolean],
    label:   String,
    tip:     String,
    picture: RowPicture,
    tag:     Option[String] = None,
    note:    Option[String] = None,
    leadsTo: Option[NodeId] = None
) derives CanEqual

/** An arrow as one of its nodes sees it.
  *
  * @param other the node at the other end
  */
final case class NodeConnection(arrow: Arrow, side: ArrowSide, other: NodeId) derives CanEqual

/** A cell of a record or of a table, as the list shows it. */
final case class OutlineCell(path: RecordTree.Path, text: String, port: Option[String]) derives CanEqual

/** A group that a node is in, with the name that the list shows. */
final case class NodeGroup(id: GroupId, label: String) derives CanEqual

/** A node with the values that a table compares. They are the values that the canvas draws.
  *
  * @param tag    the id, when a different node has the same label
  * @param text   all the text of the label. The label is a summary of it.
  * @param fill   the color that fills the node, or None for no fill
  * @param groups the groups of the node, from the outer one to the inner one
  * @param in     the arrows that come to the node. A loop is in `in` and in `out`.
  * @param arrows all the arrows of the node. A loop counts one time.
  */
final case class NodeFacts(
    id:     NodeId,
    label:  String,
    tag:    Option[String],
    text:   String,
    mark:   ElementMark,
    shape:  String,
    fill:   Option[String],
    groups: Vector[NodeGroup],
    in:     Int,
    out:    Int,
    arrows: Int
) derives CanEqual

/** What a key does in the list. */
enum OutlineStep derives CanEqual:
  case GoTo(key: RowKey)
  case SetOpen(key: RowKey, isOpen: Boolean)

  /** Go to the node at the other end of an arrow. Its row can be in a closed group. */
  case Follow(node: NodeId)

/** The elements of one diagram, as the list shows them. The functions are pure.
  *
  * @param graph   the graph of the source
  * @param drawn   the same graph with the look of its notation. The marks read it.
  * @param isDrawnByMermaid true when Mermaid draws the diagram. The shapes are then its figures, and the colors come
  *                         also from the CSS of the text, as in the inspector.
  * @param cellsOf the cells of a node. Empty for a node that is no record and no table.
  */
final class ElementOutline(graph: ViewerGraph, drawn: ViewerGraph, isDrawnByMermaid: Boolean, cellsOf: NodeId => Vector[OutlineCell]):
  import ElementOutline.*
  import ElementText.*
  import RowKey.*

  private val members = graph.membersInOrder

  private def isListedGroup(id: GroupId): Boolean =
    !graph.isLayoutOnlyAlignment(id)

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

  private def place(id: NodeId): Int = nodePlace.getOrElse(id, Int.MaxValue)

  private lazy val arrows: Vector[Arrow] =
    graph.arrows.values.toVector.sortBy(a => (place(a.source), place(a.target), a.seq, a.id.value))

  /** The arrows of each node: first the ones that leave it, then the ones that come to it. Each part has the order of the
    * nodes at the other end. An arrow is here below each of its two nodes, and a loop is here one time.
    */
  private lazy val connections: Map[NodeId, Vector[NodeConnection]] =
    def ofEnds(arrow: Arrow): Vector[(NodeId, NodeConnection)] =
      val (out, in) = if graph.tpe.isDirected then (ArrowSide.Out, ArrowSide.In) else (ArrowSide.Line, ArrowSide.Line)
      if arrow.source == arrow.target then Vector(arrow.source -> NodeConnection(arrow, ArrowSide.Loop, arrow.source))
      else
        Vector(
          arrow.source -> NodeConnection(arrow, out, arrow.target),
          arrow.target -> NodeConnection(arrow, in, arrow.source)
        )
    arrows
      .flatMap(ofEnds)
      .groupMap(_._1)(_._2)
      .view
      .mapValues(_.sortBy(c => (c.side == ArrowSide.In, place(c.other))))
      .toMap

  private def connectionsOf(id: NodeId, query: ElementQuery, hidden: HiddenElements): Vector[NodeConnection] =
    // The list of one kind has no arrows below its nodes.
    if query.kind.isDefined then Vector.empty
    else connections.getOrElse(id, Vector.empty).filter(c => isListed(c.arrow, query, hidden))

  private lazy val nodeLabels: Map[NodeId, String] = graph.nodes.keys.map(id => id -> nodeLabel(graph, id)).toMap

  private lazy val nodeTexts: Map[NodeId, String] = graph.nodes.keys.map(id => id -> nodeSearchText(graph, id)).toMap

  // One call for all the nodes, because each call reads the styles of the whole diagram.
  private lazy val mermaidValues: Map[NodeId, Attributes] =
    if !isDrawnByMermaid then Map.empty
    else
      // `rowValues` gives the values in the order of the set.
      val ids: Set[NodeId] = drawn.nodes.keys.toSet
      ids.toSeq.zip(drawn.rowValues(ElementIds(ids))).toMap

  private lazy val nodeMarks: Map[NodeId, ElementMark] =
    drawn.nodes.keys.map: id =>
      val mark = ElementMark.ofNode(drawn, id, mermaidValues.get(id))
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

  private def isListed(arrow: Arrow, query: ElementQuery, hidden: HiddenElements): Boolean =
    query.listHidden || VisibilityRules.arrowVisible(arrow, hidden)

  private def isListed(id: NodeId, query: ElementQuery, hidden: HiddenElements): Boolean =
    query.listHidden || (id notIn hidden)

  private def showsNode(query: ElementQuery, hidden: HiddenElements)(id: NodeId): Boolean =
    nodeMatches(graph, id, query.words) && isListed(id, query, hidden)

  /** In the tree, the row of an arrow shows only its label and one node, and that node has a row of its own. Thus the
    * filter reads only the label there. The flat list of the arrows shows the names of the two nodes.
    */
  private def showsArrow(query: ElementQuery, hidden: HiddenElements)(arrow: Arrow): Boolean =
    val isMatch = if query.kind.isEmpty then arrowTextMatches(arrow, query.words) else arrowMatches(graph, arrow, query.words)
    isMatch && isListed(arrow, query, hidden)

  /** The arrows below a node. A node that matches shows all its arrows. A different node is in the list only for the arrows
    * that match, so it shows only them.
    */
  private def arrowsBelow(id: NodeId, query: ElementQuery, hidden: HiddenElements): Vector[NodeConnection] =
    val own = connectionsOf(id, query, hidden)
    if nodeMatches(graph, id, query.words) then own else own.filter(c => arrowTextMatches(c.arrow, query.words))

  /** True when the tree has a row for the node. */
  def lists(id: NodeId, query: ElementQuery, hidden: HiddenElements): Boolean =
    isListed(id, query, hidden) && (nodeMatches(graph, id, query.words) || arrowsBelow(id, query, hidden).nonEmpty)

  /** True when a row starts open. A group does. A node starts closed, because its arrows are also below the other nodes.
    * While the filter has a text, a node starts open when the text is in a cell or in the label of an arrow.
    */
  private def startsOpen(key: RowKey, query: ElementQuery, hidden: HiddenElements): Boolean =
    key match
      case Element(id: NodeId) =>
        query.words.nonEmpty && (
          cells.getOrElse(id, Vector.empty).exists(_.text.toLowerCase.contains(query.words))
            || connectionsOf(id, query, hidden).exists(c => arrowTextMatches(c.arrow, query.words))
        )
      case _ => true

  /** The arrows of a node on one side. A loop is on the two sides. */
  private def count(connections: Vector[NodeConnection], side: ArrowSide): Int =
    connections.count(c => c.side == side || c.side == ArrowSide.Loop)

  /** The number of arrows of a node, for example "2 in, 1 out". A loop is in both numbers. None for a node with no arrow. */
  private def degree(connections: Vector[NodeConnection]): Option[String] =
    Option.when(connections.nonEmpty):
      if graph.tpe.isDirected then s"${count(connections, ArrowSide.In)} in, ${count(connections, ArrowSide.Out)} out"
      else if connections.sizeIs == 1 then "1 arrow"
      else s"${connections.size} arrows"

  /** A group is hidden when all its nodes are. */
  private def showsGroup(query: ElementQuery, hidden: HiddenElements)(id: GroupId): Boolean =
    groupMatches(graph, id, query.words) && (query.listHidden || VisibilityRules.groupVisible(graph, id, hidden))

  /** The elements that match the query. The footer and the keys that select the matches read this one definition. */
  def matches(query: ElementQuery, hidden: HiddenElements): ElementMatches =
    def of[A](kind: ElementKind)(ids: => Vector[A]): Vector[A] = if query.kind.forall(_ == kind) then ids else Vector.empty
    ElementMatches(
      nodes = of(ElementKind.Nodes)(graph.nodes.keys.toVector.filter(showsNode(query, hidden))),
      arrows = of(ElementKind.Arrows)(arrows.filter(showsArrow(query, hidden))),
      groups = of(ElementKind.Groups)(groups.filter(showsGroup(query, hidden)))
    )

  /** The rows that show, from top to bottom.
    *
    * @param chosen the rows that the person opened (true) or closed (false). Each other row is as it starts.
    */
  def rows(query: ElementQuery, hidden: HiddenElements, chosen: Map[RowKey, Boolean]): Vector[ElementRow] =
    def isOpen(key: RowKey): Boolean = chosen.getOrElse(key, startsOpen(key, query, hidden))

    def nodeRows(id: NodeId, depth: Int): Vector[ElementRow] =
      val label  = nodeLabels.getOrElse(id, id.value)
      val full   = nodeTexts.getOrElse(id, "")
      val key    = Element(id)
      val own    = cells.getOrElse(id, Vector.empty)
      val arrows = arrowsBelow(id, query, hidden)
      val row = ElementRow(
        key,
        depth,
        isOpen = Option.when(own.nonEmpty || arrows.nonEmpty)(isOpen(key)),
        label = label,
        // The label is a summary of a table, so the tooltip gives all its text. For a short label, it gives the id.
        tip = if full.nonEmpty && full != label then full else id.toString,
        picture = nodeMarks.get(id).fold(RowPicture.NoPicture)(RowPicture.Mark(_)),
        tag = idTag(id),
        note = degree(connectionsOf(id, query, hidden))
      )
      if row.isOpen.contains(true) then (row +: own.map(cellRow(id, _, depth + 1))) ++ arrows.map(connectionRow(id, _, depth + 1))
      else Vector(row)

    def groupRow(id: GroupId, depth: Int, open: Option[Boolean]): ElementRow =
      ElementRow(
        Element(id),
        depth,
        open,
        label = groupLabel(graph, id),
        tip = id.toString,
        picture = RowPicture.Mark(ElementMark.ofGroup(drawn, id)),
        note = groupSizes.get(id).map(_.toString)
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
        case id: GroupId if isListedGroup(id)       => groupRows(id, depth)
        case id: NodeId if lists(id, query, hidden) => nodeRows(id, depth)
        case _                                      => Vector.empty

    query.kind match
      case None | Some(ElementKind.Nodes) => memberRows(None, 0)
      case Some(ElementKind.Arrows)       => matches(query, hidden).arrows.map(arrowRow)
      case Some(ElementKind.Groups)       => matches(query, hidden).groups.map(groupRow(_, 0, None))
      case Some(ElementKind.Layout)       => Vector.empty

  /** The id of a node that has the same label as a different node. */
  private def idTag(id: NodeId): Option[String] =
    nodeLabels.get(id).filter(label => sharedLabels(label) && id.value != label).map(_ => s"#${id.value}")

  private def arrowTag(arrow: Arrow): Option[String] = Some(LabelSummary.short(arrow.label)).filter(_.nonEmpty)

  private def cellRow(node: NodeId, cell: OutlineCell, depth: Int): ElementRow =
    val text = if cell.text.nonEmpty then cell.text else "—"
    ElementRow(Cell(node, cell.path), depth, None, text, cell.text, RowPicture.Cell, tag = cell.port.map(p => s"<$p>"))

  private def arrowRow(arrow: Arrow): ElementRow =
    ElementRow(Element(arrow.id), 0, None, arrowLabel(graph, arrow), arrow.id.toString, RowPicture.NoPicture, tag = arrowTag(arrow))

  /** The row of an arrow below `node`. It has the name of the node at the other end, and its group when that is a different
    * group.
    */
  private def connectionRow(node: NodeId, connection: NodeConnection, depth: Int): ElementRow =
    val NodeConnection(arrow, side, other) = connection
    def groupOf(id: NodeId)                = graph.membership(id).filter(isListedGroup)
    ElementRow(
      Connection(node, arrow.id),
      depth,
      None,
      label = nodeLabels.getOrElse(other, other.value),
      // Two nodes can have the same name, so the tooltip gives the ids.
      tip = FocusPath.idText(graph, arrow.id),
      picture = RowPicture.Side(side),
      tag = Some((idTag(other) ++ arrowTag(arrow)).mkString("  ")).filter(_.nonEmpty),
      note = groupOf(other).filter(group => !groupOf(node).contains(group)).map(groupLabel(graph, _)),
      leadsTo = Option.when(other != node)(other)
    )

  /** The rows that must be open to show the row `key`. */
  def parentsOf(key: RowKey): Set[RowKey] =
    def groupsOf(id: GroupMemberId, seen: Set[RowKey]): Set[RowKey] =
      graph.membership(id) match
        // A cycle in the memberships stops the walk.
        case Some(parent) if !seen(Element(parent)) => groupsOf(parent, seen + Element(parent))
        case _                                      => seen
    key match
      case Cell(node, _)        => parentsOf(Element(node)) + Element(node)
      case Connection(node, _)  => parentsOf(Element(node)) + Element(node)
      case Element(id: NodeId)  => groupsOf(id, Set.empty)
      case Element(id: GroupId) => groupsOf(id, Set.empty)
      case Element(_)           => Set.empty

  /** The row that stands for an element of the canvas, or None when the list of the query has no such rows.
    *
    * In the tree, an arrow has two rows. The row with the highlight of the keys wins, so the list does not jump away from
    * the row that the person selected. Then a row that shows wins, and then the row below the source.
    */
  def rowOf(id: ElementId, query: ElementQuery, cursor: Option[RowKey], rows: Vector[ElementRow]): Option[RowKey] =
    (id, query.kind) match
      case (arrowId: ArrowId, None) =>
        graph.arrows.get(arrowId).map: arrow =>
          val own    = Vector(Connection(arrow.source, arrowId), Connection(arrow.target, arrowId))
          val source = own.head
          own.find(cursor.contains).orElse(own.find(key => rows.exists(_.key == key))).getOrElse(source)
      case (_: ArrowId, Some(kind)) => Option.when(kind == ElementKind.Arrows)(Element(id))
      case _                        => Some(Element(id))

  /** The groups around a node, from the outer one to the inner one. */
  private def groupsOf(id: NodeId): Vector[NodeGroup] =
    def around(group: GroupId, inner: Vector[GroupId]): Vector[GroupId] =
      // A cycle in the memberships stops the walk.
      if inner.contains(group) then inner
      else graph.membership(group).fold(group +: inner)(around(_, group +: inner))
    graph.membership(id).fold(Vector.empty)(around(_, Vector.empty)).filter(isListedGroup).map(g => NodeGroup(g, groupLabel(graph, g)))

  /** The nodes of the diagram for a table, in the order of the source. */
  lazy val nodeFacts: Vector[NodeFacts] =
    graph.nodes.keys.toVector.map: id =>
      val own  = connections.getOrElse(id, Vector.empty)
      val mark = nodeMarks.getOrElse(id, ElementMark.ofNode(drawn, id, mermaidValues.get(id)))
      NodeFacts(
        id = id,
        label = nodeLabels.getOrElse(id, id.value),
        tag = idTag(id),
        text = nodeTexts.getOrElse(id, ""),
        mark = mark,
        shape = nodeShape(drawn, id, isDrawnByMermaid),
        fill = mark.fill,
        groups = groupsOf(id),
        in = count(own, ArrowSide.In),
        out = count(own, ArrowSide.Out),
        arrows = own.size
      )

  /** The groups, and the nodes with rows below them. They can open and close. */
  lazy val groupRows: Set[RowKey] = groups.map(Element(_)).toSet
  lazy val nodeRows: Set[RowKey]  = (cells.keySet ++ connections.keySet).map(Element(_))

object ElementOutline:
  import ElementText.*

  /** The cells of a node on the canvas, when it is a record or a table. */
  def cellsOf(state: ViewerState, id: NodeId): Vector[OutlineCell] =
    state.recordCells
      .cellBoxes(id)
      .map(box => OutlineCell(box.path, state.recordCells.cellRowText(SelectedCell(id, box.path)), box.port))
      .toVector

  /** `words` is in small letters (see [[ElementQuery.words]]). */
  def nodeMatches(graph: ViewerGraph, id: NodeId, words: String): Boolean =
    words.isEmpty || id.value.toLowerCase.contains(words) || nodeSearchText(graph, id).toLowerCase.contains(words)

  def groupMatches(graph: ViewerGraph, id: GroupId, words: String): Boolean =
    words.isEmpty || id.value.toLowerCase.contains(words) || groupLabel(graph, id).toLowerCase.contains(words)

  /** True when the label of the arrow has the words. */
  def arrowTextMatches(arrow: Arrow, words: String): Boolean =
    words.isEmpty || LabelSummary.full(arrow.label).toLowerCase.contains(words)

  /** An arrow of the flat list matches when its label or one of its two nodes does. */
  def arrowMatches(graph: ViewerGraph, arrow: Arrow, words: String): Boolean =
    arrowTextMatches(arrow, words)
      || nodeMatches(graph, arrow.source, words)
      || nodeMatches(graph, arrow.target, words)

  /** What `key` (a `KeyboardEvent.key`) does in the list `rows` while the row `cursor` has the highlight. None when it
    * does nothing. The keys are those of a tree in ARIA: right opens a row or goes into it, and left closes it or goes to
    * its parent. On an arrow, right and Enter go to the node at its other end.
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
      case (KeyValue.ArrowRight, Some(row))                                      => row.leadsTo.map(OutlineStep.Follow(_))
      case (KeyValue.ArrowLeft, Some(row)) if row.isOpen.contains(true)          => set(row, isOpen = false)
      case (KeyValue.ArrowLeft, Some(_))                                         => goTo(parent(now))
      case (KeyValue.Enter | " ", Some(row)) =>
        row.isOpen.map(open => OutlineStep.SetOpen(row.key, !open)).orElse(row.leadsTo.map(OutlineStep.Follow(_)))
      case _                                                                     => None

  /** The new scroll of the list that shows a row, or None when the row shows now. All values are pixels.
    *
    * A row near the edge moves to the edge, so the arrow keys scroll one row at a time. A row far away moves to the
    * middle, so the rows around it also show.
    *
    * @param scroll the scroll of now
    * @param view   the height of the list
    * @param top    the place of the row in the rows
    * @param height the height of the row
    */
  def scrollTo(scroll: Double, view: Double, top: Double, height: Double): Option[Double] =
    val isAbove = top < scroll
    val isBelow = top + height > scroll + view
    // A list with no room, for example in a closed panel, has no good place for the row.
    if view < 2 * height || (!isAbove && !isBelow) then None
    else
      val edge = if isAbove then top else top + height - view
      val next = if (edge - scroll).abs <= 2 * height then edge else top - (view - height) / 2
      Some(next.max(0)).filter(_ != scroll)

  /** The indexes of the rows near the view: the rows that show, and the rows of one view above them and of one view below
    * them. All the rows have the same height. All values are pixels, but not `count`.
    *
    * @param scroll the scroll of now
    * @param view   the height of the list
    * @param height the height of all the rows
    * @param count  the number of the rows
    */
  def nearRows(scroll: Double, view: Double, height: Double, count: Int): Range =
    if view <= 0 || height <= 0 || count <= 0 then 0 until 0
    else
      val row = height / count
      ((scroll - view) / row).floor.toInt.max(0) until ((scroll + 2 * view) / row).ceil.toInt.min(count)

/** The widths of the list and its scroll to the side, in pixels.
  *
  * @param rows the width of the rows. All the rows have the width of the widest one.
  * @param view the visible width of the list, with no scrollbar
  * @param left the scroll to the side (`scrollLeft`)
  */
final case class SideScroll(rows: Double, view: Double, left: Double) derives CanEqual:

  /** The distance from the end of each row to the visible edge of the list. None when no row is wider than the list. */
  def shift: Option[Double] =
    val room = rows - view
    // The browser can round one of the two widths, so a small difference is no room.
    Option.when(room > 0.5):
      // WebKit can scroll past an edge for a moment. With no limit, the shift then puts the end out of its row, and the
      // list becomes wider.
      (room - left).max(0).min(room)

/** The elements that match a query. */
final case class ElementMatches(nodes: Vector[NodeId], arrows: Vector[Arrow], groups: Vector[GroupId]) derives CanEqual:
  def ids: Set[ElementId] = (nodes ++ arrows.map(_.id) ++ groups).toSet
  def size: Int           = nodes.size + arrows.size + groups.size

  /** For example "10 nodes, 13 arrows". */
  def summary: String =
    def count(n: Int, noun: String) = if n == 1 then s"1 $noun" else s"$n ${noun}s"
    s"${count(nodes.size, "node")}, ${count(arrows.size, "arrow")}"
