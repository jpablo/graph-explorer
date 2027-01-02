package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{ArrowHead, ArrowTail, GraphType, GvId, HeadPort, Id, Label, Name, TailPort}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.numberToLetterId
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeNoDefaults
import org.jpablo.graphexplorer.viewer.state.HiddenElements

import scala.annotation.tailrec

/** Represents a graph that can be visualized in the viewer.
  */
case class ViewerGraph(
    elements:     ViewerGraphElements = ViewerGraphElements.minimal,
    id:           String = ViewerGraph.defaultName,
    tpe:          GraphType = GraphType.default,
    nodeCounter:  Int = 0,
    groupCounter: Int = 0,
    /** Proxy box → the group it stands for, for the boxes THIS graph actually
      * draws. Written by [[CollapseOps.collapseGroups]] and empty in every
      * other graph, so its presence is exactly "this is a collapse-applied
      * view". Deliberately NOT part of `elements`: elements is what serializes
      * to DOT and what round-trip equality compares, and provenance must not
      * reach the text. See [[CollapseOps.resolveProxies]].
      */
    proxyOrigins: Map[NodeId, GroupId] = Map.empty,
    /** The drawn node of each closed stack → the stack. As `proxyOrigins`, only a view has it, and it does not go into
      * the text. See [[StackOps]].
      */
    stacks: Map[NodeId, NodeStack] = Map.empty
) extends AttributesOps, TraversalOps, GroupsOps, CollapseOps, StackOps, CombineNodesOps, RankAlignments derives CanEqual:

  // --- mutable stuff ----
  private var _nodeCounter  = nodeCounter
  private var _groupCounter = groupCounter

  private[graph] def nextNodeId(): NodeId =
    @tailrec
    def nextAvailable(): NodeId =
      _nodeCounter += 1
      val id = NodeId(numberToLetterId(_nodeCounter))
      if id in nodes then nextAvailable() else id
    nextAvailable()

  /** New node ids for one command. Each call starts again at `nodeCounter`, thus one command on one graph gives the
    * same ids each time. [[nextNodeId]] changes a counter in this graph, thus a second call on the same graph gives
    * different ids.
    */
  private[graph] def newNodeIds(): Iterator[NodeId] =
    Iterator.from(nodeCounter + 1).map(n => NodeId(numberToLetterId(n))).filterNot(_ in nodes)

  private[graph] def nextGroupId(): GroupId =
    @tailrec
    def nextAvailable(): GroupId =
      _groupCounter += 1
      val id = GroupId(s"g${_groupCounter}")
      if id in groups then nextAvailable() else id
    nextAvailable()
  // --- end mutable stuff ----

  val nodes       = elements.nodes
  val arrows      = elements.arrows
  val groups      = elements.groups
  val memberships = elements.memberships

  val nodeIds  = nodes.keySet
  val arrowIds = arrows.keySet
  val groupIds = groups.keySet

  lazy val nodesSeq = nodes.toSeq
  // lazy: ViewerGraph is copied once per element in editing folds (reverse, duplicate,
  // reset), and an eager O(arrows) set build per copy is pure waste when unused.
  lazy val arrowsSet = arrows.values.toSet

  // Node → incident arrows, memoized per (immutable) graph instance — the
  // canonical adjacency index. Amortizes across every consumer until the graph
  // changes: keyboard navigation reads it on each keypress, and it is the home
  // for the groupBys VisibilityOps.hideSuccessors derives locally over its
  // differently-filtered arrow set. A self-loop appears in both maps.
  lazy val arrowsBySource: Map[NodeId, Vector[Arrow]] = arrows.values.toVector.groupBy(_.source)
  lazy val arrowsByTarget: Map[NodeId, Vector[Arrow]] = arrows.values.toVector.groupBy(_.target)

  /** All arrows touching `n` (self-loops once). */
  def incidentArrows(n: NodeId): Vector[Arrow] =
    arrowsBySource.getOrElse(n, Vector.empty) ++
      arrowsByTarget.getOrElse(n, Vector.empty).filter(a => a.source != a.target)

  val modifyElements               = this.modify(_.elements)
  protected[graph] val modifyNodes = this.modify(_.elements.nodes)
  protected val modifyArrows       = this.modify(_.elements.arrows)
  protected val modifyMemberships  = this.modify(_.elements.memberships)

  def getNode(id: NodeId): Option[ViewerNode] =
    nodes.get(id)

  def membership(id: GroupMemberId): Option[GroupId] =
    memberships.get(id)

  /** allNodeIds that are not in the target of any arrow
    */
  def roots: Set[NodeId] =
    nodeIds -- arrowsSet.map(_.target)

  /** The graph with no hidden element, and with one node for each collapsed group and for each closed stack.
    *
    * Each element has all its values, thus the drawn text has no default statement of the source (ADR 0007). The theme
    * gives the only `node` and `edge` statements of that text.
    *
    * @param openStacks
    *   the bases of the stacks that a person opened ([[NodeStack.base]]). Each other stack is closed.
    */
  def toVisibleGraph(
      hiddenNodes:     HiddenElements = ElementIds(),
      collapsedGroups: Set[GroupId] = Set.empty,
      openStacks:      Set[NodeId] = Set.empty
  ): ViewerGraph =
    val shown =
      this
        .withoutUnsupportedFeatures
        .removeElements(hiddenNodes)
        // after hiding: a group whose members were all hidden collapses to an
        // empty box rather than resurrecting them
        .collapseGroups(collapsedGroups)
    // after the collapse: a member that a box already holds is not in a stack
    shown.withStacks(shown.closedStacks(openStacks)).withDefaultTheme.withoutSourceDefaults

  /** See [[ViewerGraphElements.withoutSourceDefaults]]. */
  def withoutSourceDefaults: ViewerGraph =
    modifyElements.using(_.withoutSourceDefaults)

  /** Creates a diagram containing the given symbols and the arrows between them.
    *
    * It ignores groups and memberships.
    */
  def subgraph(ids: Set[NodeId]): ViewerGraph =
    val foundNodes     = nodes.filter((id, _) => id in ids)
    val foundNodeIds   = foundNodes.keySet
    val relevantArrows = arrows.filter((_, a) => (a.source in foundNodeIds) && (a.target in foundNodeIds))
    ViewerGraph(
      ViewerGraphElements(
        nodes = foundNodes,
        arrows = relevantArrows
      )
    )

  /** Removes the given nodes, arrows, and groups. It also removes each arrow to or from a removed node.
    *
    * A member of a removed group goes to the nearest ancestor that stays, or to the root. Then it removes each group that this removal
    * empties, and each ancestor that becomes empty because of that. A group that was empty before the removal stays.
    */
  def removeElements(elementIds: ElementIds): ViewerGraph =
    val classified       = elementIds.classify
    val groupIdsToRemove = classified.groups
    val nodeIdsToRemove  = classified.nodes
    val arrowIdsToRemove = classified.arrows

    // When a member's group is removed, re-parent to the nearest ANCESTOR group that
    // survives the removal — walking past ancestors that are also being removed.
    // Returning None re-homes the member to the top level (a standalone node), rather
    // than leaving a membership pointing at a deleted group, which made the member
    // vanish from the render (counted as a cluster member of a cluster never emitted).
    @tailrec
    def survivingContainer(groupId: GroupId): Option[GroupId] =
      if !(groupId in groupIdsToRemove) then Some(groupId)
      else
        memberships.get(groupId) match
          case Some(parent) => survivingContainer(parent)
          case None         => None

    val updatedMemberships = memberships.flatMap: (elementId, groupId) =>
      // case 1: remove a nested group
      if elementId.asGroupId.exists(_ in groupIdsToRemove) then
        None
      // case 2: remove a node that is being deleted
      else if elementId.asNodeId.exists(_ in nodeIdsToRemove) then
        None
      // case 3: remove a node from a group
      else if groupId in groupIdsToRemove then
        // Re-parent to the nearest surviving ancestor group (or top level).
        survivingContainer(groupId).map(containerId => elementId -> containerId)
      else
        Some(elementId -> groupId) // Keep unchanged

    val updatedArrows = arrows.filterNot { (arrowId, arrow) =>
      (arrowId in arrowIdsToRemove) || (arrow.source in nodeIdsToRemove) || (arrow.target in nodeIdsToRemove)
    }

    // Same policy as node memberships: drop entries for removed arrows;
    // re-parent to the nearest surviving ancestor when the owning group goes away.
    val updatedArrowMemberships = elements.arrowMemberships.flatMap { (arrowId, groupId) =>
      if !updatedArrows.contains(arrowId) then None
      else if groupId in groupIdsToRemove then
        survivingContainer(groupId).map(containerId => arrowId -> containerId)
      else Some(arrowId -> groupId)
    }

    val graphWithRemovedElements = modifyElements.using(_.copy(
      nodes = nodes -- nodeIdsToRemove,
      arrows = updatedArrows,
      memberships = updatedMemberships,
      arrowMemberships = updatedArrowMemberships,
      groups = groups -- groupIdsToRemove,
      rankMembers = (elements.rankMembers -- groupIdsToRemove).map((id, members) => id -> (members -- nodeIdsToRemove))
    ))

    // Only a group that loses a child can become empty because of this removal:
    // - A removed node or a removed group: its parent loses it. If the removal also removes the parent,
    //   the nearest ancestor that stays loses a child. `survivingContainer` finds that ancestor.
    // - A removed arrow: no group loses a child, because `memberships` does not contain arrows.
    // `removeEmptyGroups()` also removes the empty groups that the removal did not touch, for example an empty legend.
    val removedMembers: Set[GroupMemberId] = nodeIdsToRemove ++ groupIdsToRemove
    val candidates = removedMembers.flatMap(member => membership(member).flatMap(survivingContainer))
    graphWithRemovedElements.removeEmptyGroupsFrom(candidates)

  private def maxArrowSequence(source: NodeId, target: NodeId): Int =
    val seqs = arrows.values
      .filter(a => a.source == source && a.target == target)
      .map(_.seq)
      .toList
    if seqs.isEmpty then 0 else seqs.max

  /** Adds an arrow to the root graph. The arrow has the values of the `edge` statements of the root graph, also the ports
    * (ADR 0007, decision 4).
    */
  def addArrow(
      source:     NodeId,
      target:     NodeId,
      sourcePort: Option[String] = None,
      targetPort: Option[String] = None
  ): (ViewerGraph, Arrow) =
    val base = elements.baseOfNew(DefaultTarget.Edge, parent = None)
    withArrow(
      Arrow(
        source,
        target,
        attributes = base - TailPort.attrId - HeadPort.attrId,
        sourcePort = sourcePort.orElse(base.get(TailPort.attrId).map(_.toString)),
        targetPort = targetPort.orElse(base.get(HeadPort.attrId).map(_.toString))
      )
    )

  /** Adds the arrow `arrow` after the other arrows with the same ends. */
  private def withArrow(arrow: Arrow): (ViewerGraph, Arrow) =
    val added = arrow.copy(seq = maxArrowSequence(arrow.source, arrow.target) + 1).withFreeId(arrows.keySet)
    (modifyArrows.using(_ + (added.id -> added)), added)

  /** The node `id` with the values `own` for the group `group`. It is a new node, thus it also has the values of the `node`
    * statements of that scope (ADR 0007, decision 4).
    */
  private[graph] def newNode(id: NodeId, group: Option[GroupId], own: Attributes): ViewerNode =
    ViewerNode.nodeNoDefaults(id, AttributesOps.newValues(elements.baseOfNew(DefaultTarget.Node, group), own, isNode = true))

  /** Adds `node` to the group `group`, or to the root graph. The node keeps its values. */
  private[graph] def withNode(node: ViewerNode, group: Option[GroupId]): ViewerGraph =
    modifyElements.using(
      _.copy(nodes = nodes + (node.id -> node), memberships = group.fold(memberships)(g => memberships + (node.id -> g)))
    )

  def addNodeWithId(
      nodeId:     NodeId,
      groupId:    Option[GroupId] = None,
      attributes: Attributes = Attributes.empty
  ): ViewerGraph =
    withNode(newNode(nodeId, groupId, attributes), groupId)

  def addNode(
      groupId:    Option[GroupId] = None,
      attributes: Attributes = Attributes.empty
  ): (ViewerGraph, NodeId) =
    val nodeId = nextNodeId()
    (addNodeWithId(nodeId, groupId, attributes), nodeId)

  def addNodeAndArrowFrom(
      source:     NodeId,
      attributes: Attributes = Attributes.empty
  ): (ViewerGraph, NodeId, ArrowId) =
    val nodeId            = nextNodeId()
    val sourceGroup       = membership(source)
    val (newGraph, arrow) = addNodeWithId(nodeId, sourceGroup, attributes).addArrow(source, nodeId)
    (newGraph, nodeId, arrow.id)

  def addNodeAndArrowTo(
      target:     NodeId,
      attributes: Attributes = Attributes.empty
  ): (ViewerGraph, NodeId, ArrowId) =
    val nodeId            = nextNodeId()
    val targetGroup       = membership(target)
    val (newGraph, arrow) = addNodeWithId(nodeId, targetGroup, attributes).addArrow(nodeId, target)
    (newGraph, nodeId, arrow.id)

  /** Carry an arrow's innermost-cluster ownership (arrowMemberships) across an
    * operation that changes its ArrowId. Without this, an edge declared inside a
    * cluster loses its ownership on move/reverse/combine and is re-serialized at
    * top level, changing fdp/dot layout ("wrong ownership of arrows").
    */
  private def rekeyArrowMembership(oldId: ArrowId, newId: ArrowId): ViewerGraph =
    if oldId == newId then this
    else
      this.modify(_.elements.arrowMemberships).using { am =>
        am.get(oldId) match
          case Some(groupId) => am - oldId + (newId -> groupId)
          case None          => am
      }

  /** The arrows `edited` of an edit of this graph, where no arrow with new ends has the name of a different arrow with the
    * same ends.
    *
    * The `key` of an arrow is its name ([[HtmlLabels.arrowName]]). Two arrows with the same ends and the same name become
    * one arrow at the next load. Thus an arrow with new ends loses its `key` when a different arrow with these ends has the
    * same name. When an edit moves several such arrows, the one with the lowest `seq` keeps the name. Each other arrow
    * keeps its `key`.
    *
    * @param newIds
    *   the new id of each arrow that the edit changed, by its old id
    */
  private[graph] def withFreeNames(edited: Map[ArrowId, Arrow], newIds: Map[ArrowId, ArrowId]): Map[ArrowId, Arrow] =
    val nameKey = AttributeId(HtmlLabels.arrowName)
    // In an undirected graph, `a -- b` and `b -- a` have the same ends.
    def ends(arrow: Arrow): Seq[NodeId] =
      if tpe.isDirected then arrow.endpoints else arrow.endpoints.sortBy(_.value)
    val moved =
      newIds.collect { case (oldId, newId) if arrows.get(oldId).map(ends) != edited.get(newId).map(ends) => newId }.toSet
    val (movedNames, otherNames) =
      edited.values.toVector
        .flatMap(arrow => arrow.attributes.get(nameKey).map(arrow -> _))
        .partition((arrow, _) => arrow.id in moved)
    val taken = otherNames.groupMap((arrow, _) => ends(arrow))((_, name) => name)
    // The print sorts the arrows of a scope by `seq`. The order of the map is not the order of the text.
    movedNames
      .sortBy((arrow, _) => (arrow.seq, arrow.id.value))
      .foldLeft((edited, taken)) { case ((result, taken), (arrow, name)) =>
        val names = taken.getOrElse(ends(arrow), Vector.empty)
        if names.exists(SourceDefaults.isSameValue(nameKey, _, name)) then
          (result.updated(arrow.id, arrow.modifyAttrs.using(_ - nameKey)), taken)
        else (result, taken.updated(ends(arrow), names :+ name))
      }
      ._1

  def moveArrowEndpoint(arrowId: ArrowId, newEndpoint: ArrowEndpointId, port: Option[String] = None): (ViewerGraph, ArrowId) =
    val arrow = arrows(arrowId)
    // The port names a cell of the NEW endpoint node — the old one must never
    // carry over (it used to: retargeting away from a record left a stale port).
    // The move works on the drawn port (see `Arrow.drawnSourcePort`): it sets the
    // structural port and removes the port attribute, else the old attribute wins.
    // A move to a different cell of the same node keeps the compass point.
    val dropped = ArrowPort.parse(port)
    def newPort(sameNode: Boolean, drawn: ArrowPort): ArrowPort =
      if sameNode then dropped.copy(compass = dropped.compass.orElse(drawn.compass)) else dropped
    val moved =
      newEndpoint match
        case ArrowEndpointId.SourceId(id) =>
          arrow.copy(source = id).withSourcePort(newPort(id == arrow.source, arrow.drawnSourceArrowPort))
        case ArrowEndpointId.TargetId(id) =>
          arrow.copy(target = id).withTargetPort(newPort(id == arrow.target, arrow.drawnTargetArrowPort))
    // The old id is free for the moved arrow: a move of an end to the same place gives the old id again.
    val others   = arrows - arrowId
    val newArrow = moved.withFreeId(others.keySet)
    val updated = modifyArrows
      .using(_ => withFreeNames(others + (newArrow.id -> newArrow), Map(arrowId -> newArrow.id)))
      .rekeyArrowMembership(arrowId, newArrow.id)
    (updated, newArrow.id)

  /** Reverses the arrow styles for the specified arrow elements in the graph. The method updates the attributes of the arrows, swapping the
    * styles of their head and tail based on their effective values, while considering the default attributes of the graph.
    *
    * @param elementIds
    *   The IDs of the elements to process. Only ArrowIds within this set will have their head and tail attributes reversed.
    * @return
    *   A new ViewerGraph instance with the specified arrow styles reversed.
    */
  def reverseArrowsStyle(elementIds: ElementIds): ViewerGraph =
    elementIds.classify.arrows.foldLeft(this): (currentGraph, arrowId) =>
      currentGraph.arrows.get(arrowId) match
        case None => currentGraph
        case Some(ogArrow) =>

          val effectiveHead = ogArrow.attributes.getAs(ArrowHead)
          val effectiveTail = ogArrow.attributes.getAs(ArrowTail)

          val defaultHeadIfOmitted = defaultEdgeTheme.getAs(ArrowHead)
          val defaultTailIfOmitted = defaultEdgeTheme.getAs(ArrowTail)

          var updatedAttributes = ogArrow.attributes

          if effectiveTail == defaultHeadIfOmitted then
            updatedAttributes -= ArrowHead.attrId
          else
            updatedAttributes += (ArrowHead -> effectiveTail)

          if effectiveHead == defaultTailIfOmitted then
            updatedAttributes -= ArrowTail.attrId
          else
            updatedAttributes += (ArrowTail -> effectiveHead)
          currentGraph.modifyArrows.using(_ + (arrowId -> ogArrow.copy(attributes = updatedAttributes)))

  /** Reverses the direction of the specified arrows. Example: `a:w -> b:e [taillabel=1]` becomes
    * `b:e -> a:w [headlabel=1]`.
    *
    * Each node keeps its drawn port, and each attribute that is about the node at one end (see [[Arrow.exchangeEnds]]).
    * Examples are the label, the link, and the group border of that end.
    *
    * The shapes stay at the head and at the tail (`arrowhead`, `arrowtail`, `dir`), because they show the direction.
    * [[reverseArrowsStyle]] exchanges the two shapes.
    *
    * @param elementIds
    *   The IDs of the elements to process. Only ArrowIds within this set will be reversed.
    * @return
    *   A new ViewerGraph with the specified arrows reversed.
    */
  def reverseArrows(elementIds: ElementIds): ViewerGraph = reverseArrowsWithIds(elementIds)._1

  /** Reverse the arrows of `elementIds`, as [[reverseArrows]] does, and give the new id of each reversed arrow, by its
    * old id. The layout of a free layout uses the map: the bends of an arrow go to its new key (ADR 0004).
    */
  def reverseArrowsWithIds(elementIds: ElementIds): (ViewerGraph, Map[ArrowId, ArrowId]) =
    val arrowIdsToReverse = elementIds.classify.arrows

    val (reversed, newIds) = arrowIdsToReverse.foldLeft((this, Map.empty[ArrowId, ArrowId])): (acc, arrowId) =>
      val (currentGraph, ids) = acc
      currentGraph.arrows.get(arrowId) match
        case None                => acc // Arrow not found, skip
        case Some(originalArrow) =>
          // 1. Remove the original arrow
          val graphWithoutOriginal = currentGraph.modifyArrows.using(_ - arrowId)
          // 2. Calculate the sequence number for the reversed arrow
          val newSource = originalArrow.target
          val newTarget = originalArrow.source
          val newSeq    = graphWithoutOriginal.maxArrowSequence(newSource, newTarget) + 1
          // 3. Create the reversed arrow. Each node keeps the attributes of its end, and its drawn port (see
          // `Arrow.drawnSourcePort`). The id contains the ports, thus `withFreeId` comes after them.
          val reversedArrow = Arrow(newSource, newTarget, Arrow.exchangeEnds(originalArrow.attributes), seq = newSeq)
            .withSourcePort(originalArrow.drawnTargetArrowPort)
            .withTargetPort(originalArrow.drawnSourceArrowPort)
            .withFreeId(graphWithoutOriginal.arrows.keySet)
          // 4. Add the reversed arrow, carrying its cluster ownership across the id change
          val next = graphWithoutOriginal.modifyArrows.using(_ + (reversedArrow.id -> reversedArrow))
            .rekeyArrowMembership(arrowId, reversedArrow.id)
          (next, ids + (arrowId -> reversedArrow.id))
    // After the last reverse: an arrow of `elementIds` that waits for its reverse still has its old ends.
    (reversed.modifyArrows.using(withFreeNames(_, newIds)), newIds)

  /** Smart connection behavior for adding nodes.
    *
    * @param selectedElementId
    *   The currently selected element ID (optional)
    * @param attributes
    *   Attributes for the new node
    * @param direction
    *   Direction for arrow creation when connecting to a node
    * @return
    *   A tuple of (updated graph, new node ID, optional arrow ID)
    */
  /** Add a new node in the group `group` (None: no group). With `linked`, an arrow joins the new node and that node:
    * from `linked` to the new node for `forward`, and from the new node to `linked` for `backward`.
    *
    * A new node at a point of a free layout uses this (ADR 0004): the point gives the group, and a selected node gives
    * the arrow.
    */
  def addNodeInGroup(
      group:      Option[GroupId],
      linked:     Option[NodeId],
      attributes: Attributes,
      direction:  ArrowDirection
  ): (ViewerGraph, NodeId, Option[ArrowId]) =
    val nodeId   = nextNodeId()
    val withNode = addNodeWithId(nodeId, group, attributes)
    linked match
      case None => (withNode, nodeId, None)
      case Some(other) =>
        val (newGraph, arrow) = direction match
          case ArrowDirection.forward  => withNode.addArrow(other, nodeId)
          case ArrowDirection.backward => withNode.addArrow(nodeId, other)
        (newGraph, nodeId, Some(arrow.id))

  def addNodeWithSmartConnection(
      selectedElementId: Option[ElementId],
      attributes:        Attributes,
      direction:         ArrowDirection
  ): (ViewerGraph, NodeId, Option[ArrowId]) =
    selectedElementId match
      case None =>
        // No selection: just add a standalone node
        val (newGraph, newNodeId) = addNode(attributes = attributes)
        (newGraph, newNodeId, None)
      case Some(selected) =>
        selected match
          case id: NodeId =>
            // Selected node: add new node and connect with arrow
            val (newGraph, newNodeId, arrowId) = direction match
              case ArrowDirection.forward  => addNodeAndArrowFrom(source = id, attributes = attributes)
              case ArrowDirection.backward => addNodeAndArrowTo(target = id, attributes = attributes)
            (newGraph, newNodeId, Some(arrowId))
          case id: GroupId =>
            // Selected group: add node to that group
            val (newGraph, newNodeId) = addNode(groupId = Some(id), attributes = attributes)
            (newGraph, newNodeId, None)
          case _: ArrowId =>
            // Selected arrow: just add standalone node
            val (newGraph, newNodeId) = addNode(attributes = attributes)
            (newGraph, newNodeId, None)

