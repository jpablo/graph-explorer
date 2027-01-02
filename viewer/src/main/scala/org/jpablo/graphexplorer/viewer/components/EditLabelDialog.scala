package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.toRawText
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSyntax, LabelText}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, XLabel}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraphElements
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.components.labelEditor.{DiagramLabelEditor, labelSyntaxNow}
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{Dialog, PrimaryAction, QuietAction}

def EditLabelDialog(state: ViewerState) =
  // The label that the canvas draws, when it can differ from the `label` attribute. A node with no `label` shows its
  // name, and a Mermaid group with no `label` shows its id. None for an arrow, for a group with a label and for a DOT
  // group: a DOT group never shows its id. The box of a collapsed group counts as the group.
  def drawnLabel(elementIds: ElementIds): Option[AttrValue] =
    val graph = state.fullGraphNow()
    state.editTargets(elementIds).ids.headOption.flatMap:
      case id: NodeId => graph.getNode(id).map(_.drawnLabel(graph.elements.defaultNodeAttributes))
      case id: GroupId if state.currentFormatNow() == DiagramFormat.Mermaid =>
        Option.unless(graph.getAttributesById(id).contains(Label.attrId))(HtmlLabels.labelValue(id.value, html = false))
      case _ => None

  // The read gives the drawn label, and a write goes to the `label` attribute as it is.
  def elementLabelVar(elementId: ElementId): Var[LabelText] =
    val elementIds = ElementIds(Set(elementId))
    val labelVar   = RowBuilder.simpleInputVar(Label.attrId, state.elementAttributesUpdates(elementIds))
    // The shape as the canvas draws it, as for the preview: a notation can give it (ADR 0006).
    val syntax = labelSyntaxNow(state, Notation.drawn(state.fullGraphNow()), elementId)
    toRawText(labelVar.bimap(own => drawnLabel(elementIds).fold(own)(AttrStatus.Single(_)))(identity), "", syntax)

  // The dialog shows only while an element is in `editingElementV`. The
  // empty node id is for the closed dialog, which shows no preview.
  LabelDialog(
    state     = state,
    domId     = "edit-label-dialog",
    heading   = "Edit Label",
    open      = state.editingElementV.signal.map(_.isDefined),
    close     = () =>
      state.editingElementV.set(None)
      state.labelStartCell.set(None),
    labelVar  = () => state.editingElementV.now().map(elementLabelVar),
    element   = state.editingElementV.signal.map(_.getOrElse(NodeId(""))),
    hint      = "Enter label text...",
    // A double-click on a cell of an HTML table puts the cursor in that cell.
    startCell = () => state.labelStartCell.now()
  )

/** The dialog of the title of the diagram: the `label` of the root graph.
  *
  * The Title row of the Diagram panel opens it (`editingTitleV`). The panel is
  * too narrow for the label editor, so the editor is in a dialog, as the
  * label of a node is. The preview draws the title with the font of the graph.
  */
def EditTitleDialog(state: ViewerState) =
  LabelDialog(
    state    = state,
    domId    = "edit-title-dialog",
    heading  = "Edit Title",
    open     = state.editingTitleV.signal,
    close    = () => state.editingTitleV.set(false),
    labelVar = () =>
      val syntax = LabelSyntax.title(state.currentFormatNow())
      Some(toRawText(RowBuilder.simpleInputVar(Label.attrId, state.diagramAttributesUpdates), "", syntax)),
    // A group that is not in the graph gets the font of the graph (`LabelPreview.elementFont`).
    element  = Signal.fromValue(ViewerGraphElements.defaultRootId),
    hint     = "Enter the title...",
    syntax   = Some(state.currentFormat.map(LabelSyntax.title))
  )

/** The dialog of the external label (`xlabel`) of a node or an arrow.
  *
  * The XLabel row of the "More attributes" card opens it (`editingXLabelV`).
  * The preview draws the label as the canvas does: as text with the font of
  * the element, outside of the element and with no shape.
  */
def EditXLabelDialog(state: ViewerState) =
  def xlabelVar(elementId: ElementId): Var[LabelText] =
    val attrUpdates = state.elementAttributesUpdates(ElementIds(Set(elementId)))
    toRawText(RowBuilder.simpleInputVar(XLabel.attrId, attrUpdates), "", LabelSyntax.notRecord(state.currentFormatNow()))

  LabelDialog(
    state         = state,
    domId         = "edit-xlabel-dialog",
    heading       = "Edit External Label",
    open          = state.editingXLabelV.signal.map(_.isDefined),
    close         = () => state.editingXLabelV.set(None),
    labelVar      = () => state.editingXLabelV.now().map(xlabelVar),
    element       = state.editingXLabelV.signal.map(_.getOrElse(NodeId(""))),
    hint          = "Enter the external label...",
    previewAsText = true
  )

/** A modal dialog with the label editor for one label.
  *
  * @param open     true while the dialog shows
  * @param close    closes the dialog
  * @param labelVar the label text of the dialog with the form of the label, while the dialog is open. The open and the
  *                 save each call it, so the text has the syntax of the current format.
  * @param element  the element of the label, for the preview and the font
  * @param syntax   see [[DiagramLabelEditor]]
  */
private def LabelDialog(
    state:    ViewerState,
    domId:    String,
    heading:  String,
    open:     Signal[Boolean],
    close:    () => Unit,
    labelVar: () => Option[Var[LabelText]],
    element:  Signal[ElementId],
    hint:     String,
    previewAsText: Boolean = false,
    startCell: () => Option[List[Int]] = () => None,
    syntax:   Option[Signal[LabelSyntax]] = None
) =
  val modalText: Var[LabelText] = Var(LabelText.empty)

  // An OK with no change writes nothing. A write of the same text can add a value that the source did not have, for
  // example `label=""`, and under a notation (ADR 0006) that value replaces the label of the look.
  def saveAndClose(): Unit =
    labelVar().foreach: label =>
      val text = modalText.now()
      if text != label.now() then label.set(text)
    close()

  // The preview draws the element as the canvas draws it: with the look of the notation (ADR 0006). The dialog
  // writes only to the source, through `labelVar`.
  def labelEditor = DiagramLabelEditor(
    state    = state,
    text     = modalText,
    graph    = state.drawnFullGraph,
    element  = element,
    onSave   = () => saveAndClose(),
    onCancel = () => close(),
    hint     = hint,
    previewAsText = previewAsText,
    startCell = startCell,
    syntax   = syntax
  )

  div(
    idAttr := domId,
    child(
      Dialog(onDismiss = () => close())(
        // --- contents ---
        div(
          h3(cls := "font-bold text-md mb-2", heading),
          labelEditor
        ),
        // --- State Synchronization ---
        // Update modalText when the dialog opens. The signal, not its changes:
        // the dialog mounts after `open` is true, and the mount gives the value.
        open.map(isOpen => if isOpen then labelVar().fold(LabelText.empty)(_.now()) else LabelText.empty) --> modalText,
        // Makes sure the focus is restored to CanvasContainer after the dialog is closed
        open --> { isOpen =>
          if !isOpen then
            state.canvasContainerFocus.emit(true)
        }
      )(
        // --- actions ---
        div(
          cls := "flex justify-end gap-2 mt-2", // Added gap and margin-top
          // Cancel recedes: it was a filled, outlined button standing beside the
          // primary, so the dialog offered two equally weighted ways out.
          QuietAction("Cancel", onClick --> close()),
          PrimaryAction("Ok", onClick --> saveAndClose())
        )
      )
    ) <-- open
  )
