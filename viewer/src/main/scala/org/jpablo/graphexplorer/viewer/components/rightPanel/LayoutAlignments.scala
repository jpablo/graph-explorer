package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{Action, IconButtonTitled, QuietAction, Toggle}

import scala.scalajs.js

private def LayoutAlignments(
    state:       ViewerState,
    filter:      Signal[String],
    nodeLabel:   (ViewerGraph, NodeId) => String,
    nodeMatches: (ViewerGraph, NodeId, String) => Boolean
): Div =
  val active = state.selectedRankAlignment
  val selectedNodes = state.selection.signal.combineWithFn(state.fullGraph): (selection, graph) =>
    selection.classify.nodes intersect graph.nodeIds
  val canEdit = state.sourceLocked.combineWithFn(state.loadStatus.signal): (locked, status) =>
    !locked && status == DiagramLoadStatus.Ready
  val axis = state.graphRankDir.map:
    case Rankdir.LR | Rankdir.RL => "column"
    case _                       => "row"

  def selectedNow(graph: ViewerGraph): Set[NodeId] =
    state.selection.now().classify.nodes intersect graph.nodeIds

  def focusAlignment(command: SourceCommand, members: Set[NodeId], preferred: Option[GroupId]): Unit =
    state.runSourceCommand(
      command,
      (before, after) =>
        val alignments = after.sameRankAlignments
        val focus = preferred.filter(alignments.contains).orElse:
          alignments.iterator.collectFirst {
            case (id, nodes) if nodes == members && !before.sameRankAlignments.contains(id) => id
          }
        active.set(focus)
    )

  def create(): Unit =
    val graph = state.fullGraphNow()
    val nodes = selectedNow(graph)
    graph.sameRankAlignments.toVector.sortBy(_._1.value).find((_, members) => nodes.subsetOf(members)) match
      case Some((id, _)) => active.set(Some(id))
      case None          => focusAlignment(SourceCommand.CreateRankAlignment(nodes), nodes, None)

  def edit(graph: ViewerGraph, id: GroupId, members: Vector[NodeId]): Div =
    val current       = members.toSet
    val additions     = selectedNodes.map(_ -- current)
    val usedElsewhere = graph.sameRankAlignments.iterator.filter(_._1 != id).flatMap(_._2).toSet
    div(
      cls := "el-alignment-detail",
      p(cls := "opacity-65 text-xs", child.text <-- axis.map(a => s"Same $a")),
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
              cls   := "danger",
              title := (if members.size == 2 then "Remove this alignment" else s"Remove $name from alignment"),
              disabled <-- canEdit.not
            ) {
              focusAlignment(SourceCommand.RemoveRankAlignmentMember(id, node), current - node, Some(id))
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
            val nodes = selectedNow(state.fullGraphNow()) -- current
            focusAlignment(SourceCommand.MoveToRankAlignment(id, nodes), current ++ nodes, Some(id))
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
    val alignments = graph.sameRankAlignments.toVector
      .sortBy { (id, members) => (members.iterator.map(nodeOrder).minOption.getOrElse(Int.MaxValue), id.value) }
    val matching = alignments.flatMap: (id, memberIds) =>
      val members = memberIds.toVector.sortBy(nodeOrder)
      val label   = LabelSummary.short(graph.groups(id).label.toString)
      val name    = if label.nonEmpty then label else members.headOption.map(nodeLabel(graph, _)).getOrElse("Empty alignment")
      val count   = if members.size == 1 then "1 node" else s"${members.size} nodes"
      Option.when(text.isEmpty || name.toLowerCase.contains(text) || id.value.toLowerCase.contains(text) ||
        memberIds.exists(nodeMatches(graph, _, query))):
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
            span(cls := "el-id ml-auto shrink-0", count),
            onClick --> (_ => active.update(a => if a.contains(id) then None else Some(id)))
          ),
          child.maybe <-- expanded.map(open => Option.when(open)(edit(graph, id, members)))
        )
    if matching.nonEmpty then matching
    else
      Seq(div(
        cls := "px-1.5 py-2 text-xs opacity-65",
        if text.nonEmpty then "No matching alignments." else "Select at least two nodes to add an alignment."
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
              small(cls := "opacity-65", child.text <-- state.fullGraph.map(_.sameRankAlignments.size.toString))
            ),
            label(
              cls   := "flex items-center gap-1.5 text-xs",
              title := "Show guides in the Graphviz dot layout",
              Toggle(state.showLayoutGuides, disabled <-- state.rankGuidesAvailable.not),
              "Show guides"
            )
          ),
          div(
            cls := "overflow-y-auto min-h-0 grow",
            children <-- state.fullGraph.combineWithFn(filter)(rows)
          ),
          div(
            cls := "el-footer flex-none flex items-center justify-end",
            Action(
              child.text <-- axis.map(a => s"Keep in same $a"),
              title := "Select at least two nodes to add an alignment",
              disabled <-- canEdit.combineWithFn(selectedNodes)((edit, nodes) => !edit || nodes.size < 2),
              onClick --> (_ => create())
            )
          )
        )
      case _ =>
        div(cls := "px-1.5 py-2 text-xs opacity-65", "Same-rank alignments are available in DOT.")
  )
