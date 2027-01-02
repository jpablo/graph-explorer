package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

/** A step that changes the look of a complete Graphviz drawing, after all the layout work.
  *
  * The engines draw as Graphviz does. An extension of the app that needs the final drawing is a finish step: it reads
  * the drawn elements, and it changes only how they look. `GraphvizRenderer` runs the steps one time for each drawing,
  * for each engine and for the free layout, on the canvas and in the library.
  *
  * The rules for a step:
  *   - It decides from the graph whether it has work. With no work, it returns `drawn` and it changes no element of the
  *     SVG. Thus a diagram that does not ask for the step has the same drawing as before.
  *   - It does not move a node, a group or an end of an arrow. The positions of the drawing stay correct: a step that
  *     gives an arrow a new path also gives its new control points.
  *   - It changes an arrow path only through [[ArrowPath]]. Thus the tools and the next steps read the full path.
  *
  * To add a step, add it to [[FinishStep.all]]. To add a look of the crossings (for example a bridge), add a case to
  * `Crossings`: the compiler then shows the match in [[CrossingStep]].
  */
trait FinishStep:

  /** The drawing of `graph` with this step. The step can change the SVG of `drawn` in place. */
  def applyTo(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions

object FinishStep:

  /** The steps, in their order. The fans give an arrow a new path, so they come before the gaps. */
  val all: Vector[FinishStep] = Vector(FanStep, CrossingStep)

  /** The drawing of `graph` with each step. */
  def applyAll(drawn: SvgWithPositions, graph: ViewerGraph): SvgWithPositions =
    all.foldLeft(drawn)((d, step) => step.applyTo(d, graph))
