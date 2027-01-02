package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputElement
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.RowSwitch

/** The switch of the columns of a call graph, in the Diagram panel.
  *
  * The columns are metadata, and not an attribute of the source (`DiagramMetadata.columns`). Thus the switch also works
  * on a locked diagram, and the registry of the settings does not have it. It hides when it has no effect (ADR 0005).
  */
object ColumnsRow:
  val name    = "Columns"
  val meaning = "Put each function in the column of its distance from the focus, and hide the arrows that are on no shortest way"

  def apply(state: ViewerState): InputElement =
    InputElement(
      div(
        cls                 := "attr-row",
        dataAttr("gx-attr") := "columns",
        div(cls := "flex items-center justify-start text-nowrap", div(title := meaning, name)),
        span(cls := "attr-value", RowSwitch(state.metadata.columns, name))
      ),
      hidden = state.columnsAvailable.map(!_)
    )
