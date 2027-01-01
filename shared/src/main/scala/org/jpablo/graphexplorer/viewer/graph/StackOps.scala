package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Tooltip
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation

/** A set of nodes that the drawing shows as one node, for example the overrides of one method in a call graph.
  *
  * @param id
  *   the id of the drawn node. No node of the graph has it.
  * @param base
  *   the node that the stack belongs to, for example the method that the members override. It is not a member. It names
  *   the stack in the metadata, because its id stays the same when the members change.
  * @param arrows
  *   the arrows that make the stack. When arrows merge into one, the drawing keeps one of these.
  * @param attributes
  *   the source attributes of the drawn node: its kind and its label.
  */
final case class NodeStack(id: NodeId, base: NodeId, members: Set[NodeId], arrows: Set[ArrowId], attributes: Attributes) derives CanEqual

/** Stacks: some nodes render as ONE node, and the arrows of these nodes start or end at that node.
  *
  * This is a view transform, as the collapse of a group ([[CollapseOps]]). It does not change the source. A notation
  * gives the stacks ([[Notation.stacksOf]]), and a stack is closed until a person opens it.
  */
trait StackOps:
  this: ViewerGraph =>

  /** The stacks that draw as one node, when `open` holds the bases of the stacks that a person opened. */
  def closedStacks(open: Set[NodeId]): Seq[NodeStack] =
    Notation.stacksOf(this).filterNot(_.base in open)

  /** This graph with one node for each stack of `closed`. An arrow between two members of one stack goes away. The
    * arrows with the same ends become one arrow. That arrow has no tooltip, because the tooltip of one arrow is not
    * correct for all of them.
    */
  def withStacks(closed: Seq[NodeStack]): ViewerGraph =
    if closed.isEmpty then this
    else
      val stackOf = StackOps.stackOf(closed)
      val makers  = closed.flatMap(_.arrows).toSet
      val touched = rewriteArrows(stackOf).filter((original, drawn) => original.id != drawn.id)
      val merged  = touched.groupBy((_, drawn) => CollapseOps.endsOf(drawn)).values.map: same =>
        val (original, kept) = same.find((original, _) => original.id in makers).getOrElse(same.head)
        original.id -> (if same.sizeIs == 1 then kept else kept.modifyAttrs.using(_ - Tooltip))
      val nodesOfStacks = closed.map(s => s.id -> ViewerNode.nodeNoDefaults(s.id, s.attributes))
      removeElements(ElementIds(stackOf.keySet))
        .modifyElements.using: e =>
          val drawn = CollapseOps.withFreeIds(e.arrows.toVector ++ merged)
          e.copy(nodes = e.nodes ++ nodesOfStacks, arrows = e.arrows ++ drawn.map((_, a) => a.id -> a))
        .copy(stacks = closed.map(s => s.id -> s).toMap)

object StackOps:
  /** member → the drawn node of its stack. */
  private[graph] def stackOf(stacks: Seq[NodeStack]): Map[NodeId, NodeId] =
    stacks.flatMap(s => s.members.map(_ -> s.id)).toMap
