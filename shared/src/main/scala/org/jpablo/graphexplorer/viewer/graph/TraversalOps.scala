package org.jpablo.graphexplorer.viewer.graph

import com.softwaremill.quicklens.*
import org.jpablo.graphexplorer.viewer.models.{Arrow, NodeId}

trait TraversalOps:
  this: ViewerGraph =>

  lazy val directSuccessors: Map[NodeId, Set[NodeId]] =
    arrowsSet
      .groupBy(_.source)
      .transform((_, ss) => ss.map(_.target))
      .withDefaultValue(Set.empty)

  lazy val directPredecessors: Map[NodeId, Set[NodeId]] =
    arrowsSet
      .groupBy(_.target)
      .transform((_, ss) => ss.map(_.source))
      .withDefaultValue(Set.empty)

  /** Unfolds a set of ids using a function that returns the related ids.
    */
  def unfold(f: NodeId => Set[NodeId], ids0: Set[NodeId]): Set[NodeId] =
    // How efficient is this compared to a tail rec version?
    Set
      .unfold((ids0, Set.empty[NodeId])): (ids, visited) =>
        val newBatch = ids.flatMap(f) -- visited
        if newBatch.isEmpty then None
        else Some((newBatch, (newBatch, visited ++ newBatch)))
      .flatten

  private def subgraphUnfoldWith(f: NodeId => Set[NodeId])(ids: Set[NodeId]): ViewerGraph =
    subgraph(ids ++ unfold(f, ids))

  /** One step from `ids`: the nodes of `ids`, the arrows whose `near` end is in `ids`, and the nodes at the other end
    * of these arrows. An arrow between two nodes of `ids`, or a loop on a node of `ids`, has its near end in `ids`, so
    * it stays. An arrow from a reached node back to `ids`, or a loop on a reached node, is not a step from `ids`.
    */
  private def stepGraph(f: NodeId => Set[NodeId], near: Arrow => NodeId)(ids: Set[NodeId]): ViewerGraph =
    subgraph(ids ++ ids.flatMap(f))
      .modify(_.elements.arrows)
      .using(_.filter((_, a) => ids.contains(near(a))))

  /** The given nodes, the arrows that leave them, and the targets of these arrows. */
  lazy val directSuccessorsGraph: Set[NodeId] => ViewerGraph = stepGraph(directSuccessors, _.source)

  /** The given nodes, the arrows that enter them, and the sources of these arrows. */
  lazy val directPredecessorsGraph: Set[NodeId] => ViewerGraph = stepGraph(directPredecessors, _.target)

  lazy val allSuccessorsGraph: Set[NodeId] => ViewerGraph = subgraphUnfoldWith(directSuccessors)
  lazy val allPredecessorsGraph: Set[NodeId] => ViewerGraph = subgraphUnfoldWith(directPredecessors)

  /** The nodes and the arrows on each directed path from one node of `ids` to a different node of `ids`, in both
    * directions. A node is on a path from `s` when `s` reaches it and it reaches a different node of `ids`. Each arrow
    * between two such nodes is on a path too. The nodes of `ids` stay, also with no path.
    */
  def pathsBetweenGraph(ids: Set[NodeId]): ViewerGraph =
    val onPaths = ids.flatMap: s =>
      val others = ids - s
      (unfold(directSuccessors, Set(s)) + s) & (unfold(directPredecessors, others) ++ others)
    subgraph(ids ++ onPaths)

