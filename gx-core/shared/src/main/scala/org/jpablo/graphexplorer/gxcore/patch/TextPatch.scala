package org.jpablo.graphexplorer.gxcore.patch

import org.jpablo.graphexplorer.graphviz.dotlang.Span

/** One change of a text: the text in `span` becomes `replacement`. An empty span is an insertion. */
final case class TextEdit(span: Span, replacement: String) derives CanEqual:
  def isInsertion: Boolean = span.isEmpty

/** A change of a text: edits in the order of the text, with no overlap.
  *
  * Two insertions can have the same position. They go into the text in the order of `edits`. Each character of the
  * text outside the spans of the edits stays the same (law L3 of the design).
  */
final case class TextPatch(edits: Vector[TextEdit]) derives CanEqual:
  require(
    edits.zip(edits.drop(1)).forall((a, b) => a.span.end <= b.span.start),
    s"the edits overlap or are not in order: ${edits.map(e => s"${e.span.start}..${e.span.end}").mkString(", ")}"
  )

  def isEmpty: Boolean = edits.isEmpty

  /** The text after the patch. */
  def apply(text: String): String =
    val out = StringBuilder()
    var at  = 0
    edits.foreach: e =>
      out.append(text.substring(at, e.span.start)).append(e.replacement)
      at = e.span.end
    out.append(text.substring(at)).toString

  /** The spans of the edits in the text after the patch. */
  def newSpans: Vector[Span] =
    var shift = 0
    edits.map: e =>
      val start = e.span.start + shift
      shift += e.replacement.length - e.span.length
      Span(start, start + e.replacement.length)

  /** The patch that gives `text` back from `apply(text)` (law L5 of the design). */
  def inverse(text: String): TextPatch =
    TextPatch(edits.zip(newSpans).map((e, s) => TextEdit(s, e.span.text(text))))

object TextPatch:
  val empty: TextPatch = TextPatch(Vector.empty)

  /** A patch from edits in any order. Two insertions at one position keep their order in `edits`. */
  def of(edits: Seq[TextEdit]): TextPatch =
    TextPatch(edits.toVector.zipWithIndex.sortBy((e, i) => (e.span.start, e.span.end, i)).map(_._1))
