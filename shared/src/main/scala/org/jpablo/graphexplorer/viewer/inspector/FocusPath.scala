package org.jpablo.graphexplorer.viewer.inspector

import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, GroupId, GroupMemberId, NodeId}
import org.jpablo.graphexplorer.viewer.settings.Kind

import scala.annotation.tailrec

/** What the inspector shows (design D5 in `docs/structure-editor/analysis.md`).
  *
  * The focus holds model ids: a box of a collapsed group is the group, not the proxy node of the canvas.
  */
enum Focus derives CanEqual:
  /** The diagram: the attributes of the root graph. */
  case Diagram

  /** One node, one group or one arrow. */
  case Element(id: ElementId)

  /** A selection of two or more elements. The inspector shows the rows of their kind when they have one kind. */
  case Several(ids: Set[ElementId])

  /** The kind of the rows of the focus (ADR 0005). `Several` has a kind only when each element has the same kind. */
  def kind: Option[Kind] = this match
    case Diagram     => Some(Kind.Diagram)
    case Element(id) => Some(Focus.kindOf(id))
    case Several(ids) =>
      ids.map(Focus.kindOf) match
        case kinds if kinds.size == 1 => kinds.headOption
        case _                        => None

  /** The elements of the focus. The diagram has none. */
  def elementIds: Set[ElementId] = this match
    case Diagram      => Set.empty
    case Element(id)  => Set(id)
    case Several(ids) => ids

object Focus:
  def kindOf(id: ElementId): Kind = id match
    case _: NodeId  => Kind.Node
    case _: ArrowId => Kind.Arrow
    case _: GroupId => Kind.Group

  /** The focus of the elements `ids`: the diagram for none, one element, or several. */
  def of(ids: Set[ElementId]): Focus =
    ids.size match
      case 0 => Diagram
      case 1 => Element(ids.head)
      case _ => Several(ids)

/** The path at the top of the inspector: from the diagram down to `leaf`, with the focus on one of its steps.
  *
  * The steps are the diagram, the groups that hold the leaf (the outer group first), and the leaf: `diagram › group ›
  * node`, or `diagram › arrow`. When the person moves the focus up, the leaf stays. Thus the steps below the focus (the
  * trail) stay in the path, and a click on one of them moves the focus down again.
  *
  * The steps come from the graph each time. Thus the path follows an edit that moves the leaf into another group.
  *
  * @param leaf  the lowest step of the path
  * @param focus one of the steps of the path
  */
final case class FocusPath(leaf: Focus, focus: Focus) derives CanEqual:

  /** The steps of the path in `graph`, from the diagram down to the leaf. */
  def steps(graph: ViewerGraph): Vector[Focus] = FocusPath.chain(graph, leaf)

  /** The steps below the focus. */
  def trail(graph: ViewerGraph): Vector[Focus] = steps(graph).dropWhile(_ != focus).drop(1)

  /** The path with the focus on `step`, a step of the path. A focus that is not a step starts a new path. */
  def moveTo(graph: ViewerGraph, step: Focus): FocusPath =
    if steps(graph).contains(step) then copy(focus = step) else FocusPath.at(step)

  /** The steps of the path in `graph` for the view: each step with its name and its place. */
  def crumbs(graph: ViewerGraph): Vector[FocusPath.Crumb] =
    val all = steps(graph)
    val at  = all.indexOf(focus)
    all.zipWithIndex.map: (step, i) =>
      val place =
        if i < at then FocusPath.Place.Above
        else if i == at then FocusPath.Place.Focus
        else FocusPath.Place.Below
      FocusPath.Crumb(step, FocusPath.nameOf(graph, step), place)

