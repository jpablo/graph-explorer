package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Cluster, GvId, Name, Rank, RankType}
import org.jpablo.graphexplorer.viewer.models.*

trait RankAlignments:
  this: ViewerGraph =>

  private lazy val groupsWithContents = memberships.valuesIterator.toSet ++ elements.arrowMemberships.valuesIterator

  /** Nodes that the subgraph itself declares, including through nested groups and arrows. */
  private def structuralMembers(id: GroupId): Set[NodeId] =
    if !groupsWithContents.contains(id) then Set.empty
    else
      val children    = getAllChildren(Set(id))
      val descendants = children.collect { case group: GroupId => group }
      val arrowNodes = elements.arrowMemberships.iterator
        .collect { case (arrow, owner) if owner == id || descendants.contains(owner) => arrow }
        .flatMap(arrows.get)
        .flatMap(_.endpoints)
      children.collect { case node: NodeId => node } ++ arrowNodes ++ descendants.flatMap(elements.rankMembers.getOrElse(_, Set.empty))

  lazy val sameRankAlignments: Map[GroupId, Set[NodeId]] =
    groups.iterator.collect {
      case (id, group) if group.attributes.get(Rank).exists(_.toString == RankType.same.toString) =>
        id -> ((structuralMembers(id) ++ elements.rankMembers.getOrElse(id, Set.empty)) intersect nodeIds)
    }.toMap

  /** A plain alignment subgraph has no structural contents to select or collapse. */
  def isLayoutOnlyAlignment(id: GroupId): Boolean =
    sameRankAlignments.contains(id) &&
      !groupsWithContents.contains(id) &&
      !groups(id).attributes.get(Cluster).exists(_.isTrue)

  def addRankAlignment(members: Set[NodeId]): ViewerGraph =
    if members.size < 2 || !members.subsetOf(nodeIds) then this
    else
      // Within one group, put the alignment there so dot can rank its
      // members in the scope where they are declared.
      val parents = members.map(membership)
      val parent  = if parents.size == 1 then parents.headOption.flatten else None
      val id      = nextGroupId()
      val group   = ViewerGroup.group(id, Attributes.of(Cluster -> false, Rank -> RankType.same))
      modifyElements.using(_.copy(
        groups = groups.updated(id, group),
        memberships = parent.fold(memberships)(p => memberships.updated(id, p)),
        rankMembers = elements.rankMembers.updated(id, members)
      ))

  def setRankAlignmentMembers(id: GroupId, members: Set[NodeId]): ViewerGraph =
    sameRankAlignments.get(id) match
      case Some(previous) if previous != members && members.subsetOf(nodeIds) =>
        if members.size < 2 then removeRankAlignment(id)
        else if structuralMembers(id).subsetOf(members) && canReferenceMembersInGroup(id, members) then
          modifyElements.using(e => e.copy(rankMembers = e.rankMembers.updated(id, members)))
        else
          // For example, removing a node from the rank of a cluster leaves
          // the node in the cluster. Write the new rank in its own subgraph.
          removeRankAlignment(id).addRankAlignment(members)
      case _ => this

  private def canReferenceMembersInGroup(id: GroupId, members: Set[NodeId]): Boolean =
    if !isLayoutOnlyAlignment(id) then members.subsetOf(structuralMembers(id))
    else membership(id).forall(parent => members.subsetOf(structuralMembers(parent)))

  def removeRankAlignment(id: GroupId): ViewerGraph =
    if !sameRankAlignments.contains(id) then this
    else
      val group     = groups(id)
      val rankless  = group.attributes - Rank.attrId
      val metadata  = Set(Cluster.attrId, GvId.attrId, Name.attrId)
      val inherited = membership(id).flatMap(groups.get).fold(elements.graphAttributes)(_.attributes)
      val hasOwnAttributes = rankless.values.exists: (key, value) =>
        !metadata.contains(key) &&
          !ViewerGroup.defaultGroupAttributes.get(key).contains(value) &&
          !inherited.get(key).contains(value)
      val dropGroup = isLayoutOnlyAlignment(id) && !hasOwnAttributes
      modifyElements.using(_.copy(
        groups = if dropGroup then groups - id else groups.updated(id, group.modifyAttrs.setTo(rankless)),
        memberships = if dropGroup then memberships - id else memberships,
        rankMembers = elements.rankMembers - id
      ))

  /** Change alignments for the selected nodes in one edit. DOT merges two same-rank subgraphs that share a node, which is different from
    * moving it.
    */
  def moveToRankAlignment(target: Option[GroupId], members: Set[NodeId]): ViewerGraph =
    val withoutMoved = sameRankAlignments.iterator
      .filter((id, nodes) => !target.contains(id) && nodes.exists(members.contains))
      .toList.sortBy(_._1.value)
      .foldLeft(this): (graph, entry) =>
        val (id, nodes) = entry
        graph.setRankAlignmentMembers(id, nodes -- members)
    target match
      case Some(id) => withoutMoved.setRankAlignmentMembers(id, sameRankAlignments(id) ++ members)
      case None     => withoutMoved.addRankAlignment(members)
