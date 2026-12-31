package org.jpablo.graphexplorer.graphviz.model

import scala.collection.mutable

/** The edge that a `strict` graph already has between two nodes (cgraph `agedge`).
  *
  * A strict graph has at most one edge between the same two nodes. In an undirected graph, the order of the two ends
  * does not matter. A graph that is not strict can have parallel edges, thus [[find]] gives nothing for it.
  *
  * The resolver and the index of the text patches (`DotIndex`) both use this class. Thus they give the same edges.
  *
  * Limit: cgraph also reads the `key` attribute of an edge statement as the name of the edge, and a strict graph can
  * then have two edges between the same nodes in some cases. This class does not read `key`.
  */
final class StrictEdges(strict: Boolean, directed: Boolean):
  private val indexOf = mutable.HashMap.empty[(String, String), Int]

  private def ends(tail: String, head: String): (String, String) =
    if directed || tail <= head then (tail, head) else (head, tail)

  /** The index of the edge between the two nodes, if the graph is strict and has one. */
  def find(tail: String, head: String): Option[Int] = indexOf.get(ends(tail, head))

  /** Record a new edge. The caller does this for each edge that it makes. */
  def add(tail: String, head: String, index: Int): Unit =
    if strict then indexOf(ends(tail, head)) = index
