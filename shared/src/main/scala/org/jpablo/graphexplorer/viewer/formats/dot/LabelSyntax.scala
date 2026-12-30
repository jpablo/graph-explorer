package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}

/** How Graphviz reads the text of a label, and thus how a label dialog converts it.
  *
  * The dialog, the preview and the save must use one rule. A record label with the rule of a plain label loses text:
  * `\<` becomes `\\<`, and the record parser then reads a port.
  *
  * HTML-like markup is the same in the label and in the dialog, for each syntax: the `<...>` form of DOT keeps real
  * line breaks, and an escape would change the markup.
  */
enum LabelSyntax derives CanEqual:
  /** Text with line breaks. The dialog shows a backslash of the drawing as one backslash. */
  case Plain

  /** The whole label of a record node. The dialog shows its fields, ports and escapes as the record parser reads them. */
  case Record

  /** The text that a dialog shows for the stored label `label` (DOT -> UI). */
  def toText(label: String): String =
    if HtmlLabels.isHtml(label) then label
    else
      this match
        case Plain  => TextUtils.unescape(label)
        case Record => RecordTree.displayLabel(label)

  /** The label that a dialog stores for its text `text` (UI -> DOT). */
  def toLabel(text: String): AttrValue =
    if HtmlLabels.isHtml(text) then AttrValue(AttrEq(text, true))
    else
      this match
        case Plain  => AttrValue(TextUtils.escape(text))
        case Record => AttrValue(RecordTree.storedLabel(text))

object LabelSyntax:

  /** The syntax of the `label` of `element` in `graph`. Only the label of a record node is record syntax. An `xlabel` is
    * always `Plain`, also on a record node.
    *
    * `graph` is the graph that the canvas draws, because a notation can give the shape (ADR 0006).
    */
  def of(graph: ViewerGraph, element: ElementId): LabelSyntax =
    element match
      case id: NodeId if graph.isRecordNode(id) => Record
      case _                                    => Plain
