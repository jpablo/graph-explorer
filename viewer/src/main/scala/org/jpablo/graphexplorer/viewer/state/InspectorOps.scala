package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.gxcore.patch.{DefaultPlace, SourcePlaces}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.graph.DefaultTarget
import org.jpablo.graphexplorer.viewer.inspector.{Focus, FocusPath}
import org.jpablo.graphexplorer.viewer.models.ElementIds

/** The part of the focus that the inspector shows. Only the diagram and a group of a DOT source have the defaults. */
enum InspectorPart derives CanEqual:
  /** The values of the focus itself. */
  case Values

  /** The values of the `index`-th default statement of the kind `target` in the focus. */
  case Defaults(target: DefaultTarget, index: Int = 0)

/** The state of the inspector (design D5 in `docs/structure-editor/analysis.md`): the focus and its path.
  *
  * The focus follows the selection of the canvas. Thus the canvas, the selection toolbar and the inspector show the
  * same elements. A move up the path selects the step on the canvas, and the steps below it stay in the path
  * ([[FocusPath.follow]]).
  */
trait InspectorOps:
  self: ViewerState =>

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

    /** The part that the person opened, and the focus where they opened it. Another focus shows its own values. */
    private val opened = Var[(Focus, InspectorPart)]((Focus.Diagram, InspectorPart.Values))

    /** The part of `focus` that the inspector shows. */
    def part(focus: Focus): Signal[InspectorPart] =
      opened.signal
        .combineWithFn(currentFormat): (o, format) =>
          if o._1 == focus && format == DiagramFormat.DOT then o._2 else InspectorPart.Values
        .distinct

    def open(focus: Focus, part: InspectorPart): Unit = opened.set(focus -> part)

    /** Moves the focus to the scope of the default statement `place`, and opens its values. */
    def openDefault(place: DefaultPlace): Unit =
      val scope = place.scope.fold(Focus.Diagram)(Focus.Element(_))
      open(scope, InspectorPart.Defaults(place.target, place.index))
      moveTo(scope)

    /** Opens the source, with the text that writes the focus selected. */
    def showInSource(focus: Focus): Unit =
      val id = focus match
        case Focus.Element(id)                => Some(id)
        case Focus.Diagram | Focus.Several(_) => None
      SourcePlaces.of(sourceText.now(), fullGraphNow(), id) match
        case Some(span) => self.showInSource(span)
        case None       => writeSource()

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

