package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.state.ViewerState

/** Resolves the diagram-level attributes view for a given format.
  *
  * This keeps `RightPanel` (and any other consumer) free of per-format `match`es. The mapping lives
  * here, in the views layer, rather than on `Renderer`: the views need the full `ViewerState`,
  * and pushing them onto the backend would make the backend layer depend on the orchestrator/UI it
  * sits below. Adding a format means adding its view and one case here — the exhaustive match makes
  * a missing mapping a COMPILE error (-Xfatal-warnings), so it cannot drift from the enum.
  */
object DiagramAttributesViews:

  /** The Diagram panel. Each format gets the same panel: the panel follows the drawer, not the source language, and
    * each row hides when it has no effect (ADR 0005). A render-only diagram hides each row for a structural reason.
    */
  def forFormat(format: DiagramFormat, state: ViewerState): HtmlElement =
    format match
      case DiagramFormat.DOT | DiagramFormat.Mermaid | DiagramFormat.PlantUML => DiagramAttributesView(state)
