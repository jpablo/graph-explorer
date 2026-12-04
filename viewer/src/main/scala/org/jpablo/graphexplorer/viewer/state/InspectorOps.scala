package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.viewer.inspector.{Focus, FocusPath}
import org.jpablo.graphexplorer.viewer.models.ElementIds

/** The state of the inspector (design D5 in `docs/structure-editor/analysis.md`): the focus and its path.
  *
  * The focus follows the selection of the canvas. Thus the canvas, the selection toolbar and the inspector show the
  * same elements. A move up the path selects the step on the canvas, and the steps below it stay in the path
  * ([[FocusPath.follow]]).
  */
trait InspectorOps:
  this: ViewerState =>

  object inspector:

    /** The path of the inspector. It changes with the selection and with the graph. A box of a collapsed group counts
      * as its group.
      */
    lazy val path: Signal[FocusPath] =
      selection.signal
        .combineWithFn(fullGraph, visibleGraph)((sel, full, visible) => (visible.resolveProxies(sel).ids.toSet, full))
        .scanLeft((selected, graph) => FocusPath.follow(graph, FocusPath.diagram, selected)):
          case (current, (selected, graph)) => FocusPath.follow(graph, current, selected)
        .distinct

    /** The focus. It changes only when the person selects another element, not at each edit. */
    lazy val focus: Signal[Focus] = path.map(_.focus).distinct

    /** The steps of the path, with their names, for the view. */
    lazy val crumbs: Signal[Vector[FocusPath.Crumb]] =
      path.combineWithFn(fullGraph)((p, g) => p.crumbs(g)).distinct

    /** Moves the focus to `step`: the canvas selects the elements of the step. The diagram has no element, so a move
      * to the diagram clears the selection.
      */
    def moveTo(step: Focus): Unit =
      step match
        case Focus.Diagram => selection.clear()
        case other         => selection.set(ElementIds(other.elementIds.map(renderedId)))

    /** Removes the values of the elements of `focus`, except the label (`ResetAttributes`). On a DOT source the edit
      * changes only the text of the statements of the elements (design D2). The diagram has no reset.
      */
    def reset(focus: Focus): Unit =
      val targets = editTargets(ElementIds(focus.elementIds))
      if targets.nonEmpty then runAttributeCommand(SourceCommand.ResetAttributes(targets.ids.toSet))

