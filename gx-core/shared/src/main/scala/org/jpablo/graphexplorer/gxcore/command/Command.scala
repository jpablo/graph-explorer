package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.viewer.graph.RankPlacement
import org.jpablo.graphexplorer.viewer.models.{ElementId, GroupId, NodeId}

/** Which kind of thing an operation is *about* (D7.2).
  *
  * A tier tells what an operation works on, not who implements it. That also
  * tells if the operation can run headless. Source and Metadata are **state** on
  * disk, so `gx` can read and write them with no window. A live view exists only
  * in a desktop window. This limit comes from the concept, not from the
  * implementation.
  */
enum Tier derives CanEqual:
  case Source, Metadata, LiveView

  def headless: Boolean = this != Tier.LiveView

/** Why a command could not run. Separated from "it ran and the answer is no"
  * because a caller retries one and not the other.
  */
enum CommandError derives CanEqual:
  case UnknownCommand(name: String)
  case BadArgument(command: String, detail: String)
  case NotApplicable(command: String, detail: String)

  def message: String = this match
    case UnknownCommand(name)         => s"unknown command '$name'"
    case BadArgument(command, detail) => s"$command: $detail"
    case NotApplicable(command, detail) => s"$command: $detail"

/** The source tier: operations on the SOURCE, the DOT or Mermaid text.
  *
  * Every case here is a name and a serializable argument form over an operation
  * `shared/`'s `Ops` modules already perform. That is the whole point of D7.1 —
  * the vocabulary is not new behaviour, it is the existing behaviour made
  * *addressable*. The UI must eventually go through these rather than calling
  * `Ops` directly, because undo/redo, the audit log and replay all fall out of a
  * named serializable command set and none of them are cheap to retrofit.
  *
  * Queries are here too, and deliberately: "list the nodes" is not expressible
  * as watched state at any level of cleverness, which is the reason D4's channel
  * is request/response rather than fire-and-forget.
  */
enum SourceCommand derives CanEqual:
  /** Mutations. */
  case SetAttribute(targets: Set[ElementId], attribute: String, value: String)
  case RemoveAttribute(targets: Set[ElementId], attribute: String)
  case ResetAttributes(targets: Set[ElementId])
  case Group(targets: Set[ElementId], label: String)
  case Ungroup(targets: Set[ElementId])
  case CreateRankAlignment(nodes: Set[NodeId], placement: RankPlacement = RankPlacement.Same)
  case SetRankAlignmentPlacement(alignment: GroupId, placement: RankPlacement)
  case MoveToRankAlignment(alignment: GroupId, nodes: Set[NodeId])
  case RemoveRankAlignmentMember(alignment: GroupId, node: NodeId)
  case RemoveRankAlignment(alignment: GroupId)
  case CombineIntoRecord(nodes: Set[NodeId])
  case SplitRecord(node: NodeId)
  case TransposeRecord(node: NodeId)
  /** One table node that keeps the style of each node, in the order of `nodes`. `vertical`: one row for each node. */
  case CombineIntoTable(nodes: Vector[NodeId], vertical: Boolean)
  case SplitTable(node: NodeId)

  /** Queries. */
  case ListNodes
  case ListArrows
  case ListGroups
  case GetAttributes(targets: Set[ElementId])

  def name: String = SourceCommand.nameOf(this)

  def isQuery: Boolean = this match
    case ListNodes | ListArrows | ListGroups | GetAttributes(_) => true
    case _                                                      => false

object SourceCommand:

  /** The name of each command, in one place.
    *
    * A refusal (`CommandError`) names the command, and the viewer shows that
    * message to the person. The names are kebab-case, because people read them.
    */
  def nameOf(command: SourceCommand): String = command match
    case SetAttribute(_, _, _)           => "set-attribute"
    case RemoveAttribute(_, _)           => "remove-attribute"
    case ResetAttributes(_)              => "reset-attributes"
    case Group(_, _)                     => "group"
    case Ungroup(_)                      => "ungroup"
    case CreateRankAlignment(_, _)       => "create-rank-alignment"
    case SetRankAlignmentPlacement(_, _) => "set-rank-alignment-placement"
    case MoveToRankAlignment(_, _)       => "move-to-rank-alignment"
    case RemoveRankAlignmentMember(_, _) => "remove-rank-alignment-member"
    case RemoveRankAlignment(_)          => "remove-rank-alignment"
    case CombineIntoRecord(_)            => "combine-into-record"
    case SplitRecord(_)                  => "split-record"
    case TransposeRecord(_)              => "transpose-record"
    case CombineIntoTable(_, _)          => "combine-into-table"
    case SplitTable(_)                   => "split-table"
    case ListNodes                       => "list-nodes"
    case ListArrows                      => "list-arrows"
    case ListGroups                      => "list-groups"
    case GetAttributes(_)                => "get-attributes"

  val tier: Tier = Tier.Source
