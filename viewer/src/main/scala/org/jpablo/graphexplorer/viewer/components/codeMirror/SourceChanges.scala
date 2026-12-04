package org.jpablo.graphexplorer.viewer.components.codeMirror

import org.jpablo.graphexplorer.graphviz.dotlang.Span
import org.jpablo.graphexplorer.gxcore.patch.{TextEdit, TextPatch}

/** The changes that turn the document of the source editor into a new source text.
  *
  * A replace of the whole document moves the cursor to an end of the document. A small change keeps the cursor and
  * the selection where they are, when they are outside the changed text. CodeMirror moves them with the change.
  */
object SourceChanges:

  /** The changes from `before` to `after`, in the positions of `before`, in order and with no overlap.
    *
    * @param patch the text patch that changed `before` into `after`, if the caller knows it
    *              (`InternalPhases.textPatch`). Its edits are the changes. Else the changes are one change: the text
    *              between the same start and the same end of the two texts.
    */
  def between(before: String, after: String, patch: Option[TextPatch]): Vector[TextEdit] =
    patch.fold(Vector(around(before, after)))(_.edits)

  /** One change: the text of `before` between the longest same start and the longest same end of the two texts. The
    * change does not cut a character of two UTF-16 units (a surrogate pair).
    */
  def around(before: String, after: String): TextEdit =
    val max   = math.min(before.length, after.length)
    var start = 0
    while start < max && before.charAt(start) == after.charAt(start) do start += 1
    if start > 0 && start < max && Character.isHighSurrogate(before.charAt(start - 1)) then start -= 1
    var end = 0
    while end < max - start && before.charAt(before.length - 1 - end) == after.charAt(after.length - 1 - end) do
      end += 1
    if end > 0 && Character.isLowSurrogate(before.charAt(before.length - end)) then end -= 1
    TextEdit(Span(start, before.length - end), after.substring(start, after.length - end))
