package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.viewer.models.NodeId

import scala.collection.mutable

/** One yes or no for each node, for example "the node is selected". A change reaches only the nodes that change.
  *
  * Without it, each row of a table reads the whole set of the selected nodes. Then one click calls a function in each row,
  * and not only in the two rows that change.
  *
  * The open table owns this state, and its two subscriptions are the only code that calls `set`. A row only reads `of`. A
  * node keeps its value when it has no row, so the state lives as long as the open table.
  */
final class NodeFlags:
  private var on    = Set.empty[NodeId]
  private val flags = mutable.Map.empty[NodeId, Var[Boolean]]

  /** True while the node is in the last set. */
  def of(id: NodeId): Signal[Boolean] = flags.getOrElseUpdate(id, Var(on.contains(id))).signal

  /** The nodes of `ids` are on, and all the others are off. */
  def set(ids: Set[NodeId]): Unit =
    val changed = (on -- ids) ++ (ids -- on)
    on = ids
    Var.set(changed.toSeq.flatMap(id => flags.get(id).map(flag => Var.VarTuple(flag -> ids.contains(id))))*)
