package org.jpablo.graphexplorer.gxcore.patch

import org.jpablo.graphexplorer.graphviz.dotlang.{CstParser, Span}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, GroupId, NodeId}

/** Where a DOT text writes an element, for the action "Show in source". */
object SourcePlaces:

  /** The text that writes the element `id`, or the start of the graph when `id` is None.
    *
    *   - A node: its first statement with attributes, else its first statement, else the first place with its name.
    *   - An arrow: its statement. A statement can write more than one arrow.
    *   - A group or the diagram: the text up to its `{`.
    *
    * None when the text has no parse, or when the text and the graph do not agree.
    */
  def of(text: String, graph: ViewerGraph, id: Option[ElementId]): Option[Span] =
    CstParser.parse(text).toOption.flatMap: cst =>
      val index   = DotIndex(cst)
      val planner = DotPatches.Planner(cst, index, graph)
      try
        id match
          case None => Some(Span(planner.lineStart(cst.body.open), cst.body.open + 1))
          case Some(node: NodeId) =>
            val own = index.mentions.getOrElse(node.value, Vector.empty).map(_.stmt)
            own.find(_.lists.nonEmpty).orElse(own.headOption).map(_.span).orElse(index.firstRef.get(node.value).map(_.span))
          case Some(arrow: ArrowId) => Some(index.edges(planner.edgeOf(arrow)).first.stmt.span)
          case Some(group: GroupId) =>
            val scope = planner.scopeOf(group)
            Some(Span(scope.start, scope.bodies.head.open + 1))
      catch case _: DotPatches.Refused => None
