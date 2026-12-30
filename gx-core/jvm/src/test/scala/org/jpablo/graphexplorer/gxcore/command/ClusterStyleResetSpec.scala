package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, FillColor}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeUpdates, ElementIds, GroupId}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A print keeps the drawing of a cluster that resets the style of its parent.
  *
  * A subgraph copies the `style` of its parent when the parser makes it. `style=solid` and `style=""` stop that copy:
  * the cluster then has no fill, no rounded corners and a visible border. A print with no `style` for such a cluster
  * gives it the style of the parent again.
  *
  * The laws, for a DOT text `t`, with `first = render(parse(t))`:
  *   - Graphviz draws `first` as it draws `t`.
  *   - `render(parse(first)) == first`.
  *   - `first` has `style="solid"` for a cluster only when the cluster inherits a style that `solid` changes.
  */
class ClusterStyleResetSpec extends ScalaCheckSuite:
  import ClusterStyleResetSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  private def drawing(text: String): String =
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    result.output.getOrElse("svg", fail(s"no drawing: ${result.errors.map(_.message)}\n$text"))

  /** `print(source)`, after a check of the first two laws. */
  private def checkedPrint(source: String)(using munit.Location): String =
    val first = print(source)
    assertNoDiff(drawing(first), drawing(source), s"the print changed the drawing:\n$source\n$first")
    assertNoDiff(print(first), first)
    first

  private def solidCount(text: String): Int = "style=\"solid\"".r.findAllIn(text).size

  // ------------------------------------------------- the text of the user resets the style

  for reset <- Vector("solid", "\"\"") do
    test(s"style=$reset in a cluster of a filled cluster"):
      checkedPrint(
        s"digraph G { subgraph cluster_a { style=filled; color=red; x; subgraph cluster_b { style=$reset; y } } }")

    test(s"style=$reset in a cluster of a filled root graph"):
      checkedPrint(s"digraph G { style=filled; color=red; subgraph cluster_b { style=$reset; y } }")

    // For `style=""` in the only nested cluster, the reader moves the statement of the parent after that cluster (see
    // `AttributePlaces`). With a filled cluster before and after the reset, there is no such place.
    test(s"style=$reset between two clusters that inherit the fill"):
      val first = checkedPrint(
        s"digraph G { style=filled; color=red; subgraph cluster_c { z } subgraph cluster_b { style=$reset; y } subgraph cluster_d { w } }")
      assertEquals(solidCount(first), 1, first)

    test(s"style=$reset below a subgraph that only inherits the fill"):
      val first = checkedPrint(
        s"digraph G { style=filled; color=red; subgraph cluster_a { subgraph cluster_c { z } subgraph cluster_b { style=$reset; y } subgraph cluster_d { w } } }")
      assertEquals(solidCount(first), 1, first)

    test(s"a cluster in a cluster with style=$reset inherits the reset, and gets no style of its own"):
      val first = checkedPrint(
        s"digraph G { style=filled; color=red; subgraph cluster_c { z } subgraph cluster_a { style=$reset; x; subgraph cluster_b { y } } subgraph cluster_d { w } }")
      assertEquals(solidCount(first), 1, first)

    for inherited <- Vector("rounded", "invis", "dashed", "bold", "\"filled,rounded\"") do
      test(s"style=$reset between two clusters that inherit style=$inherited"):
        val first = checkedPrint(
          s"digraph G { style=$inherited; color=red; subgraph cluster_c { z } subgraph cluster_b { style=$reset; y } subgraph cluster_d { w } }")
        assertEquals(solidCount(first), 1, first)

  // ------------------------------------------------- the place of the inherited style

  test("a solid cluster with no inherited style gets no style in the text"):
    val first = checkedPrint("digraph G { subgraph cluster_a { style=solid; x; subgraph cluster_b { style=solid; y } } }")
    assert(!first.contains("style"), first)

  // The reader does not know the place of this root statement, and it puts the statement first.
  test("a solid cluster before the style statement of the root graph stays solid"):
    checkedPrint("digraph G { color=red; subgraph cluster_b { style=solid; y } style=filled }")

  // ------------------------------------------------- the panel

  /** `source` after the panel writes `updates` to the group `b`. */
  private def edited(source: String, updates: AttributeUpdates): String =
    DiagramText.render(parse(source).updateAttributes(ElementIds.from(GroupId("b")), updates))

  for (name, updates) <- defaultParts do
    test(s"the panel gives $name to a group with no inherited style: the text stays the same"):
      assertNoDiff(edited(plainParent, updates), print(plainParent))

  test("the panel removes the fill of a group in a filled group"):
    val text = edited(filledParent, AttributeUpdates.of(FillColor -> FillColor.none))
    assertNoDiff(drawing(text), drawing(filledParent.replace("y }", "style=solid; y }")), text)

  /** The source text `source` after the patch for the same edit. The viewer and `gx` write an edit with a patch. */
  private def patched(source: String, updates: AttributeUpdates): String =
    val before = parse(source)
    val after  = before.updateAttributes(ElementIds.from(GroupId("b")), updates)
    DotPatches.plan(source, before, after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)

  for (name, updates) <- defaultParts do
    test(s"the patch for $name of a group with no inherited style changes no text"):
      assertNoDiff(patched(plainParent, updates), plainParent)

  test("the patch removes the fill of a group in a filled group"):
    val text = patched(filledParent, AttributeUpdates.of(FillColor -> FillColor.none))
    assertNoDiff(drawing(text), drawing(filledParent.replace("y }", "style=solid; y }")), text)

  test("the patch for the fill of a parent leaves the solid style of its cluster in the text"):
    val source = "digraph G { subgraph cluster_b { style=filled; x; subgraph cluster_c { style=solid; y } } }"
    val text   = patched(source, AttributeUpdates.of(FillColor -> FillColor.none))
    assert(text.contains("subgraph cluster_c { style=solid; y }"), text)

  // ------------------------------------------------- a notation

  test("a solid cluster with a kind keeps its style, also with no inherited style (ADR 0006)"):
    val first = print("digraph G { subgraph cluster_b { kind=package; style=solid; y } }")
    assertEquals(solidCount(first), 1, first)
    assertNoDiff(print(first), first)

  // ------------------------------------------------- generated texts

  property("the laws hold for nested clusters with each style at each place"):
    forAllNoShrink(genDot): source =>
      val _ = checkedPrint(source)
