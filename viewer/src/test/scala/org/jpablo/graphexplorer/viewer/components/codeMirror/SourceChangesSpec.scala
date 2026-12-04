package org.jpablo.graphexplorer.viewer.components.codeMirror

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.Span
import org.jpablo.graphexplorer.gxcore.patch.{TextEdit, TextPatch}

/** The changes that the source editor gets for a new source text (`SourceChanges`). */
class SourceChangesSpec extends FunSuite:

  /** The text after `edits`, which are in the positions of `before`. */
  private def applied(before: String, edits: Vector[TextEdit]): String = TextPatch(edits)(before)

  private def check(before: String, after: String, expected: TextEdit)(using munit.Location): Unit =
    val edit = SourceChanges.around(before, after)
    assertEquals(edit, expected)
    assertEquals(applied(before, Vector(edit)), after)

  test("a change in the middle is the text between the same start and the same end"):
    check("a [color=blue]; b", "a [color=red]; b", TextEdit(Span(9, 13), "red"))

  test("an insertion and a delete"):
    check("a; b", "a; c; b", TextEdit(Span(3, 3), "c; "))
    check("a; c; b", "a; b", TextEdit(Span(3, 6), ""))

  test("a change at the start and at the end of the text"):
    check("abc", "xbc", TextEdit(Span(0, 1), "x"))
    check("abc", "abx", TextEdit(Span(2, 3), "x"))

  test("the same text gives an empty change, and a new text replaces all"):
    check("abc", "abc", TextEdit(Span(3, 3), ""))
    check("abc", "xyz", TextEdit(Span(0, 3), "xyz"))
    check("", "abc", TextEdit(Span(0, 0), "abc"))

  test("a repeated character does not give two overlapped ends"):
    // The same start is "aa", and the same end must not take the same characters again.
    check("aa", "aaa", TextEdit(Span(2, 2), "a"))
    check("aaa", "aa", TextEdit(Span(2, 3), ""))

  test("the change does not cut a surrogate pair"):
    // U+1F600 and U+1F601 have the same first UTF-16 unit.
    val before = "a😀b"
    val after  = "a😁b"
    check(before, after, TextEdit(Span(1, 3), "😁"))

  test("the edits of a known patch are the changes, in the positions of the text before"):
    val before = "a [color=blue]; b; c"
    val patch  = TextPatch(Vector(TextEdit(Span(9, 13), "red"), TextEdit(Span(19, 20), "c [shape=box]")))
    val after  = patch(before)
    assertEquals(SourceChanges.between(before, after, Some(patch)), patch.edits)
    assertEquals(SourceChanges.between(before, after, None), Vector(SourceChanges.around(before, after)))
