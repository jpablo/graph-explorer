package org.jpablo.graphexplorer.viewer.state

import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, ElementIds, NodeId}

import scala.annotation.tailrec

/** The levels that the presses of `s` and `p` give to the elements of the selection.
  *
  * The start selection is level 0. A press adds the arrows at the selected nodes. An arrow has the level of its near
  * node (its source for `s`, its target for `p`), and a node that it reaches has that level plus 1. An element keeps
  * the level that it got first. The canvas paints the casing of an element with the color of its level.
  *
  * @param owner    the selection that the levels belong to. When the selection is not `owner`, the levels are not
  *                 valid: a different change of the selection cleared them.
  * @param elements the level of each element of `owner`
  * @param cells    the level of each selected cell (see [[CellSelection]]). Only the next press reads them.
  */
final case class SelectionLevels(
    owner:    ElementIds,
    elements: Map[ElementId, Int],
    cells:    Map[SelectedCell, Int]
):
  def isEmpty: Boolean = elements.isEmpty && cells.isEmpty

  /** True when these levels belong to the selection `sel`. */
  def ownedBy(sel: ElementIds): Boolean =
    !isEmpty && sel.size == owner.size && sel.ids.forall(owner.contains)

object SelectionLevels:
  val empty: SelectionLevels = SelectionLevels(ElementIds(), Map.empty, Map.empty)

  /** The last level that has a color of its own. A higher level has the color of this one. */
  val MaxMark = 5

  /** The value of the `data-gx-level` attribute for `level`. */
  def mark(level: Int): Int = math.min(level, MaxMark)

  /** The levels of the nodes after one press (`transitive = false`) or after all the presses that add a node
    * (`transitive = true`), from the levels in `start`.
    *
    * Each press is one round: a node that no level has yet, and that an arrow from a node with a level reaches, gets
    * the smallest level plus 1 of these near nodes.
    */
  def nodeLevels(g: ViewerGraph, start: Map[NodeId, Int], outgoing: Boolean, transitive: Boolean): Map[NodeId, Int] =
    val arrows = g.arrows.values.toVector
    @tailrec
    def loop(levels: Map[NodeId, Int]): Map[NodeId, Int] =
      val next =
        arrows
          .flatMap: a =>
            val (near, far) = if outgoing then (a.source, a.target) else (a.target, a.source)
            levels.get(near).filter(_ => !levels.contains(far)).map(l => far -> (l + 1))
          .groupMapReduce(_._1)(_._2)(math.min)
      if next.isEmpty then levels
      else if transitive then loop(levels ++ next)
      else levels ++ next
    loop(start)

  /** The level of the arrow `id` of `g`: the level of its near node. */
  def arrowLevel(g: ViewerGraph, id: ArrowId, nodes: Map[NodeId, Int], outgoing: Boolean): Option[Int] =
    g.arrows.get(id).flatMap(a => nodes.get(if outgoing then a.source else a.target))
