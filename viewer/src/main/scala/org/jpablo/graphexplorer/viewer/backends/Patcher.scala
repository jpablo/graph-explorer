package org.jpablo.graphexplorer.viewer.backends

import org.jpablo.graphexplorer.gxcore.patch.{Fallback, Planned}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

/** The part that writes an attribute edit as a small change of the source text (design D2). It is a part of a
  * language, as the [[Extractor]] and the [[Printer]] of ADR 0002 are.
  *
  * A [[Printer]] writes the whole text again. A patcher changes only the text of the statements that the edit
  * touches. The comments, the order of the statements, the quotes and the spaces stay. When the patcher gives no
  * patch, the caller uses the printer, with the rule of lossy edits.
  */
trait Patcher:
  /** The language of the text that this patcher changes. */
  def format: DiagramFormat

  /** The graph of `text`, in the parse that the viewer uses, or the reason for no graph. It has no Future, because an edit
    * changes the text and the graph in one step.
    */
  def parse(text: String): Either[String, ViewerGraph]

  /** The patch that changes `text` to a text whose parse agrees with `after`, or the reason for no patch.
    *
    * @param before the graph of `text`
    * @param after  the graph after the edit. The edit changes only the values of attributes.
    */
  def patch(text: String, before: ViewerGraph, after: ViewerGraph): Either[Fallback, Planned]
