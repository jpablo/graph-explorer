package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}

/** How the text of a label is read, and thus how a label dialog converts it.
  *
  * The dialog, the preview and the save must use one rule. With the rule of a Mermaid label, a Graphviz label loses its
  * escapes: `a\lb` becomes `a\\lb`, and Graphviz then draws one line.
  *
  * HTML-like markup is the same in the label and in the dialog, for each syntax: the `<...>` form of DOT keeps real
  * line breaks, and an escape would change the markup.
  */
enum LabelSyntax derives CanEqual:
  /** A Graphviz label that is not a record. The dialog shows each escape (`\l`, `\N`, `\\`, …) as it is in the source,
    * and `\n` as a line break.
    */
  case Plain

  /** The whole label of a record node. The dialog shows its fields, ports and escapes as the record parser reads them,
    * and `\n` as a line break.
    */
  case Record

  /** The label of a Mermaid diagram. A backslash is a character of the text, because Mermaid draws `\l` as text. The
    * stored label has the DOT form, so `\\` is one backslash, and `\n` is a line break.
    */
  case Mermaid

  /** The text that a dialog shows for the stored label `label` (DOT -> UI). */
  def toText(label: String): String =
    if HtmlLabels.isHtml(label) then label
    else
      this match
        case Plain   => TextUtils.showEscapes(label, keepsControls = true)
        case Record  => RecordTree.displayLabel(label)
        case Mermaid => TextUtils.unescape(label)

  /** The label that a dialog stores for its text `text` (UI -> DOT). */
  def toLabel(text: String): AttrValue =
    if HtmlLabels.isHtml(text) then AttrValue(AttrEq(text, true))
    else
      this match
        case Plain   => AttrValue(TextUtils.storeEscapes(text, keepsControls = true))
        case Record  => AttrValue(RecordTree.storedLabel(text))
        case Mermaid => AttrValue(TextUtils.escape(text))

object LabelSyntax:

  /** The syntax of the `label` of `element` in `graph`, the graph of a diagram in `format`.
    *
    * Only Graphviz reads record syntax. A Mermaid node can keep the DOT shape `record`, but Mermaid draws its label as
    * plain text.
    *
    * `graph` is the graph that the canvas draws, because a notation can give the shape (ADR 0006).
    */
  def of(format: DiagramFormat, graph: ViewerGraph, element: ElementId): LabelSyntax =
    element match
      case id: NodeId if format == DiagramFormat.DOT && graph.isRecordNode(id) => Record
      case _                                                                   => notRecord(format)

  /** The syntax of a label that is never a record, in a diagram in `format`: the label of an arrow or a group, the title,
    * and each external label (`xlabel`), also of a record node.
    */
  def notRecord(format: DiagramFormat): LabelSyntax =
    format match
      case DiagramFormat.DOT => Plain
      // The app has no graph of a PlantUML source, and thus no label of it.
      case DiagramFormat.Mermaid | DiagramFormat.PlantUML => Mermaid
