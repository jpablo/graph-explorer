package org.jpablo.graphexplorer.viewer.formats.dot

import org.jpablo.graphexplorer.graphviz.html.HtmlParser
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLabelText
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}

/** The text of a label in a dialog or in a text box, with the form of the label (see [[HtmlLabels]]).
  *
  * The text alone does not give the form: `Map<b> k` can be the text of a string, and `hello` can be the text of an
  * HTML-like label. Thus the text and the form stay together from the stored label to the stored label.
  *
  * @param html true for an HTML-like label, false for a string
  */
final case class LabelText(text: String, html: Boolean) derives CanEqual

object LabelText:

  /** The text of no label. It is a string, because Graphviz reports a syntax error for `label=<>`. */
  val empty: LabelText = LabelText("", html = false)

/** How the text of a label is read, and thus how a label dialog converts it.
  *
  * The dialog, the preview and the save must use one rule. With the rule of a Mermaid label, a Graphviz label loses its
  * escapes: `a\lb` becomes `a\\lb`, and Graphviz then draws one line.
  *
  * The text of an HTML-like Graphviz label ([[Plain]] and [[Record]]) is the same in the label and in the dialog: the
  * `<...>` form of DOT keeps real line breaks, and an escape would change the markup. A Mermaid source has no such form.
  * The Mermaid reader and printer convert the text of each label, also with markup, so the dialog converts it too.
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

  /** The label of a Mermaid diagram. A backslash is a character of the text, because Mermaid draws `\l` as text. A line
    * break is a real line break in the dialog, also in a label with markup. The stored label is the label that the
    * Mermaid reader gives for the same text: [[MermaidLabelText]] has the one rule for the two.
    */
  case Mermaid

  /** The title of a Mermaid diagram. A backslash is a character of the text, and `\n` of the stored title is a line
    * break. The title is always a string, because Mermaid draws its tags as text, also `<br/>`. The Mermaid reader gives
    * the same form.
    */
  case MermaidTitle

  /** True when Graphviz draws the label. Only then a dialog can show the preview and the error of the markup. */
  def isGraphviz: Boolean =
    this match
      case Plain | Record         => true
      case Mermaid | MermaidTitle => false

  /** The text that a dialog shows for the stored label `label` (DOT -> UI). It has the form of `label`, but a
    * [[MermaidTitle]] is always a string.
    */
  def toText(label: AttrValue): LabelText =
    val stored = label.toString
    val html   = HtmlLabels.isHtml(label)
    this match
      case Plain | Record if html => LabelText(stored, html)
      case Plain                  => LabelText(TextUtils.showEscapes(stored, keepsControls = true), html)
      case Record                 => LabelText(RecordTree.displayLabel(stored), html)
      case Mermaid                => LabelText(MermaidLabelText.dialogText(stored), html)
      case MermaidTitle           => LabelText(TextUtils.unescape(stored), html = false)

  /** The label that a dialog stores for its text `label` (UI -> DOT). It has the form of `label`, but a
    * [[MermaidTitle]] is always a string.
    */
  def toLabel(label: LabelText): AttrValue =
    this match
      case Plain | Record if label.html => HtmlLabels.labelValue(label.text, label.html)
      case Plain        => HtmlLabels.labelValue(TextUtils.storeEscapes(label.text, keepsControls = true), label.html)
      case Record       => HtmlLabels.labelValue(RecordTree.storedLabel(label.text), label.html)
      case Mermaid      => HtmlLabels.labelValue(MermaidLabelText.toStored(label.text, label.html), label.html)
      case MermaidTitle => HtmlLabels.labelValue(TextUtils.escape(label.text), html = false)

  /** The text `text` that a person typed, with its form. The label dialogs and the text boxes of a label use this rule.
    *
    *   - An empty text is a string (see [[LabelText.empty]]). A blank text is also a string, because Graphviz
    *     refuses an HTML-like label with only line breaks.
    *   - When the content of `base` does not agree with the form of `base`, the content is no guide for this label. The
    *     text then keeps the form of `base`. Examples are the string `Map<b> k` and the HTML-like label `<hello>`.
    *   - Else the content gives the form. Thus typed markup in a plain label makes an HTML-like label, and markup with
    *     no tag left becomes a string.
    *
    * In a Mermaid diagram, the content always gives the form. But the title is always a string.
    *
    * @param base the label at the START of the edit, not after the last key. A person can delete the `b` of the string
    *             `Map<b> k` and type it again. With the last key as `base`, that string becomes an HTML-like label.
    *             [[LabelText.empty]] when there is no label.
    */
  def typed(text: String, base: LabelText): LabelText =
    val contentIsGuide = !isGraphviz || looksHtml(base.text) == base.html
    val html =
      if text.isBlank then false
      else if contentIsGuide then looksHtml(text)
      else base.html
    LabelText(text, html)

  /** The content check for a typed text. A port of a record can have the name of a tag: `<a> x | <b> y`. Thus the text
    * of a record is markup only when its tags also make a correct HTML-like label. In a Mermaid label, `<br/>` alone is
    * not markup.
    */
  private def looksHtml(text: String): Boolean =
    this match
      case Plain        => HtmlLabels.isHtml(text)
      case Record       => HtmlLabels.isHtml(text) && HtmlParser.parseOrError(text).isRight
      case Mermaid      => MermaidLabelText.isMarkup(text)
      case MermaidTitle => false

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

  /** The syntax of a label that is never a record, in a diagram in `format`: the label of an arrow or a group, and each
    * external label (`xlabel`), also of a record node. For the title, see [[title]].
    */
  def notRecord(format: DiagramFormat): LabelSyntax =
    format match
      case DiagramFormat.DOT => Plain
      // The app has no graph of a PlantUML source, and thus no label of it.
      case DiagramFormat.Mermaid | DiagramFormat.PlantUML => Mermaid

  /** The syntax of the title of a diagram in `format`. */
  def title(format: DiagramFormat): LabelSyntax =
    format match
      case DiagramFormat.DOT                              => Plain
      case DiagramFormat.Mermaid | DiagramFormat.PlantUML => MermaidTitle
