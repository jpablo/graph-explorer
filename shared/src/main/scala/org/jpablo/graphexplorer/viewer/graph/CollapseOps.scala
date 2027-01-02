package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeNoDefaults

/** Collapsing a group: the group and everything inside it render as ONE box,
  * and the arrows that crossed its border now start or end at that box.
  *
  * This is a VIEW transform, like hiding — it runs on the way from the full
  * graph to the visible one and never touches the source text, so expanding
  * restores the original exactly. (Contrast `combineIntoRecord`, which edits
  * the graph.)
  *
  * The box is a NODE, not an empty cluster: a cluster with no members does not
  * render at all in Graphviz, and the canonical "edge clipped at the cluster
  * border" idiom (`compound` + `lhead`/`ltail`) is not implemented by the
  * pure-Scala dot engine that draws every `dot` diagram here. The proxy node
  * keeps the GROUP's id string so the state layer can map a click on it back
  * to the group — see `ViewerState.resolveCollapsed`, which is what makes the
  * attributes toolbar edit the real group instead of minting a phantom node.
  */
trait CollapseOps:
  this: ViewerGraph =>

  // ── the two spellings ──────────────────────────────────────────────────────
  // A folded group is a GroupId in the model and a NodeId on the canvas. The
  // graph that DREW the boxes is the one that knows which is which, so both
  // directions read `proxyOrigins` rather than reconstructing the mapping from
  // a `Set[GroupId]` the caller has to remember to pass. Reconstruction was the
  // recurring bug: every new consumer of a selection started out wrong, because
  // forgetting to translate is invisible until a folded group is in the picture.

  /** The group `id` stands for, when it is one of the boxes THIS graph draws. */
  def proxyOrigin(id: ElementId): Option[GroupId] =
    id match
      case n: NodeId => proxyOrigins.get(n)
      case _         => None

  /** CANVAS spelling → MODEL spelling: proxy boxes become the groups they stand
    * for, the node of a stack becomes the members of the stack, and everything
    * else passes through. Anything that reads or writes the
    * graph through a selection must do this first — `updateAttributes` mints a
    * node for an unknown NodeId, so editing a box would otherwise create a
    * phantom node instead of restyling the group.
    */
  def resolveProxies(ids: ElementIds): ElementIds =
    if proxyOrigins.isEmpty && stacks.isEmpty then ids
    else
      ElementIds(ids.ids.toSet[ElementId].flatMap: id =>
        stackAt(id) match
          case Some(stack) => stack.members.toSet[ElementId]
          case None        => Set(proxyOrigin(id).getOrElse(id)))

  /** The stack that `id` draws, when it is the node of a stack in THIS graph. */
  def stackAt(id: ElementId): Option[NodeStack] =
    id match
      case n: NodeId => stacks.get(n)
      case _         => None

  /** MODEL spelling → CANVAS spelling: the inverse of [[resolveProxies]].
    *
    * Anything that names a group from the model side — "select all groups", a
    * group row in the Elements panel — must translate, or a folded group is
    * silently skipped by the very command that claims to include it. A group
    * nested inside another folded group has no box of its own and so passes
    * through unchanged: there is nothing to highlight either way.
    */
  def renderedId(id: ElementId): ElementId =
    id match
      case g: GroupId => proxyForGroup.getOrElse(g, g)
      case n: NodeId  => stackOfMember.getOrElse(n, n)
      case other      => other

  /** The member of a stack → the node that draws it. */
  private lazy val stackOfMember: Map[NodeId, NodeId] = StackOps.stackOf(stacks.values.toSeq)

  /** group → its box; empty unless this graph is a collapse-applied view. */
  lazy val proxyForGroup: Map[GroupId, NodeId] = proxyOrigins.map(_.swap)

  /** The boxes of collapsed groups that this graph draws, as the canvas names them. */
  def proxyIds: Set[NodeId] = proxyOrigins.keySet

  /** The drawn nodes that stand for other elements: the boxes of the collapsed groups, and the stacks. */
  def standInIds: Set[NodeId] = proxyOrigins.keySet ++ stacks.keySet

  /** The nodes of `full` that the drawn node `id` stands for: the members of a stack, or the nodes in a collapsed
    * group. None when `id` is a node of the source.
    */
  def nodesBehind(full: ViewerGraph, id: NodeId): Option[Set[NodeId]] =
    stacks.get(id).map(_.members).orElse:
      proxyOrigins.get(id).map(g => full.getAllChildren(Set(g)).collect { case n: NodeId => n }.toSet)

  /** The groups that actually collapse: a group nested inside another collapsed
    * group is already swallowed by it, so only the OUTERMOST ones do any work.
    * Ids that no longer name a group (deleted since) drop out.
    */
  def effectiveCollapsed(collapsed: Set[GroupId]): Set[GroupId] =
    // A cycle in the memberships stops the ancestor walk of `outermost`
    outermost(collapsed.filterNot(isLayoutOnlyAlignment)).filter(_ in groups)

  /** The collapse-applied graph as the NEIGHBOR MACHINERY (badges, expand/
    * contract toggles) must see it. Three things travel together:
    *
    *   - the graph itself, where a collapsed box is an ordinary node;
    *   - `hidden` re-spelled into that graph: a group hidden as a GroupId
    *     becomes its proxy node, and a REWRITTEN box arrow counts as hidden
    *     only when ALL the original arrows it stands for are hidden (arrow
    *     ids derive from their endpoints, so rewriting mints new ids the
    *     original hidden set cannot name);
    *   - the map back from each rewritten arrow to those originals, for
    *     translating a hide/show decision into ids the render pipeline
    *     (which hides BEFORE collapsing) actually honors.
    *
    * A closed stack is an ordinary node of this view, as a collapsed box is.
    * The stacks come from the graph with no hidden element, as on the canvas.
    * Thus a hidden override is not in the stack, and it stays a hidden neighbor
    * of its base.
    */
  def collapsedView(collapsed: Set[GroupId], hidden: ElementIds, openStacks: Set[NodeId] = Set.empty): CollapseOps.CollapsedView =
    val outermost = effectiveCollapsed(collapsed)
    val closed    = removeElements(hidden).collapseGroups(collapsed).closedStacks(openStacks)
    val g2        = collapseGroups(collapsed).withStacks(closed)
    if outermost.isEmpty && closed.isEmpty then CollapseOps.CollapsedView(g2, hidden, Map.empty)
    else
      val (untouched, rewritten) = rewriteArrows(proxyMapFor(outermost) ++ StackOps.stackOf(closed))
      // The id of the one arrow that the view draws for these ends of a box or of a stack. An untouched arrow can have the
      // same ends. It keeps its id in the view, so its id tells that it is not the arrow of the box.
      val keptIds = (g2.arrows -- untouched.map(_.id)).values.map(a => CollapseOps.endsOf(a) -> a.id).toMap
      val underlying: Map[ArrowId, Set[ArrowId]] =
        rewritten
          .groupBy((_, r) => CollapseOps.endsOf(r))
          .flatMap((ends, grp) => keptIds.get(ends).map(_ -> grp.map(_._1.id).toSet))
      val hiddenArrowIds = hidden.classify.arrows
      val hiddenViewArrows =
        underlying.collect { case (vid, orig) if orig.subsetOf(hiddenArrowIds) => vid }.toSet
      val hiddenProxies =
        hidden.classify.groups.filter(outermost.contains).map(CollapseOps.proxyIdFor)
      // A box arrow can have the id of one of its originals. Only `hiddenViewArrows` says if a box arrow is hidden. Thus
      // the ids of the arrows that the view does not draw as they are go away.
      val notAsTheyAre = arrowIds -- untouched.map(_.id)
      CollapseOps.CollapsedView(g2, hidden -- notAsTheyAre ++ hiddenViewArrows ++ hiddenProxies, underlying)

  /** The number of members of each closed stack, by the id of its drawn node: the badge model of the stacks. */
  def stackMemberCounts: Map[NodeId, Int] = stacks.transform((_, s) => s.members.size)

  /** How many NODES each collapsed box swallows (nested groups' members
    * included), keyed by the box's proxy id — the badge model for collapsed
    * groups, the way `VisibilityRules.concealedCounts` is for hidden
    * neighbors. Empty groups count 0 and still get an entry: the box exists
    * and can be expanded.
    */
  def collapsedMemberCounts(collapsed: Set[GroupId]): Map[NodeId, Int] =
    effectiveCollapsed(collapsed).iterator
      .map(g => CollapseOps.proxyIdFor(g) -> getAllChildren(Set(g)).collect { case n: NodeId => n }.size)
      .toMap

  /** node → the proxy that now stands for it. Built per collapsed group so
    * nested members all land on the same outermost box.
    */
  private def proxyMapFor(outermost: Set[GroupId]): Map[NodeId, NodeId] =
    outermost.flatMap { g =>
      val proxy = CollapseOps.proxyIdFor(g)
      getAllChildren(Set(g)).collect { case n: NodeId => n -> proxy }
    }.toMap

  /** The arrows that survive a collapse, in two parts. Each part has the order of the arrow ids. `proxyOf` gives the box
    * or the stack that draws a node.
    *
    *   - `untouched`: the arrows with no end in `proxyOf`. A view draws each one as it is.
    *   - `rewritten`: original → drawn pairs for the arrows with an end in `proxyOf`. The view can merge these. An arrow
    *     with its two ends in one box drops out.
    *
    * Use the part, and not a comparison of the ids, to know if an arrow is rewritten. A box can have the id of one of its
    * members, and then the id of a rewritten arrow does not change.
    *
    * [[collapseGroups]], [[StackOps.withStacks]] and [[collapsedView]] share this method. Thus they always agree about
    * the original arrows of a box arrow.
    */
  protected[graph] def rewriteArrows(
      proxyOf: Map[NodeId, NodeId]
  ): (untouched: Vector[Arrow], rewritten: Vector[(Arrow, Arrow)]) =
    val (touching, untouched) =
      arrows.values.toVector.sortBy(_.id.value).partition(_.endpoints.exists(_ in proxyOf))
    val rewritten = touching.flatMap: a =>
      val s = proxyOf.get(a.source)
      val t = proxyOf.get(a.target)
      // wholly inside one collapsed group ⇒ it has no border to cross
      // (one of the two ends is in `proxyOf`, thus `s == t` is never None == None)
      if s == t then None
      else
        // A port names a field of the node that is no longer drawn; the
        // proxy has no such field, so the rewritten end loses its port.
        Some(
          a -> a.copy(
            source = s.getOrElse(a.source),
            target = t.getOrElse(a.target),
            sourcePort = if s.isEmpty then a.sourcePort else None,
            targetPort = if t.isEmpty then a.targetPort else None
          )
        )
    (untouched, rewritten)

  /** `collapsed` groups become single boxes. */
  def collapseGroups(collapsed: Set[GroupId]): ViewerGraph =
    val outermost = effectiveCollapsed(collapsed)
    if outermost.isEmpty then this
    else
      val proxyOf = proxyMapFor(outermost)

      val swallowedGroups: Set[GroupId] =
        outermost.flatMap(g => getAllChildren(Set(g)).collect { case gg: GroupId => gg }) ++ outermost

      // ── the proxy nodes ────────────────────────────────────────────────────
      val proxies: Seq[(NodeId, ViewerNode)] =
        outermost.toSeq
          .sortBy(_.value) // deterministic emission order
          .map: g =>
            val proxyId = CollapseOps.proxyIdFor(g)
            proxyId -> nodeNoDefaults(proxyId, CollapseOps.proxyAttributes(groups.get(g), g, elements.isFilled(g)))

      val remainingNodes = nodes.filterNot((id, _) => proxyOf.contains(id))
      // The proxy sits where its group sat: inside the group's parent, if any.
      val proxyMemberships: Map[GroupMemberId, GroupId] =
        outermost.flatMap(g => membership(g).map(CollapseOps.proxyIdFor(g) -> _)).toMap

      // ── the arrows ─────────────────────────────────────────────────────────
      // Sorted (in rewriteArrows) so the winner of a merge is stable across
      // renders (Map iteration order is not); the survivor keeps its own
      // attributes, and the arrows it stands for do not change in the full
      // graph. "Merge into one": one arrow of the box per (source, target,
      // ports) — several members pointing at the same outside node read as a
      // single edge from the box. Only the arrows of a box merge: two parallel
      // arrows outside the group are two arrows of the source, and both stay.
      val (untouched, rewritten) = rewriteArrows(proxyOf)
      val merged                 = rewritten.distinctBy((_, drawn) => CollapseOps.endsOf(drawn))
      val drawnArrows            = untouched.map(a => a.id -> a) ++ merged.map((original, drawn) => original.id -> drawn)
      val remainingArrows        = CollapseOps.withFreeIds(drawnArrows).map((_, a) => a.id -> a).toMap

      // Memberships of surviving elements, minus everything swallowed.
      val remainingMemberships =
        memberships.filterNot: (memberId, groupId) =>
          (groupId in swallowedGroups) ||
            memberId.asGroupId.exists(_ in swallowedGroups) ||
            memberId.asNodeId.exists(proxyOf.contains)

      // Recorded here rather than recomputed by callers: `outermost` is the set
      // that actually produced boxes, so the map can never claim a box that was
      // not drawn (a group nested inside another folded one) or miss one.
      val origins: Map[NodeId, GroupId] =
        outermost.map(g => CollapseOps.proxyIdFor(g) -> g).toMap

      modifyElements.using(
        _.copy(
          nodes = remainingNodes ++ proxies,
          arrows = remainingArrows,
          groups = groups.filterNot((id, _) => id in swallowedGroups),
          memberships = remainingMemberships ++ proxyMemberships,
          // An arrow's declaring subgraph may have just been collapsed away.
          arrowMemberships = elements.arrowMemberships.filterNot: (arrowId, groupId) =>
            (groupId in swallowedGroups) || !remainingArrows.contains(arrowId)
        )
      ).copy(proxyOrigins = origins)

