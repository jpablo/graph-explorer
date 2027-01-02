package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Cluster, GvId, Label, Name, Rank, RankType}
import org.jpablo.graphexplorer.viewer.models.*

enum RankPlacement(val rank: RankType, val minimumMembers: Int) derives CanEqual:
  case Same  extends RankPlacement(RankType.same, 2)
  case First extends RankPlacement(RankType.min, 1)
  case Last  extends RankPlacement(RankType.max, 1)

object RankPlacement:
  def fromRank(rank: RankType): Option[RankPlacement] = values.find(_.rank == rank)

final case class RankAlignment(placement: RankPlacement, members: Set[NodeId]) derives CanEqual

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

  lazy val rankAlignments: Map[GroupId, RankAlignment] =
    groups.iterator.flatMap { (id, group) =>
      RankPlacement.fromRank(group.attributes.getAs(Rank)).map: placement =>
        val members = (structuralMembers(id) ++ elements.rankMembers.getOrElse(id, Set.empty)) intersect nodeIds
        id -> RankAlignment(placement, members)
    }.toMap

  /** A plain alignment subgraph has no structural contents to select or collapse. */
  def isLayoutOnlyAlignment(id: GroupId): Boolean =
    rankAlignments.contains(id) &&
      !groupsWithContents.contains(id) &&
      !groups(id).attributes.get(Cluster).exists(_.isTrue)

  def addRankAlignment(members: Set[NodeId], placement: RankPlacement = RankPlacement.Same): ViewerGraph =
    if members.size < placement.minimumMembers || !members.subsetOf(nodeIds) then this
    else
      // Within one group, put the alignment there so dot can rank its
      // members in the scope where they are declared.
      val parents = members.map(membership)
      val parent  = if parents.size == 1 then parents.headOption.flatten else None
      val id      = nextGroupId()
      val group   = ViewerGroup.group(id, newGroupLabel(AttrValue.empty) ++ Attributes.of(Cluster -> false, Rank -> placement.rank))
      modifyElements.using(_.copy(
        groups = groups.updated(id, group),
        memberships = parent.fold(memberships)(p => memberships.updated(id, p)),
        rankMembers = elements.rankMembers.updated(id, members)
      ))

  def setRankAlignmentPlacement(id: GroupId, placement: RankPlacement): ViewerGraph =
    rankAlignments.get(id) match
      case Some(current) if current.placement != placement && current.members.size >= placement.minimumMembers =>
        val group = groups(id).modifyAttrs.using(_ + (Rank -> placement.rank))
        modifyElements.using(e => e.copy(groups = e.groups.updated(id, group)))
      case _ => this

  def setRankAlignmentMembers(id: GroupId, members: Set[NodeId]): ViewerGraph =
    rankAlignments.get(id) match
      case Some(RankAlignment(placement, previous)) if previous != members && members.subsetOf(nodeIds) =>
        if members.size < placement.minimumMembers then removeRankAlignment(id)
        else if structuralMembers(id).subsetOf(members) && canReferenceMembersInGroup(id, members) then
          modifyElements.using(e => e.copy(rankMembers = e.rankMembers.updated(id, members)))
        else
          // For example, removing a node from the rank of a cluster leaves
          // the node in the cluster. Write the new rank in its own subgraph.
          removeRankAlignment(id).addRankAlignment(members, placement)
      case _ => this

  private def canReferenceMembersInGroup(id: GroupId, members: Set[NodeId]): Boolean =
    if !isLayoutOnlyAlignment(id) then members.subsetOf(structuralMembers(id))
    else membership(id).forall(parent => members.subsetOf(structuralMembers(parent)))

  def removeRankAlignment(id: GroupId): ViewerGraph =
    if !rankAlignments.contains(id) then this
    else
      val group     = groups(id)
      val rankless  = group.attributes - Rank.attrId
      val metadata  = Set(Cluster.attrId, GvId.attrId, Name.attrId)
      // The values that `addRankAlignment` gives. They are not values of the person.
      val defaults  = ViewerGroup.defaultGroupAttributes + (Label.attrId -> AttrValue.empty)
      val inherited = membership(id).flatMap(groups.get).fold(elements.graphAttributes)(_.attributes)
      val hasOwnAttributes = rankless.values.exists: (key, value) =>
        !metadata.contains(key) &&
          !defaults.get(key).contains(value) &&
          !inherited.get(key).contains(value)
      val dropGroup = isLayoutOnlyAlignment(id) && !hasOwnAttributes
      modifyElements.using(_.copy(
        groups = if dropGroup then groups - id else groups.updated(id, group.modifyAttrs.setTo(rankless)),
        memberships = if dropGroup then memberships - id else memberships,
        rankMembers = elements.rankMembers - id
      ))

  /** Change rank alignments for the selected nodes in one edit. */
  def moveToRankAlignment(
      target:    Option[GroupId],
      members:   Set[NodeId],
      placement: RankPlacement = RankPlacement.Same
  ): ViewerGraph =
    val destination = target match
      case Some(id) => rankAlignments.get(id)
      case None     => Some(RankAlignment(placement, Set.empty))
    destination match
      case Some(RankAlignment(place, existing)) if members.subsetOf(nodeIds) && (existing ++ members).size >= place.minimumMembers =>
        val withoutMoved = rankAlignments.iterator
          .filter((id, alignment) => !target.contains(id) && alignment.members.exists(members.contains))
          .toList.sortBy(_._1.value)
          .foldLeft(this): (graph, entry) =>
            val (id, alignment) = entry
            graph.setRankAlignmentMembers(id, alignment.members -- members)
        target match
          case Some(id) => withoutMoved.setRankAlignmentMembers(id, existing ++ members)
          case None     => withoutMoved.addRankAlignment(members, place)
      case _ => this
