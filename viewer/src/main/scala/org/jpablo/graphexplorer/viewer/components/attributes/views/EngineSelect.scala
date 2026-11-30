package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, combineDefaultString}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.models.AttrStatus.Single
import org.jpablo.graphexplorer.viewer.settings.EngineRow
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{SelectBox, SelectVariant}

/** The Engine row of the Diagram panel, with the choice "Manual" (ADR 0004).
  *
  * The engines of Graphviz are values of the `layout` attribute in the source. "Manual" is not: it is a mode that the
  * layout file stores. "Manual" sets the mode and freezes the places of the drawn nodes (Freeze), also on an empty
  * diagram. The select shows "Manual" while the diagram is in the manual mode, and the engine of the source in each
  * other case.
  *
  * A different choice on a manual diagram leaves the mode and removes the positions (Arrange), and then writes the
  * engine. When the source already has that engine, the source does not change.
  */
object EngineSelect:
  val manual = "manual"
  val auto   = "auto"

  private val manualTitle = "Keep each node at its place. Then a drag moves a node, and a drag on an arrow bends it."

  /** The cell of the Engine row. `row` is the row of the `layout` attribute.
    *
    * The row offers "Manual", and then the engines of Graphviz or "Automatic". The rule of the registry decides
    * (`EngineRow.offersEngines`, ADR 0005): the engines show only for a DOT source that Graphviz draws. Mermaid, the 3D
    * view and a Mermaid flowchart (it does not keep an engine) get "Automatic": the drawer places each node.
    */
  def cell(state: ViewerState, row: InputAttribute): HtmlElement =
    div(
      cls := "contents",
      child <-- state.diagramContexts.map(EngineRow.offersEngines).distinct.map: engines =>
        if engines then graphviz(state, row) else automatic(state)
    )

  /** The select with "Manual" and the engines of Graphviz. */
  private def graphviz(state: ViewerState, row: InputAttribute): HtmlElement =
    val shown = state.hasFreeLayout.combineWith(row.combineDefaultString).map: (free, engine) =>
      if free then manual else engine
    SelectBox(
      SelectVariant.xs,
      cls   := "gx-engine-select",
      title := "The layout engine",
      // Manual is first, and a line puts it apart from the engines: it is a mode, not an engine.
      option("Manual", value := manual, title := manualTitle),
      hr(),
      row.options.map(o => option(o.name, value := o.value.toString)),
      controlled(
        value <-- shown,
        onChange.mapToValue --> { picked =>
          if picked == manual then state.freezeLayout()
          else
            if state.hasFreeLayoutNow then state.arrangeLayout()
            val engine = row.inputVar.now().getOrElse(Layout.default).toString
            if picked != engine then row.inputVar.set(Single(AttrValue(picked)))
        }
      )
    )

  /** The select with "Manual" and "Automatic": the drawer places the nodes, or the person does. */
  private def automatic(state: ViewerState): HtmlElement =
    SelectBox(
      SelectVariant.xs,
      cls   := "gx-engine-select",
      title := "The layout engine",
      // The same order as the select of the engines: Manual, a line, and the automatic layout.
      option("Manual", value := manual, title := manualTitle),
      hr(),
      option("Automatic", value := auto, title := "The renderer places each node"),
      controlled(
        value <-- state.hasFreeLayout.map(free => if free then manual else auto),
        onChange.mapToValue --> { picked =>
          if picked == manual then state.freezeLayout()
          else if state.hasFreeLayoutNow then state.arrangeLayout()
        }
      )
    )