//  lazy val toTrees: Tree[ViewerNode] =
//    val paths =
//      for ns <- nodes.toList yield (ns.id.toString.split("/").init.toList, ns.label, ns)

  /** Creates a new subdiagram with all the symbols containing the given String.
    */
  def filterByNodeId(str: String): ViewerGraph =
    val ids = nodeIds.filter(_.toString.toLowerCase.contains(str.toLowerCase))
    subgraph(ids)

  def filterArrowsBy(p: Arrow => Boolean) =
    arrowsSet.filter(p)

  /** Duplicates the currently selected nodes, arrows, and groups. Creates new elements with the same attributes as the selected ones. Nodes
    * are placed in the corresponding duplicated group if their original group was also selected. Arrows are duplicated connecting the
    * corresponding (potentially new) nodes. The newly created elements become the selected elements after duplication.
    */
  def duplicateSelection(classified: IdsByKind) =

    // 1. Determine all elements to duplicate (selected + descendants of selected groups)
    val descendantMembers = getAllChildren(classified.groups)
    val descendants       = GroupMemberId.classify(descendantMembers)
    val groupsToDuplicate = classified.groups ++ descendants.groups
    val nodesToDuplicate  = classified.nodes ++ descendants.nodes
    val internalArrowsToDuplicate = arrows
      .values.filter(a => (a.source in nodesToDuplicate) && (a.target in nodesToDuplicate)).map(_.id).toSet
    val allArrowsToDuplicate = classified.arrows ++ internalArrowsToDuplicate

    // 2. Duplicate Groups
    val (graphAfterGroups, newGroupIds, groupIdMap) =
      groupsToDuplicate.foldLeft((this, Set.empty[GroupId], Map.empty[GroupId, GroupId])) {
        case (acc @ (currentGraph, createdGroupIds, groupMap), ogGroupId) =>
          if ogGroupId in groupMap then
            acc // Already duplicated (nested)
          else
            currentGraph.groups.get(ogGroupId) match
              case None => acc // Should not happen
              case Some(ogGroup) =>
                val (newGraph, newGroupId) = duplicateSingleGroup(currentGraph, ogGroup, groupMap)
                (newGraph, createdGroupIds + newGroupId, groupMap + (ogGroupId -> newGroupId))
      }
    // 3. Duplicate Nodes
    val (graphAfterNodes, newNodeIds, nodeIdMap) =
      nodesToDuplicate.foldLeft((graphAfterGroups, Set.empty[NodeId], Map.empty[NodeId, NodeId])) {
        case (acc @ (currentGraph, createdNodeIds, nodeMap), ogNodeId) =>
          // Node map check likely redundant due to using Set, but safe
          if ogNodeId in nodeMap then
            acc
          else
            currentGraph.getNode(ogNodeId) match
              case None => acc // Should not happen
              case Some(ogNode) =>
                val (newGraph, newNodeId) = duplicateSingleNode(currentGraph, ogNode, groupIdMap)
                (newGraph, createdNodeIds + newNodeId, nodeMap + (ogNodeId -> newNodeId))
      }
    // 4. Duplicate Arrows
    val (finalGraph, newArrowIds) =
      allArrowsToDuplicate.foldLeft((graphAfterNodes, Set.empty[ArrowId])) {
        case (acc @ (currentGraph, createdArrowIds), ogArrowId) =>
          elements.arrows.get(ogArrowId) match
            case None => acc // Should not happen
            case Some(ogArrow) =>
              duplicateSingleArrow(currentGraph, ogArrow, nodeIdMap) match
                case Some((newGraph, newArrowId)) => (newGraph, createdArrowIds + newArrowId)
                case None                         => acc
      }
    // 5. Select the newly created elements
    val allNewElementIds = newGroupIds.map(id => id: ElementId) ++ newNodeIds ++ newArrowIds

    (finalGraph, allNewElementIds)
  end duplicateSelection

  private def duplicateSingleGroup(
      graph:      ViewerGraph,
      group:      ViewerGroup,
      groupIdMap: Map[GroupId, GroupId] // Needed to find the *new* parent
  ): (ViewerGraph, GroupId) =
    val newGroupId = graph.nextGroupId()
    // Filter out the attributes that a copy must not get
    val filteredAttributes = group.attributes.filterKeys(attrId =>
      !ViewerGraph.groupAttrsNotCopied.contains(attrId.value)
    )
    val newGroup        = ViewerGroup.group(newGroupId, filteredAttributes)
    val ogParentGroupId = graph.membership(group.id)
    // Use the map to find the NEW parent ID if the original parent was also duplicated
    val targetParentGroupId = ogParentGroupId.flatMap(groupIdMap.get).orElse(ogParentGroupId)
    val updatedGraph =
      graph
        .modify(_.elements.groups).using(_ + (newGroupId -> newGroup))
        .modify(_.elements.memberships).using(mbs => targetParentGroupId.fold(mbs)(pId => mbs + (newGroupId -> pId)))

    (updatedGraph, newGroupId)

  private def duplicateSingleNode(
      graph:      ViewerGraph,
      node:       ViewerNode,
      groupIdMap: Map[GroupId, GroupId] // Needed to find the *new* parent group
  ): (ViewerGraph, NodeId) =
    val ogParentGroupId = graph.membership(node.id)
    // Use the map to find the NEW parent ID if the original parent group was also duplicated
    val targetGroupId = ogParentGroupId.flatMap(groupIdMap.get).orElse(ogParentGroupId)
    val newNodeId     = graph.nextNodeId()
    // Filter out the attributes that a copy must not get
    val filteredAttributes = node.attributes.filterKeys(attrId =>
      !ViewerGraph.nodeAttrsNotCopied.contains(attrId.value)
    )
    // The copy has the values of the original, and no other value of the default statements.
    (graph.withNode(nodeNoDefaults(newNodeId, filteredAttributes), targetGroupId), newNodeId)

  private def duplicateSingleArrow(
      graph:     ViewerGraph,
      arrow:     Arrow,
      nodeIdMap: Map[NodeId, NodeId] // Needed to find the *new* endpoints
  ): Option[(ViewerGraph, ArrowId)] =
    // Determine the endpoints for the new arrow.
    // Use the new node ID if the original node was duplicated, otherwise use the original node ID.
    val newSourceId = nodeIdMap.getOrElse(arrow.source, arrow.source)
    val newTargetId = nodeIdMap.getOrElse(arrow.target, arrow.target)
    // Check if the target nodes for the new arrow actually exist in the graph
    if (newSourceId in graph.elements.nodes) && (newTargetId in graph.elements.nodes) then
      val copiedAttributes     = arrow.attributes.filterKeys(attrId => !ViewerGraph.arrowAttrsNotCopied.contains(attrId.value))
      // The copy has the values and the ports of the original, and no other value of the default statements.
      val (newGraph, newArrow) = graph.withArrow(arrow.copy(source = newSourceId, target = newTargetId, attributes = copiedAttributes))
      Some((newGraph, newArrow.id))
    else
      None