end ClusterStyleResetSpec

private object ClusterStyleResetSpec:

  val plainParent  = "digraph G { subgraph cluster_a { x; subgraph cluster_b { y } } }"
  val filledParent = "digraph G { subgraph cluster_a { style=filled; color=red; x; subgraph cluster_b { y } } }"

  // The Border, Corners and Fill rows of the panel give a group only default parts with these values.
  val defaultParts = Vector(
    "the solid border"   -> AttributeUpdates.of(BorderStyle -> BorderStyle.solid),
    "the normal corners" -> AttributeUpdates.of(CornerStyle -> CornerStyle.normal),
    "no fill"            -> AttributeUpdates.of(FillColor -> FillColor.none)
  )

  private val styles = List("solid", "\"\"", "filled", "rounded", "dashed", "invis", "bold", "\"filled,rounded\"")

  /** A DOT text with nested clusters. The root graph and each cluster have zero, one or two style statements between
    * their nested clusters.
    */
  val genDot: Gen[String] =
    val style = Gen.oneOf(styles).map(s => s"style=$s")
    def body(depth: Int): Gen[String] =
      for
        clusters <- if depth == 0 then Gen.const(Nil) else Gen.choose(0, 3).flatMap(Gen.listOfN(_, cluster(depth - 1)))
        stmts    <- Gen.choose(0, 2).flatMap(Gen.listOfN(_, style))
        places   <- Gen.listOfN(stmts.size, Gen.choose(0, clusters.size))
      yield
        val placed = places.zip(stmts)
        (0 to clusters.size).toList
          .flatMap(i => placed.collect { case (`i`, stmt) => stmt } ++ clusters.lift(i))
          .mkString("; ")
    def cluster(depth: Int): Gen[String] =
      body(depth).map(b => s"subgraph cluster_ID { ${if b.isEmpty then "" else s"$b; "}nID }")
    body(3).map: text =>
      // Each cluster gets a name of its own, and a node of its own.
      val ids = Iterator.from(1)
      s"digraph G { color=red; n0; ${"ID".r.replaceAllIn(text, _ => ids.next().toString)} }"
end ClusterStyleResetSpec
