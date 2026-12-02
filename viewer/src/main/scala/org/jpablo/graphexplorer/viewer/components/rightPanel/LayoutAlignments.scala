package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.graph.{RankAlignment, RankPlacement, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{Action, IconButtonTitled, QuietAction, SelectBox, SelectVariant, Toggle}

import scala.scalajs.js

private def LayoutAlignments(
    state:       ViewerState,
    filter:      Signal[String],
    nodeLabel:   (ViewerGraph, NodeId) => String,
    nodeMatches: (ViewerGraph, NodeId, String) => Boolean
): Div =
  val active       = state.selectedRankAlignment
  val newPlacement = Var[RankPlacement](RankPlacement.Same)
  val selectedNodes = state.selection.signal.combineWithFn(state.fullGraph): (selection, graph) =>
    selection.classify.nodes intersect graph.nodeIds
  val canEdit = state.sourceLocked.combineWithFn(state.loadStatus.signal): (locked, status) =>
    !locked && status == DiagramLoadStatus.Ready
  val axis = state.graphRankDir.map:
    case Rankdir.LR | Rankdir.RL => "column"
    case _                       => "row"

  def selectedNow(graph: ViewerGraph): Set[NodeId] =
    state.selection.now().classify.nodes intersect graph.nodeIds

  def placementLabel(placement: RankPlacement): String = placement match
    case RankPlacement.Same  => "Same rank"
    case RankPlacement.First => "First rank"
    case RankPlacement.Last  => "Last rank"

  def placementPicker(
      name:        String,
      current:     Signal[RankPlacement],
      memberCount: Int = Int.MaxValue
  )(pick: RankPlacement => Unit) =
    SelectBox(
      SelectVariant.xs,
      cls        := "w-auto",
      aria.label := name,
      disabled <-- canEdit.not,
      RankPlacement.values.toSeq.map: placement =>
        option(value := placement.toString, disabled := (memberCount < placement.minimumMembers), placementLabel(placement)),
      controlled(
        value <-- current.map(_.toString),
        onChange.mapToValue --> (key => RankPlacement.values.find(_.toString == key).foreach(pick))
      )
    )

  def focusAlignment(command: SourceCommand, expected: RankAlignment, preferred: Option[GroupId]): Unit =
    state.runSourceCommand(
      command,
      (before, after) =>
        val alignments = after.rankAlignments
        val focus = preferred.filter(id => alignments.get(id).contains(expected)).orElse:
          alignments.iterator.collectFirst {
            case (id, alignment) if alignment == expected && !before.rankAlignments.get(id).contains(alignment) => id
          }
        active.set(focus)
    )

  def create(): Unit =
    val graph     = state.fullGraphNow()
    val nodes     = selectedNow(graph)
    val placement = newPlacement.now()
    graph.rankAlignments.toVector.sortBy(_._1.value).find { (_, alignment) =>
      alignment.placement == placement && nodes.subsetOf(alignment.members)
    } match
      case Some((id, _)) => active.set(Some(id))
      case None          => focusAlignment(SourceCommand.CreateRankAlignment(nodes, placement), RankAlignment(placement, nodes), None)

  def edit(graph: ViewerGraph, id: GroupId, alignment: RankAlignment, members: Vector[NodeId]): Div =
    val additions     = selectedNodes.map(_ -- alignment.members)
    val usedElsewhere = graph.rankAlignments.iterator.filter(_._1 != id).flatMap(_._2.members).toSet
    div(
      cls := "el-alignment-detail",
      label(
        cls := "flex items-center gap-1.5 text-xs",
        "Placement",
        placementPicker("Alignment placement", Val(alignment.placement), members.size): placement =>
          focusAlignment(SourceCommand.SetRankAlignmentPlacement(id, placement), alignment.copy(placement = placement), Some(id))
      ),
      ul(
        cls        := "el-alignment-members",
        aria.label := "Alignment members",
        members.map: node =>
          val name = nodeLabel(graph, node)
          li(
            cls := "el-alignment-member",
            button(
              tpe   := "button",
              cls   := "el-alignment-name",
              title := node.value,
              name,
              onClick --> (_ => state.selection.set2(node))
            ),
            IconButtonTitled(
              "bi-x",
              s"Remove $name from alignment",
              cls := "danger",
              title := (if members.size <= alignment.placement.minimumMembers then "Remove this alignment"
                        else s"Remove $name from alignment"),
              disabled <-- canEdit.not
            ) {
              focusAlignment(
                SourceCommand.RemoveRankAlignmentMember(id, node),
                alignment.copy(members = alignment.members - node),
                Some(id)
              )
            }
          )
      ),
      div(
        cls := "flex gap-1 flex-wrap",
        onMountCallback: ctx =>
          ctx.thisNode.ref.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = "nearest")),
        Action(
          child.text <-- additions.map(nodes => if nodes.exists(usedElsewhere.contains) then "Move here" else "Add selected"),
          disabled <-- canEdit.combineWithFn(additions)((edit, nodes) => !edit || nodes.isEmpty),
          title <-- additions.map: nodes =>
            if nodes.exists(usedElsewhere.contains) then "Move the selected nodes from their current alignments"
            else "Add the selected nodes to this alignment",
          onClick --> { _ =>
            val nodes = selectedNow(state.fullGraphNow()) -- alignment.members
            focusAlignment(SourceCommand.MoveToRankAlignment(id, nodes), alignment.copy(members = alignment.members ++ nodes), Some(id))
          }
        ),
        QuietAction(
          cls := "text-error",
          "Remove alignment",
          disabled <-- canEdit.not,
          onClick --> { _ =>
            state.runSourceCommand(SourceCommand.RemoveRankAlignment(id), (_, _) => active.set(None))
          }
        )
      )
    )

  def rows(graph: ViewerGraph, query: String): Seq[Div] =
    val nodeOrder = graph.nodes.keysIterator.zipWithIndex.toMap
    val text      = query.trim.toLowerCase
    val alignments = graph.rankAlignments.toVector
      .sortBy { (id, alignment) => (alignment.members.iterator.map(nodeOrder).minOption.getOrElse(Int.MaxValue), id.value) }
    val matching = alignments.flatMap: (id, alignment) =>
      val members = alignment.members.toVector.sortBy(nodeOrder)
      val label   = LabelSummary.short(graph.groups(id).label.toString)
      val name    = if label.nonEmpty then label else members.headOption.map(nodeLabel(graph, _)).getOrElse("Empty alignment")
      val count   = if members.size == 1 then "1 node" else s"${members.size} nodes"
      val summary = alignment.placement match
        case RankPlacement.Same  => count
        case RankPlacement.First => s"First · $count"
        case RankPlacement.Last  => s"Last · $count"
      Option.when(text.isEmpty || name.toLowerCase.contains(text) || id.value.toLowerCase.contains(text) ||
        placementLabel(alignment.placement).toLowerCase.contains(text) || alignment.members.exists(nodeMatches(graph, _, query))):
        val expanded = active.signal.map(_.contains(id)).distinct
        div(
          button(
            tpe := "button",
            cls := "el-row text-left",
            cls("el-selected") <-- expanded,
            dataAttr("alignment-id") := id.value,
            aria.expanded <-- expanded,
            span(
              cls := "el-kind",
              i(cls <-- axis.map(a => if a == "row" then "bi bi-distribute-vertical" else "bi bi-distribute-horizontal"))
            ),
            span(cls := "el-alignment-label", title := name, name),
            span(cls := "el-id ml-auto shrink-0", summary),
            onClick --> (_ => active.update(a => if a.contains(id) then None else Some(id)))
          ),
          child.maybe <-- expanded.map(open => Option.when(open)(edit(graph, id, alignment, members)))
        )
    if matching.nonEmpty then matching
    else
      Seq(div(
        cls := "px-1.5 py-2 text-xs opacity-65",
        if text.nonEmpty then "No matching alignments." else "Select nodes to add a rank alignment."
      ))

  div(
    cls := "el-layout flex flex-col grow min-h-0",
    child <-- state.currentFormat.map:
      case DiagramFormat.DOT =>
        div(
          cls := "flex flex-col grow min-h-0",
          div(
            cls := "el-layout-header",
            span(
              cls := "font-semibold",
              "Alignments ",
              small(cls := "opacity-65", child.text <-- state.fullGraph.map(_.rankAlignments.size.toString))
            ),
            label(
              cls   := "flex items-center gap-1.5 text-xs",
              title := "Show rank guides and invisible elements",
              Toggle(state.showXRay, disabled <-- state.xRayAvailable.not),
              "X-ray"
            )
          ),
          div(
            cls := "overflow-y-auto min-h-0 grow",
            children <-- state.fullGraph.combineWithFn(filter)(rows)
          ),
          div(
            cls := "el-footer flex-none flex flex-wrap items-center justify-end gap-1.5",
            placementPicker("New alignment placement", newPlacement.signal)(newPlacement.set),
            Action(
              child.text <-- newPlacement.signal.combineWithFn(axis):
                case (RankPlacement.Same, a)  => s"Keep in same $a"
                case (RankPlacement.First, _) => "Keep in first rank"
                case (RankPlacement.Last, _)  => "Keep in last rank",
              title <-- newPlacement.signal.map: placement =>
                if placement.minimumMembers == 1 then "Select at least one node" else "Select at least two nodes",
              disabled <-- canEdit.combineWithFn(selectedNodes, newPlacement.signal)((edit, nodes, p) =>
                !edit || nodes.size < p.minimumMembers
              ),
              onClick --> (_ => create())
            )
          )
        )
      case _ =>
        div(cls := "px-1.5 py-2 text-xs opacity-65", "Rank alignments and X-ray are available in DOT.")
  )
