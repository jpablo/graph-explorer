package org.jpablo.graphexplorer.viewer.components.labelEditor

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.formats.dot.{DotText, LabelSyntax, LabelText}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.ViewerState

import scala.annotation.tailrec

/** A [[LabelEditor]] for the diagram of `state`, as the label dialogs use it.
  *
  * The preview uses the graph of the canvas, the Graphviz engine of the
  * canvas, and the dark-color setting of the canvas. A Mermaid diagram has no
  * preview and no HTML error line: Mermaid draws its labels with other shapes,
  * other fonts and other rules for HTML, so a Graphviz drawing would be wrong.
  * For the same reason, a Mermaid label has no tab "Formatted": its tab shows
  * the reason, and the editor shows the source.
  *
  * The tab "Formatted" uses `graph` and `element` for the font of the
  * element (see `LabelPreview.elementFont`) and for the faces of the diagram.
  *
  * @param graph   the graph of the preview; `state.drawnFullGraph` for a
  *                label of the diagram, so that the preview has the look of
  *                the notation (ADR 0006)
  * @param element the element of the label in `graph`
  * @param startCell the cell of a table label where the cursor starts
  */
def DiagramLabelEditor(
    state:    ViewerState,
    text:     Var[LabelText],
    graph:    Signal[ViewerGraph],
    element:  Signal[ElementId],
    onSave:   () => Unit,
    onCancel: () => Unit,
    hint:     String,
    previewAsText: Boolean = false,
    startCell: () => Option[List[Int]] = () => None
): HtmlElement =
  // An external label is never record syntax, also of a record node.
  val syntax = state.currentFormat.combineWithFn(graph, element): (format, g, e) =>
    if previewAsText then LabelSyntax.notRecord(format) else LabelSyntax.of(format, g, e)
  LabelEditor(
    text        = text,
    graph       = graph,
    element     = element,
    render      = dot => state.graphviz.textToSvgOnly(DotText(dot)),
    onSave      = onSave,
    onCancel    = onCancel,
    hint        = hint,
    syntax      = syntax,
    darkColors  = state.diagramDarkColors.signal,
    previewAsText = previewAsText,
    startCell   = startCell
  )

/** The drawing of the stored label `label` as the canvas draws it for
  * `element`, with the Graphviz engine and the dark-color setting of the
  * canvas. The Title row of the Diagram panel shows the title with it.
  *
  * @param label  the title, or an external label with `asText`. The two are
  *               never record syntax. The value has the form of the label.
  * @param asText true draws `label` as an external label: text with the font
  *               of `element` and with no shape. The XLabel row uses it.
  */
def DiagramLabelDrawing(
    state:   ViewerState,
    label:   Signal[AttrValue],
    element: ElementId,
    asText:  Boolean = false
): HtmlElement =
  // The preview reads the text of a Graphviz label, also for a Mermaid diagram. The title of a Mermaid diagram can have
  // a backslash with no escape. Thus the label first gets the stored form of its own format.
  val text = label.combineWithFn(state.currentFormat): (stored, format) =>
    val own = LabelSyntax.notRecord(format)
    LabelSyntax.Plain.toText(own.toLabel(own.toText(stored)))
  LabelEditorParts.preview(
    text,
    // As the canvas: with the look of the notation (ADR 0006).
    state.drawnFullGraph,
    Signal.fromValue(element),
    dot => state.graphviz.textToSvgOnly(DotText(dot)),
    state.diagramDarkColors.signal,
    asText
  )

/** The syntax of the label of `element` in `graph`, a graph of the diagram of `state`, for the current format of the
  * diagram. The label dialogs read and write the label with it.
  */
def labelSyntaxNow(state: ViewerState, graph: ViewerGraph, element: ElementId): LabelSyntax =
  LabelSyntax.of(state.currentFormatNow(), graph, element)

/** The ids of new elements in the label dialogs. */
object NewLabelIds:

  /** A node id that is not in `graph`. */
  def node(graph: ViewerGraph): NodeId =
    NodeId(freeName("gx-new-node", name => graph.nodes.contains(NodeId(name))))

  /** A group id that is not in `graph`. */
  def group(graph: ViewerGraph): GroupId =
    GroupId(freeName("gx-new-group", name => graph.groups.contains(GroupId(name))))

  private def freeName(base: String, taken: String => Boolean): String =
    @tailrec
    def loop(n: Int): String =
      val name = if n == 0 then base else s"$base-$n"
      if taken(name) then loop(n + 1) else name
    loop(0)
