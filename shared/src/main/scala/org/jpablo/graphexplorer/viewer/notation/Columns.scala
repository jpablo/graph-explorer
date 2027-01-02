package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Constraint, Rank, Weight}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** What an arrow does in a drawing with columns ([[Columns]]). */
enum ColumnArrow derives CanEqual:
  /** The arrow is on a shortest way. It goes `steps` columns to the right, and `steps` is 1 or more. */
  case Joins(steps: Int)

  /** The arrow is on no shortest way: a detour. The drawing does not show it. */
  case Detour

  /** The arrow is a loop, or it has an end with no column. The drawing shows it, and it moves no node. */
  case Free

/** The columns of a graph with a focus (`docs/plan-notations.md`, "Columns"): each node is in the column of its number of
  * steps to the focus (a caller, negative) or from the focus (a callee, positive). A focus is in the column 0.
  *
  * @param columnOf the column of each node with a way to or from a focus
  * @param arrows   what each arrow of the graph does
  */
final case class Columns(columnOf: Map[NodeId, Int], arrows: Map[ArrowId, ColumnArrow]) derives CanEqual:

  /** The arrows that the drawing does not show. */
  lazy val hidden: Set[ArrowId] = arrows.collect { case (id, ColumnArrow.Detour) => id }.toSet

  /** `graph` with no detour, and with the layout values that make the `dot` engine put each node in its column.
    *
    * Each node in a column other than 0 has an arrow on its shortest way. So each arrow that stays can have its smallest
    * length at the same time, and the ranks of `dot` are then the columns. A layout value of the source can work
    * against this (`minlen`, `constraint`, `weight`, `rank`), so the drawing does not have these values.
    *
    * `dot` gives a rank to each connected part alone. So two foci need a common rank, or their columns move apart.
    */
  def applyTo(graph: ViewerGraph): ViewerGraph =
    val shown = graph.removeElements(ElementIds(hidden.toSet[ElementId]))
    val ranked = shown.modifyElements.using: e =>
      e.copy(
        arrows = e.arrows.transform: (id, a) =>
          arrows.get(id) match
            case Some(ColumnArrow.Joins(steps)) =>
              a.modifyAttrs.using(as => Columns.withNoLayout(as) ++ Attributes.of("minlen" -> steps.toString))
            case Some(ColumnArrow.Free) if a.source != a.target =>
              a.modifyAttrs.using(_ ++ Attributes.of(Constraint.attrId.value -> "false"))
            case _ => a,
        groups = e.groups.transform((_, g) => g.modifyAttrs.using(_ - Rank)),
        graphAttributes = e.graphAttributes ++ Attributes.of("newrank" -> "true")
      )
    ranked.addRankAlignment(columnOf.collect { case (id, 0) => id }.toSet)

object Columns:
  private val MinLen = AttributeId("minlen")

  private def withNoLayout(attrs: Attributes): Attributes = attrs - MinLen - Constraint - Weight

  /** The columns of `graph` around `foci`. None when `foci` is empty.
    *
    * @param columnOf the column of each node that a focus reaches, along the arrows or against them
    * @param up       the number of steps from a node to the nearest focus
    * @param down     the number of steps from the nearest focus to a node
    */
  private[notation] def of(graph: ViewerGraph, columnOf: Map[NodeId, Int], up: Map[NodeId, Int], down: Map[NodeId, Int]): Columns =
    // One step nearer to a focus: the step is on a shortest way.
    def onWayUp(a: Arrow)   = columnOf(a.source) < 0 && up.get(a.target).exists(n => up.get(a.source).contains(n + 1))
    def onWayDown(a: Arrow) = columnOf(a.target) > 0 && down.get(a.source).exists(n => down.get(a.target).contains(n + 1))
    val arrows = graph.arrows.transform: (_, a) =>
      if a.source == a.target || !columnOf.contains(a.source) || !columnOf.contains(a.target) then ColumnArrow.Free
      else if onWayUp(a) || onWayDown(a) then ColumnArrow.Joins(columnOf(a.target) - columnOf(a.source))
      else ColumnArrow.Detour
    Columns(columnOf, arrows.toMap)