end CollapseOps

object CollapseOps:
  /** The two ends of an arrow. A view merges the arrows of a box that have the same ends. */
  private[graph] def endsOf(a: Arrow): (NodeId, NodeId, Option[String], Option[String]) =
    (a.source, a.target, a.sourcePort, a.targetPort)

  /** The arrows `edited` of an edit or of a view, each one with a different id. `edited` gives each arrow by its old id,
    * and the result has the same order.
    *
    * An arrow that still has its old id keeps it. Then each other arrow gets a free id ([[Arrow.withFreeId]]), one after
    * the other, in the order of `seq` and then of the old id.
    */
  private[graph] def withFreeIds(edited: Vector[(ArrowId, Arrow)]): Vector[(ArrowId, Arrow)] =
    val (same, changed) = edited.partition((oldId, arrow) => arrow.id == oldId)
    val (withNewIds, _) = changed
      .sortBy((oldId, arrow) => (arrow.seq, oldId.value))
      .foldLeft((Map.empty[ArrowId, Arrow], same.map(_._1).toSet)) { case ((done, taken), (oldId, arrow)) =>
        val free = arrow.withFreeId(taken)
        (done + (oldId -> free), taken + free.id)
      }
    edited.map((oldId, arrow) => oldId -> withNewIds.getOrElse(oldId, arrow))

  /** The proxy node's id is the group's id string: one identity, two spellings,
    * so a click on the box resolves back to the group it stands for. */
  def proxyIdFor(g: GroupId): NodeId = NodeId(g.value)

  /** See [[CollapseOps.collapsedView]]. `underlyingArrows` maps each REWRITTEN
    * arrow id to the original arrows it stands for; arrows collapse left
    * untouched are absent (their ids already name full-graph arrows).
    */
  final case class CollapsedView(
      graph:            ViewerGraph,
      hidden:           ElementIds,
      underlyingArrows: Map[ArrowId, Set[ArrowId]]
  ):
    /** The full-graph arrow ids behind `ids` (identity for untouched arrows). */
    def originalArrows(ids: Set[ArrowId]): Set[ArrowId] =
      ids.flatMap(id => underlyingArrows.getOrElse(id, Set(id)))

  /** The box wears the group's clothes — its label, fill and border — so it
    * still reads as a group rather than as a new node, plus `shape=folder`,
    * which is the affordance: a folded container you can open.
    *
    * @param isFilled
    *   true when the drawing fills the group. The `fillcolor` of an other group is not the color of the group.
    */
  def proxyAttributes(source: Option[ViewerGroup], g: GroupId, isFilled: Boolean): Attributes =
    val groupAttrs = source.map(_.attributes).getOrElse(Attributes.empty)
    // AttrValue is `String | AttrEq`; toString is the rendered spelling of both.
    def carry(from: AttributeId, to: AttributeId): Option[(String, String)] =
      groupAttrs.values.get(from).map(v => to.value -> v.toString).filter(_._2.nonEmpty)

    // The stored value and not its text: the value has the form of the label (see HtmlLabels).
    val label = groupAttrs.get(Label).filter(_.toString.nonEmpty).getOrElse(AttrValue(g.value))
    // A cluster's background is `bgcolor`; a node's is `fillcolor`. Either one
    // the user set on the group should paint the box.
    val fill = carry(BgColor.attrId, FillColor.attrId)
      .orElse(Option.when(isFilled)(carry(FillColor.attrId, FillColor.attrId)).flatten)

    // `filled` is carried as the EXPANDED sub-attribute, not a raw `style`
    // string: the graph's internal form is post-expandStyleAttributes, and
    // ViewerGraphElements asserts that a fillcolor without an effective
    // FillStyle is invalid — a raw `style=filled` does not satisfy it.
    Attributes(Map(Label.attrId -> label)) ++ Attributes.of(
      (Seq(
        Shape.attrId.value     -> Shape.folder.toString,
        FillStyle.attrId.value -> true.toString
      ) ++ fill.toSeq ++ carry(Color.attrId, Color.attrId).toSeq)*
    )