end ViewerGraph

object ViewerGraph:

  /** The name of a graph that gets no other name: `digraph "G"`. It is not the id of a group. */
  final val defaultName = "G"

  // The attributes that `duplicateSelection` does not give to a copy.
  //
  // The layout engine writes `_gvid`, `width`, `pos` and `height`, and for a
  // group also the label position: `lp`, `lwidth` and `lheight`.
  //
  // A copy is a new element. Thus it does not get the `id` of the source:
  // the DOT writer keeps `id` in the file, and two elements with one `id`
  // would be the result. For the same reason, a copy of a group does not
  // get `name`, the source name of the subgraph: the copy gets a new id, so
  // the old name belongs to a different group.
  //
  // A copy of an arrow does not get `key`, the name of the arrow: two arrows
  // with the same ends and the same `key` become one arrow at the next load.
  private val nodeAttrsNotCopied  = Set(GvId.attrId.value, "width", "pos", "height", Id.attrId.value)
  private val groupAttrsNotCopied = nodeAttrsNotCopied ++ Set("lp", "lwidth", "lheight", Name.attrId.value)
  private val arrowAttrsNotCopied = Set(Id.attrId.value, HtmlLabels.arrowName)

  /** omitInternal = true is useful when showing the text to the user. omitInternal = false is needed when suing the DOT text to render the
    * graph.
    * @param graph
    *   the ViewerGraph to convert to text
    * @param omitInternal
    *   whether to omit internal attributes and elements
    * @return
    *   the DOT text representation of the graph
    */
  def viewerGraphToText(graph: ViewerGraph, omitInternal: Boolean): String =
    viewerGraphElementsToText(withMermaidTitles(graph).combineStyleAttributes, graph.id, graph.tpe, omitInternal)

  /** The elements of `graph` for a DOT text. Mermaid shows the id of a group with no label, and Graphviz shows the label of
    * the parent or of the diagram. Thus such a group of a Mermaid graph gets its id as its label.
    */
  private def withMermaidTitles(graph: ViewerGraph): ViewerGraphElements =
    if !graph.isMermaidGraph then graph.elements
    else
      graph.elements.copy(groups = graph.elements.groups.transform: (id, group) =>
        if group.attributes.contains(Label.attrId) then group
        else group.modifyAttrs.using(_ + (Label.attrId -> HtmlLabels.labelValue(id.value, html = false))))

  /** The whole DOT text of `graph` for a file, and `graph` with the default statements of that text (ADR 0007). In the new
    * text, a statement can reach other elements than in the old text. Thus the graph must get the new reach before the next
    * edit. Else a reset gives a value that the text does not have.
    */
  def reprinted(graph: ViewerGraph): (String, ViewerGraph) =
    val printed = printElements(graph.elements.combineStyleAttributes, graph.id, graph.tpe, omitInternal = true)
    (printed.text, graph.modifyElements.using(_.copy(sourceDefaults = printed.sourceDefaults)))

  private def numberToLetterId(n: Int): String =
    if n <= 0 then throw IllegalArgumentException("Node ID number must be positive")
    else
      def toBase26(n: Int): List[Int] =
        if n == 0 then Nil
        else
          val adjusted  = n - 1
          val quotient  = adjusted / 26
          val remainder = adjusted % 26
          remainder :: (if quotient > 0 then toBase26(quotient) else Nil)

      toBase26(n).reverse.map(i => (i + 97).toChar).mkString

  def basic(arrows: (NodeId, NodeId)*): ViewerGraph =
    // Assign a per-(source,target) sequence so parallel/duplicate edges get distinct
    // ArrowIds instead of collapsing to one via .toMap (all-seq-1 would dedup).
    val (builtArrows, _) =
      arrows.foldLeft((Vector.empty[Arrow], Map.empty[(NodeId, NodeId), Int])) {
        case ((acc, seqByPair), (a, b)) =>
          val seq = seqByPair.getOrElse((a, b), 0) + 1
          (acc :+ Arrow(a, b, seq = seq), seqByPair.updated((a, b), seq))
      }
    ViewerGraph(
      ViewerGraphElements(arrows = builtArrows.map(a => a.id -> a).toMap)
    )

  val minimal: ViewerGraph = ViewerGraph()

  val minimalWithDirected =
    ViewerGraph(ViewerGraphElements(graphAttributes = Attributes.of("directed" -> "true")))

end ViewerGraph
