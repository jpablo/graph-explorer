package org.jpablo.graphexplorer.gxcore.patch

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.gxcore.command.{AttributeChange, DiagramText, SourceCommand, SourceCommands, SourceResult}
import org.jpablo.graphexplorer.viewer.models.NodeId

/** The text patch of a record label keeps the form of the label: `"..."` or `<...>`.
  *
  * Found on 2026-12-30: the planner decided by the content of the label only. A record label with the port `<b>` or
  * `<i>` became an HTML-like label at the first edit, and its ports were lost (see `RecordPortTagLabelSpec`).
  */
class RecordPortTagPatchSpec extends FunSuite:

  private def set(text: String, value: String, html: Boolean)(using Location): String =
    val graph   = DiagramText.parse(text).fold(e => fail(s"no parse: $e"), identity)
    val command = SourceCommand.ChangeAttributes(Set(NodeId("r")), Vector(AttributeChange.Put("label", value, html)))
    SourceCommands.run(graph, command) match
      case Right(SourceResult.Updated(after)) =>
        DotPatches.plan(text, graph, after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
      case other => fail(s"the command gives no graph: $other")

  for port <- List("b", "i") do
    test(s"an edit of a record label with the port <$port> keeps the string"):
      assertEquals(
        set(s"""digraph G { r [shape=record, label="<a> x | <$port> y"] }""", s"<a> x | <$port> y X", html = false),
        s"""digraph G { r [shape=record, label="<a> x | <$port> y X"] }"""
      )

  test("an edit of an HTML-like label keeps the HTML form"):
    assertEquals(
      set("""digraph G { r [shape=box, label=<<b>x</b>>] }""", "<b>x</b> X", html = true),
      """digraph G { r [shape=box, label=<<b>x</b> X>] }"""
    )

  test("an edit of a box label with a tag name keeps the string"):
    assertEquals(
      set("""digraph G { r [shape=box, label="Map<b> k"] }""", "Map<b> k X", html = false),
      """digraph G { r [shape=box, label="Map<b> k X"] }"""
    )

  test("a row can change the form of a label, and the text stays the same"):
    val html   = """digraph G { r [shape=box, label=<<b>x</b>>] }"""
    val string = """digraph G { r [shape=box, label="<b>x</b>"] }"""
    assertEquals(set(string, "<b>x</b>", html = true), html)
    assertEquals(set(html, "<b>x</b>", html = false), string)

  test("an edit of a color does not change the form of the label"):
    for label <- List("\"<a> x | <b> y\"", "<hello>") do
      val text    = s"digraph G { r [shape=record, label=$label, color=blue] }"
      val graph   = DiagramText.parse(text).fold(e => fail(s"no parse: $e"), identity)
      val command = SourceCommand.SetAttribute(Set(NodeId("r")), "color", "red")
      assertEquals(
        DotPatches.planCommands(text, graph, Seq(command), DiagramText.parse).map(_.text),
        Right(s"digraph G { r [shape=record, label=$label, color=red] }")
      )

  // `gx set` gives a text with no form. The content decides then, as before.
  test("`gx set` with markup writes an HTML-like label"):
    val text  = """digraph G { r [label="x"] }"""
    val graph = DiagramText.parse(text).fold(e => fail(s"no parse: $e"), identity)
    val node  = SourceCommand.SetAttribute(Set(NodeId("r")), "label", "<b>x</b>")
    assertEquals(
      DotPatches.planCommands(text, graph, Seq(node), DiagramText.parse).map(_.text),
      Right("""digraph G { r [label=<<b>x</b>>] }""")
    )