object FocusPath:

  /** The place of a step relative to the focus. A click on a step above moves the focus up, and a click on a step
    * below (the trail) moves it down again.
    */
  enum Place derives CanEqual:
    case Above, Focus, Below

  /** One step of the path as the view shows it. */
  final case class Crumb(step: Focus, name: String, place: Place) derives CanEqual

  val diagram: FocusPath = FocusPath(Focus.Diagram, Focus.Diagram)

  /** A new path with the focus on its leaf `focus`. */
  def at(focus: Focus): FocusPath = FocusPath(focus, focus)

  /** The steps from the diagram down to `focus`: the diagram, the groups that hold `focus` (the outer group first),
    * and `focus`. An arrow and a selection of several elements have no group in the path.
    */
  def chain(graph: ViewerGraph, focus: Focus): Vector[Focus] =
    focus match
      case Focus.Diagram => Vector(Focus.Diagram)
      case Focus.Element(id: GroupMemberId) =>
        Focus.Diagram +: groupsAbove(graph, id).map(Focus.Element(_)) :+ focus
      case Focus.Element(_: ArrowId) | Focus.Several(_) => Vector(Focus.Diagram, focus)

  /** The groups that hold `id`, the outer group first. The root graph is the diagram, so it is not in the list. */
  def groupsAbove(graph: ViewerGraph, id: GroupMemberId): Vector[GroupId] =
    @tailrec
    def loop(current: GroupMemberId, above: List[GroupId], seen: Set[GroupId]): Vector[GroupId] =
      graph.membership(current) match
        case Some(group) if !isRoot(graph, group) && !seen.contains(group) => loop(group, group :: above, seen + group)
        case _                                                             => above.toVector
    loop(id, Nil, Set.empty)

  /** True when `id` is the root graph of `graph`. */
  def isRoot(graph: ViewerGraph, id: ElementId): Boolean =
    id match
      case group: GroupId => group == ViewerGraphElements.defaultRootId || group.value == graph.id
      case _              => false

  /** True when the element `id` is in `graph`. The root graph is not an element: it is the diagram. */
  def exists(graph: ViewerGraph, id: ElementId): Boolean =
    !isRoot(graph, id) && (id match
      case node: NodeId   => graph.nodes.contains(node)
      case arrow: ArrowId => graph.arrows.contains(arrow)
      case group: GroupId => graph.groups.contains(group))

  /** True when each element of `focus` is in `graph`. */
  def exists(graph: ViewerGraph, focus: Focus): Boolean = focus.elementIds.forall(exists(graph, _))

  /** The path after a change of the selection or of the graph.
    *
    *   - No selected element: the focus moves to the diagram. The trail stays.
    *   - One selected element that is a step of the path: the focus moves to it, and the trail stays. This is a move
    *     up (or down) the path.
    *   - Another single element: a new path, with the focus on the element.
    *   - Several elements: a new path, with the focus on the selection.
    *
    * A step that is not in the graph any more goes away: an edit can remove the leaf or move it out of a group.
    *
    * @param selected the selected elements, as ids of the model. Ids that are not in `graph` do not count.
    */
  def follow(graph: ViewerGraph, current: FocusPath, selected: Set[ElementId]): FocusPath =
    val kept = valid(graph, current)
    Focus.of(selected.filter(exists(graph, _))) match
      case Focus.Diagram => kept.copy(focus = Focus.Diagram)
      case one @ Focus.Element(_) =>
        if kept.steps(graph).contains(one) then kept.copy(focus = one) else at(one)
      case several => at(several)

  /** `path` with no step that `graph` does not have. A trail of several elements does not stay: it is not one place
    * in the diagram.
    */
  private def valid(graph: ViewerGraph, path: FocusPath): FocusPath =
    path.leaf match
      case Focus.Several(_) => diagram
      case leaf if !exists(graph, leaf) =>
        if exists(graph, path.focus) then at(path.focus) else diagram
      case _ =>
        if path.steps(graph).contains(path.focus) then path else at(path.focus)

  /** The short name of a step of the path: the label of the element, or its id when it has no label. */
  def nameOf(graph: ViewerGraph, step: Focus): String =
    step match
      case Focus.Diagram      => "Diagram"
      case Focus.Element(id)  => elementName(graph, id)
      case Focus.Several(ids) => countText(ids)

  /** The label of the element `id` as one short line, or its id when it has no label. */
  def elementName(graph: ViewerGraph, id: ElementId): String =
    val label = id match
      case node: NodeId   => graph.nodes.get(node).map(n => LabelSummary.short(n.label.toString, graph.isRecordNode(node)))
      case group: GroupId => graph.groups.get(group).map(g => LabelSummary.short(g.label.toString))
      case arrow: ArrowId => graph.arrows.get(arrow).map(a => LabelSummary.short(a.label.toString))
    label.filter(_.nonEmpty).getOrElse(idText(graph, id))

  /** The id of an element as the person knows it. An arrow has no name in the source, so its id is its two ends. */
  def idText(graph: ViewerGraph, id: ElementId): String =
    id match
      case arrow: ArrowId =>
        graph.arrows.get(arrow).fold(arrow.value): a =>
          val op = if graph.tpe.isDirected then "->" else "--"
          s"${a.source.value} $op ${a.target.value}"
      case other => other.value

  /** "3 nodes", "2 arrows", or "4 objects" for elements of more than one kind. */
  def countText(ids: Set[ElementId]): String =
    val n = ids.size
    Focus.Several(ids).kind match
      case Some(kind) => s"$n ${kind.noun}s"
      case None       => s"$n objects"
