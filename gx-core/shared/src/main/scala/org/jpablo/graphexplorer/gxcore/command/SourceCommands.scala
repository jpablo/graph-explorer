package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** The result of a source command.
  *
  * A mutation returns a graph; a query returns an answer and no graph. Keeping
  * them in one type is what lets a caller — `gx`, the UI, an agent — run a
  * command without first knowing which kind it is, which is the whole point of
  * one vocabulary (D7.1).
  */
enum SourceResult derives CanEqual:
  case Updated(graph: ViewerGraph)
  case Answered(value: ujson.Value)

  /** `updatedGraph` rather than `graph`: the case already binds a field of that
    * name, and an accessor that shadows it reads as the same thing while
    * meaning something different (a `ViewerGraph` vs an `Option` of one).
    */
  def updatedGraph: Option[ViewerGraph] = this match
    case Updated(g)  => Some(g)
    case Answered(_) => None

  def answer: Option[ujson.Value] = this match
    case Answered(v) => Some(v)
    case Updated(_)  => None

/** The source tier, interpreted over `shared/`'s `Ops`.
  *
  * This adds no behaviour. Every case delegates to the operation the UI already
  * calls today — that is D7.1's point: the vocabulary is the existing ops made
  * addressable, so a command and a menu item cannot drift into doing two
  * different things.
  *
  * Pure, and in `gx-core/shared` rather than `jvm/`, because all three hosts
  * need it: `gx` (JVM), the viewer (Scala.js), and later a fast path for the
  * live view. Nothing here touches a filesystem or a window.
  */
