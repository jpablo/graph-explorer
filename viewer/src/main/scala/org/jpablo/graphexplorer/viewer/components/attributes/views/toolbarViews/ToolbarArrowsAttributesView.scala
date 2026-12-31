package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.KindRows
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttributeId, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.{Context, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState

/** The arrow rows ([[KindRows.arrow]]) as a toolbar. */
def ToolbarArrowsAttributesView(
    state:           ViewerState,
    arrowIds:        Set[ArrowId],
    resetAttributes: Command[Nothing],
    updates:         Var[AttributeUpdates],
    contexts:        Signal[Seq[Context]],
    // The rows with no reset button (`ViewerState.classOnlyRows`).
    classOnly:       Signal[Set[AttributeId]],
    // The values of the notation of the diagram for the selection (ADR 0006).
    look:            Signal[LookValues] = Signal.fromValue(LookValues.none)
) =
  HorizontalAttributesView(
    rows = KindRows.arrow(state, RowBuilder(updates, contexts, Kind.Arrow, look, classOnly), arrowIds),
    resetAll = Some(resetAttributes)
  )
