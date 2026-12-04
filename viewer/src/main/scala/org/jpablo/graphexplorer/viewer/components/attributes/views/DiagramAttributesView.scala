package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.state.ViewerState

/** Attributes for the root graph: the rows of [[KindRows.diagram]], and the section "About".
  *
  * The root graph is itself a group (cluster) but it has some specific attributes.
  */
def DiagramAttributesView(state: ViewerState) =
  div(
    idAttr := "diagram-attributes-view",
    div(cls := "attributes-title flex-none", h2("Diagram")),
    VerticalAttributesView(
      id = "root-graph-attributes",
      rows = KindRows.diagram(state)
    ).amend(cls := "flex-grow"),
    DiagramAboutView(state)
  )