object SourceCommands:

  def run(graph: ViewerGraph, command: SourceCommand): Either[CommandError, SourceResult] =
    resolve(graph, command).flatMap(_ => interpret(graph, command))

  /** Every element a command names must exist.
    *
    * This is the one place the command tier adds a rule the op underneath does
    * not have, and it is worth the exception. `updateAttributes` handles an
    * unknown id ASYMMETRICALLY: arrows and groups are filtered out, but a node
    * is CREATED — `nodes.getOrElse(id, nodeWithDefaults(id))`. In the UI that
    * never shows, because a selection can only contain elements that exist. On
    * a socket it shows immediately: one stale or mistyped `node:foo` from an
    * agent silently adds a node to the user's diagram, and the reply says the
    * command succeeded.
    *
    * Refusing is not drift from the op. It is the same thing the UI does by
    * greying out a menu item for a selection the operation cannot apply to —
    * and a socket client has no menu to grey out, so the check has to live with
    * the command.
    */
  private def resolve(graph: ViewerGraph, command: SourceCommand): Either[CommandError, Unit] =
    val named: Set[ElementId] = command match
      case SourceCommand.SetAttribute(targets, _, _)                => targets
      case SourceCommand.RemoveAttribute(targets, _)                => targets
      case SourceCommand.ChangeAttributes(targets, _)               => targets
      case SourceCommand.SetCellAttribute(node, _, _, _)            => Set(node)
      case SourceCommand.RemoveCellAttribute(node, _, _)            => Set(node)
      case SourceCommand.ResetAttributes(targets)                   => targets
      case SourceCommand.Group(targets, _, _)                       => targets
      case SourceCommand.Ungroup(targets)                           => targets
      case SourceCommand.CreateRankAlignment(nodes, _)              => nodes.map(identity[ElementId])
      case SourceCommand.SetRankAlignmentPlacement(alignment, _)    => Set(alignment)
      case SourceCommand.MoveToRankAlignment(alignment, nodes)      => nodes.map(identity[ElementId]) + alignment
      case SourceCommand.RemoveRankAlignmentMember(alignment, node) => Set(alignment, node)
      case SourceCommand.RemoveRankAlignment(alignment)             => Set(alignment)
      case SourceCommand.CombineIntoRecord(nodes)                   => nodes.map(identity[ElementId])
      case SourceCommand.SplitRecord(node)                          => Set(node)
      case SourceCommand.TransposeRecord(node)                      => Set(node)
      case SourceCommand.CombineIntoTable(nodes, _)                 => nodes.toSet.map(identity[ElementId])
      case SourceCommand.SplitTable(node)                           => Set(node)
      case SourceCommand.GetAttributes(targets)                     => targets
      case SourceCommand.ListNodes | SourceCommand.ListArrows | SourceCommand.ListGroups |
          SourceCommand.SetDiagramAttribute(_, _, _) | SourceCommand.RemoveDiagramAttribute(_) =>
        Set.empty

    val missing = named.filterNot(exists(graph, _))
    if missing.isEmpty then Right(())
    else
      Left(
        CommandError.NotApplicable(
          command.name,
          s"no such element: ${ElementRef.renderAll(missing).mkString(", ")}"
        )
      )

  private def exists(graph: ViewerGraph, id: ElementId): Boolean = id match
    case n: NodeId  => graph.nodes.contains(n)
    case a: ArrowId => graph.arrows.contains(a)
    case g: GroupId => graph.elements.groups.contains(g)

  private def interpret(
      graph:   ViewerGraph,
      command: SourceCommand
  ): Either[CommandError, SourceResult] =
    command match

      case SourceCommand.SetAttribute(targets, attribute, value) =>
        val updates = AttributeUpdates(Map(AttributeId(attribute) -> AttrStatus.Single(AttrValue(value))))
        Right(SourceResult.Updated(graph.updateAttributes(ElementIds(targets), updates)))

      case SourceCommand.RemoveAttribute(targets, attribute) =>
        val updates = AttributeUpdates.remove(Set(AttributeId(attribute)))
        Right(SourceResult.Updated(graph.updateAttributes(ElementIds(targets), updates)))

      case SourceCommand.ChangeAttributes(targets, changes) =>
        val repeated = changes.groupBy(_.attribute).collect { case (name, all) if all.size > 1 => name }.toVector.sorted
        if repeated.nonEmpty then
          Left(CommandError.BadArgument(command.name, s"the changes name ${repeated.mkString(", ")} more than once"))
        else Right(SourceResult.Updated(graph.updateAttributes(ElementIds(targets), updatesOf(changes))))

      case SourceCommand.SetDiagramAttribute(attribute, value, html) =>
        Right(SourceResult.Updated(diagram(graph, AttributeChange.Put(attribute, value, html))))

      case SourceCommand.RemoveDiagramAttribute(attribute) =>
        Right(SourceResult.Updated(diagram(graph, AttributeChange.Remove(attribute))))

      case SourceCommand.SetCellAttribute(node, path, attribute, value) =>
        cell(graph, command, node, path, AttributeChange.Put(attribute, value))

      case SourceCommand.RemoveCellAttribute(node, path, attribute) =>
        cell(graph, command, node, path, AttributeChange.Remove(attribute))

      case SourceCommand.ResetAttributes(targets) =>
        Right(SourceResult.Updated(graph.resetAttributes(ElementIds(targets))))

      case SourceCommand.Group(targets, label, html) =>
        Right(SourceResult.Updated(graph.moveToNewGroup(ElementIds(targets), HtmlLabels.labelValue(label, html))))

      case SourceCommand.Ungroup(targets) =>
        Right(SourceResult.Updated(graph.ungroupSelection(ElementIds(targets))))

      case SourceCommand.CreateRankAlignment(nodes, placement) =>
        if nodes.size < placement.minimumMembers then
          val required = if placement.minimumMembers == 1 then "one node" else "two nodes"
          Left(CommandError.NotApplicable(command.name, s"Select at least $required."))
        else Right(SourceResult.Updated(graph.moveToRankAlignment(None, nodes, placement)))

      case SourceCommand.SetRankAlignmentPlacement(alignment, placement) =>
        graph.rankAlignments.get(alignment) match
          case Some(current) if current.members.size >= placement.minimumMembers =>
            Right(SourceResult.Updated(graph.setRankAlignmentPlacement(alignment, placement)))
          case Some(_) => Left(CommandError.NotApplicable(command.name, "This placement needs more nodes."))
          case None    => Left(CommandError.NotApplicable(command.name, "This group is not a rank alignment."))

      case SourceCommand.MoveToRankAlignment(alignment, nodes) =>
        if graph.rankAlignments.contains(alignment) then
          Right(SourceResult.Updated(graph.moveToRankAlignment(Some(alignment), nodes)))
        else Left(CommandError.NotApplicable(command.name, "The alignment no longer exists."))

      case SourceCommand.RemoveRankAlignmentMember(alignment, node) =>
        graph.rankAlignments.get(alignment) match
          case Some(current) => Right(SourceResult.Updated(graph.setRankAlignmentMembers(alignment, current.members - node)))
          case None          => Left(CommandError.NotApplicable(command.name, "The alignment no longer exists."))

      case SourceCommand.RemoveRankAlignment(alignment) =>
        if graph.rankAlignments.contains(alignment) then Right(SourceResult.Updated(graph.removeRankAlignment(alignment)))
        else Left(CommandError.NotApplicable(command.name, "The alignment no longer exists."))

      case SourceCommand.CombineIntoRecord(nodes) =>
        // The applicability check the UI already does before enabling the menu
        // item. A socket client has no menu to grey out, so the check has to
        // live with the command rather than with the button.
        if graph.canCombineNodes(nodes) then
          Right(SourceResult.Updated(graph.combineIntoRecord(nodes)))
        else
          Left(
            CommandError.NotApplicable(
              command.name,
              s"these nodes cannot be combined into a record: ${ElementRef.renderAll(nodes).mkString(", ")}"
            )
          )

      case SourceCommand.CombineIntoTable(nodes, vertical) =>
        if nodes.distinct.size == nodes.size && graph.canCombineNodes(nodes.toSet) then
          Right(SourceResult.Updated(graph.combineIntoTable(nodes, vertical)))
        else
          Left(
            CommandError.NotApplicable(
              command.name,
              s"these nodes cannot be combined into a table: ${ElementRef.renderAll(nodes.toSet).mkString(", ")}"
            )
          )

      case SourceCommand.SplitTable(node) =>
        if graph.canSplitTable(node) then Right(SourceResult.Updated(graph.splitTableNode(node)))
        else
          Left(
            CommandError.NotApplicable(command.name, s"${ElementRef.render(node)} is not a table with a port on each cell")
          )

      case SourceCommand.SplitRecord(node) =>
        if graph.canSplitRecord(node) then Right(SourceResult.Updated(graph.splitRecordNode(node)))
        else
          Left(CommandError.NotApplicable(command.name, s"${ElementRef.render(node)} is not a record node"))

      case SourceCommand.TransposeRecord(node) =>
        if graph.isRecordNode(node) then Right(SourceResult.Updated(graph.transposeRecord(node)))
        else
          Left(CommandError.NotApplicable(command.name, s"${ElementRef.render(node)} is not a record node"))

      case SourceCommand.ListNodes =>
        Right(SourceResult.Answered(listing(graph.nodeIds.toVector.map(id => id -> labelOf(graph, id)))))

      case SourceCommand.ListArrows =>
        Right(
          SourceResult.Answered(
            ujson.Arr.from(
              graph.arrows.toVector.sortBy(_._1.value).map: (id, arrow) =>
                ujson.Obj(
                  "ref"    -> ElementRef.render(id),
                  "source" -> ElementRef.render(arrow.source),
                  "target" -> ElementRef.render(arrow.target)
                )
            )
          )
        )

      case SourceCommand.ListGroups =>
        Right(
          SourceResult.Answered(
            ujson.Arr.from(
              graph.groups.toVector.sortBy(_._1.value).map: (id, group) =>
                ujson.Obj("ref" -> ElementRef.render(id), "label" -> group.label.toString)
            )
          )
        )

      case SourceCommand.GetAttributes(targets) =>
        Right(
          SourceResult.Answered(
            ujson.Obj.from(
              targets.toVector.sortBy(ElementRef.render).map: id =>
                ElementRef.render(id) -> ujson.Obj.from(
                  graph.getAttributesById(id).values.toVector
                    .map((k, v) => k.value -> ujson.Str(v.toString))
                    .sortBy(_._1)
                )
            )
          )
        )

  /** The updates of `changes`, in their order. */
  private def updatesOf(changes: Seq[AttributeChange]): AttributeUpdates =
    AttributeUpdates(VectorMap.from(changes.map(c => AttributeId(c.attribute) -> c.status)))

  /** The graph with `change` on the graph attributes: the lens of the Diagram panel. */
  private def diagram(graph: ViewerGraph, change: AttributeChange): ViewerGraph =
    AttributesOps.diagramAttributesUpdates.update(graph, updatesOf(Vector(change)))

  /** The graph with `change` on the cell at `path` of the table of `node`, with the rules of the cell rows. */
  private def cell(
      graph:   ViewerGraph,
      command: SourceCommand,
      node:    NodeId,
      path:    List[Int],
      change:  AttributeChange
  ): Either[CommandError, SourceResult] =
    graph
      .updateCellAttributes(node, path, updatesOf(Vector(change)))
      .map(SourceResult.Updated(_))
      .toRight:
        CommandError.NotApplicable(
          command.name,
          s"${ElementRef.render(node)} has no cell ${path.mkString("[", ", ", "]")} in an HTML-like table label"
        )

  private def listing(entries: Vector[(NodeId, Option[String])]): ujson.Arr =
    // Sorted, because a query's answer is compared, diffed and asserted on. A
    // VectorMap has an order, but it is the order the file happened to be
    // parsed in — a property of the input, not an answer to the question.
    ujson.Arr.from(
      entries.sortBy(_._1.value).map: (id, label) =>
        ujson.Obj("ref" -> ElementRef.render(id), "label" -> label.map(ujson.Str(_)).getOrElse(ujson.Null))
    )

  /** A label is an `AttrValue`, and an absent one is the empty value rather
    * than a `None` — so "no label" and "an empty label" are the same thing in
    * the model. Reported as null rather than as `""`, since a client asking
    * what the nodes are called should not have to know that.
    */
  private def labelOf(graph: ViewerGraph, id: NodeId): Option[String] =
    graph.nodes.get(id).map(_.label.toString).filter(_.nonEmpty)
