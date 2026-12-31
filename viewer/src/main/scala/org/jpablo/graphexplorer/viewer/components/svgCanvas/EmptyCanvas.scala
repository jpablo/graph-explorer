package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.{Command, Commands}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, HiddenElements, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{EmptyState, EmptyStep}

/** The cause of a canvas that shows no element. */
private[svgCanvas] enum CanvasGap derives CanEqual:

  /** The diagram has no node. */
  case NoNodes

  /** The diagram has nodes, and each of them is hidden. */
  case AllHidden

private[svgCanvas] object CanvasGap:

  /** The cause, from the last parse that ended. None when the canvas shows something, or when the app does not know the
    * elements: a source with an error, or a kind of diagram with no graph.
    */
  def of(status: DiagramLoadStatus, graph: ViewerGraph, hidden: HiddenElements): Option[CanvasGap] =
    status match
      case DiagramLoadStatus.Ready if graph.nodes.isEmpty                       => Some(NoNodes)
      case DiagramLoadStatus.Ready if graph.nodeIds.forall(id => hidden.contains(id)) => Some(AllHidden)
      case _                                                                    => None

/** The hint on a canvas that shows no element: how to start, or how to get the elements back.
  *
  * The hint takes no pointer events, but its buttons do. Thus a drop, a paste, a pan and a click on the canvas work as
  * on each other canvas. While a parse runs, the hint keeps its state, so that it does not flash at each change.
  */
private[svgCanvas] def EmptyCanvas(state: ViewerState, commands: Commands): Modifier[HtmlElement] =
  val gap: Signal[Option[CanvasGap]] =
    state.loadStatus.signal
      .combineWith(state.fullGraph, state.hiddenElements.signal)
      .scanLeft((status, graph, hidden) => CanvasGap.of(status, graph, hidden)):
        case (last, (DiagramLoadStatus.Loading, _, _)) => last
        case (_, (status, graph, hidden))              => CanvasGap.of(status, graph, hidden)
      .distinct

  def step(command: Command[Any], label: String) =
    EmptyStep(command.icon.getOrElse("bi-dot"), label, command.shortcut.map(_.text()))(command.execute())

  child.maybe <-- gap.map(_.map: gap =>
    val content = gap match
      case CanvasGap.NoNodes =>
        EmptyState("bi-diagram-3", "This diagram is empty", "Start in one of these ways.")(
          step(commands.all.newNode, "Add a node"),
          step(commands.all.pasteDiagram, "Paste a diagram"),
          EmptyStep("bi-code-slash", "Write the source", None)(state.writeSource())
        )
      case CanvasGap.AllHidden =>
        EmptyState("bi-eye-slash", "All the elements are hidden", "They are in the diagram, but not on the canvas.")(
          step(commands.all.showAll, "Show all the elements")
        )
    content.amend(idAttr := "canvas-empty"))
