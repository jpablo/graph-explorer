package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.KindRows
import org.jpablo.graphexplorer.viewer.graph.RowSources
import org.jpablo.graphexplorer.viewer.models.AttributeUpdates
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.{Context, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState

/** The node rows ([[KindRows.node]]) as a toolbar. */
def ToolbarNodesAttributesView(
    state:           ViewerState,
    resetAttributes: Command[Nothing],
    updates:         Var[AttributeUpdates],
    contexts:        Signal[Seq[Context]],
    // The source of the value of each row (`ViewerState.rowSources`).
    sources:         Signal[RowSources],
    // The values of the notation of the diagram for the selection (ADR 0006).
    look:            Signal[LookValues] = Signal.fromValue(LookValues.none)
) =
  HorizontalAttributesView(
    rows = KindRows.node(state, RowBuilder(updates, contexts, Kind.Node, look, sources)),
    // Reset-everything sits at the far end, not first. Leading the bar with a destructive
    // action put it where the eye lands and where a control belongs; the per-attribute
    // dots handle the common case of undoing one thing.
    resetAll = Some(resetAttributes)
  )
