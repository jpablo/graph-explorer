package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}

import scala.annotation.tailrec
import scala.collection.immutable.TreeSet
import scala.collection.mutable

/** The parts of the DOT text of one group, in the order of the text.
  *
  * @param groups
  *   the child groups
  * @param nodes
  *   the nodes that the group owns. The text can write some of them before a child group.
  * @param otherMentions
  *   the nodes that the text names after these: the ends of the arrows, then the references of a rank subgraph
  */
private[graph] case class GroupBody(groups: List[GroupId], nodes: List[NodeId], otherMentions: List[NodeId])

/** The nodes that the DOT text must name before each group, so that the text keeps the order of the source.
  *
  * Graphviz makes a node at its first mention, and the order of the nodes is an input of the layout. The text of a group
  * names nodes: its own nodes, the ends of its arrows, and the references of a rank subgraph. When a node comes before
  * these nodes in the source, the text must name it before the group.
  *
  * For a group, let the free nodes be the nodes that no earlier text names, in the order of the source. The function
  * takes the longest run of free nodes that ends at the last node of the group and that the group names in their order.
  * Each free node before this run goes before the group. When the group names the first free nodes in their order, no
  * node goes before it.
  *
  * A scope writes the statements of its own nodes at that place. The root also gives the nodes that a group owns: only
  * the root can name them with no change of the group of a node. A moved node can have no such name (see
  * `needsMentionInGroup`). Then its place in the order changes.
  *
  * @param sourceOrder
  *   the nodes with a place in the source (`_gvid`), in that order. The function never moves another node.
  * @param topLevel
  *   the groups at the root, in the order of the text. The function ignores a group that an earlier group holds.
  * @param rootNodes
  *   the nodes that no group owns
  * @param needsMentionInGroup
  *   true for a moved node when its first mention must be in its new group: a `node [...]` statement of that group reaches
  *   it (ADR 0007, rule G2)
  * @param body
  *   the parts of each group
  * @return
  *   for each group that needs nodes before it, these nodes in the order of the source. For a child of a group, they are
  *   own nodes of the parent.
  */
private[graph] def nodesBeforeGroups(
    sourceOrder:         Vector[NodeId],
    topLevel:            List[GroupId],
    rootNodes:           List[NodeId],
    needsMentionInGroup: NodeId => Boolean,
    body:                GroupId => GroupBody
): Map[GroupId, List[NodeId]] =
  // A node is its index in `sourceOrder` here.
  val index   = sourceOrder.zipWithIndex.toMap
  val before  = mutable.Map[GroupId, List[NodeId]]()
  val visited = mutable.Set[GroupId]()
  var free    = TreeSet.from(sourceOrder.indices)

  // The nodes of `ids` that no earlier text names, in the order of `ids`.
  def firstMentions(ids: List[NodeId]): Vector[Int] =
    val first = ids.iterator.flatMap(index.get).filter(free).toVector.distinct
    free --= first
    first

  // The first node of the run (see above). Each free node before it goes before the group.
  def runStart(mentions: Vector[Int], freeBefore: TreeSet[Int]): Int =
    val position = mentions.zipWithIndex.toMap
    @tailrec def start(i: Int): Int = freeBefore.maxBefore(i) match
      case Some(previous) if position.get(previous).exists(_ < position(i)) => start(previous)
      case _                                                               => i
    mentions.maxOption.fold(0)(start)

  // The first mentions of the groups of a scope and of the nodes that go before each group, in the order of the text.
  def mentionsOfGroups(groups: List[GroupId], ownNodes: List[NodeId], isRoot: Boolean): Vector[Int] =
    var pending  = ownNodes.flatMap(index.get).sorted
    val mentions = Vector.newBuilder[Int]
    groups.foreach: groupId =>
      if !visited(groupId) then
        val freeBefore   = free
        val inGroup      = mentionsOf(groupId)
        val start        = runStart(inGroup, freeBefore)
        val (own, later) = pending.span(_ < start)
        def nameable     = freeBefore.rangeUntil(start).filterNot(i => needsMentionInGroup(sourceOrder(i)))
        val needed       = if isRoot then (own ++ nameable).distinct.sorted else own
        val first        = needed.filter(freeBefore)
        pending = later
        free --= first
        if needed.nonEmpty then before(groupId) = needed.map(sourceOrder)
        mentions ++= first
        mentions ++= inGroup.filterNot(first.toSet)
    mentions.result()

  // The first mentions of a group, in the order of its text. The `visited` check stops a walk around a cycle.
  def mentionsOf(groupId: GroupId): Vector[Int] =
    visited += groupId
    val parts = body(groupId)
    mentionsOfGroups(parts.groups, parts.nodes, isRoot = false) ++ firstMentions(parts.nodes ++ parts.otherMentions)

  mentionsOfGroups(topLevel, rootNodes, isRoot = true)
  before.toMap
