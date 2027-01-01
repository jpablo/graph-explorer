package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.backends.RenderState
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

  /** The render of a correct source ended with no drawing. `cause` tells why, when the renderer knows it. */
  case NoDrawing(cause: Option[String])

private[svgCanvas] object CanvasGap:

  /** The cause, from the last parse that ended and the state of the render. None when the canvas shows something, when a
    * render is not complete, or when the source has an error: the source panel shows that error.
    */
  def of(status: DiagramLoadStatus, graph: ViewerGraph, hidden: HiddenElements, render: RenderState): Option[CanvasGap] =
    (status, render) match
      case (DiagramLoadStatus.Ready, _) if graph.nodes.isEmpty                             => Some(NoNodes)
      case (DiagramLoadStatus.Ready, _) if graph.nodeIds.forall(id => hidden.contains(id)) => Some(AllHidden)
      case (DiagramLoadStatus.Ready | DiagramLoadStatus.RenderOnly(_), RenderState.NoDrawing(cause)) =>
        Some(NoDrawing(cause))
      case _ => None

  /** The cause after a change, from the cause before it.
    *
    * While a parse runs, the cause stays. After a render with no drawing, its cause also stays while the next render
    * runs. Thus the hint does not flash at each change of a source whose layout fails.
    */
  def next(
      last:   Option[CanvasGap],
      status: DiagramLoadStatus,
      graph:  ViewerGraph,
      hidden: HiddenElements,
      render: RenderState
  ): Option[CanvasGap] =
    (status, render, last) match
      case (DiagramLoadStatus.Loading, _, _) => last
      case (DiagramLoadStatus.Ready | DiagramLoadStatus.RenderOnly(_), RenderState.Pending(None), Some(NoDrawing(_))) =>
        of(status, graph, hidden, render).orElse(last)
      case _ => of(status, graph, hidden, render)

  /** The cause that the canvas shows. The 3D scene does not use the render, so a render with no drawing leaves no gap
    * in it.
    */
  def shown(gap: Option[CanvasGap], in3D: Boolean): Option[CanvasGap] =
    gap.filter:
      case NoDrawing(_)        => !in3D
      case NoNodes | AllHidden => true

/** The hint on a canvas that shows no element: how to start, how to get the elements back, or why there is no drawing.
  *
  * The hint takes no pointer events, but its buttons do. Thus a drop, a paste, a pan and a click on the canvas work as
  * on each other canvas. The hint does not flash at each change (see [[CanvasGap.next]]).
  */
private[svgCanvas] def EmptyCanvas(state: ViewerState, commands: Commands): Modifier[HtmlElement] =
  val gap: Signal[Option[CanvasGap]] =
    state.loadStatus.signal
      .combineWith(state.fullGraph, state.hiddenElements.signal, state.renderState)
      .scanLeft((status, graph, hidden, render) => CanvasGap.of(status, graph, hidden, render)):
        case (last, (status, graph, hidden, render)) => CanvasGap.next(last, status, graph, hidden, render)
      .combineWithFn(state.view3DActive)(CanvasGap.shown)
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
      case CanvasGap.NoDrawing(cause) =>
        EmptyState("bi-exclamation-triangle", "This diagram did not draw", RenderState.noDrawingText(cause))(
          EmptyStep("bi-code-slash", "Open the source", None)(state.writeSource())
        )
    content.amend(idAttr := "canvas-empty"))
