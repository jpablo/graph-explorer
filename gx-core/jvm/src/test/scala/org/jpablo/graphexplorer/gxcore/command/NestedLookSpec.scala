package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, FillColor}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeId, AttributeUpdates, ElementIds, GroupId}
import org.jpablo.graphexplorer.viewer.notation.{CallGraph, Notation, TypeHierarchy}
import org.scalacheck.Prop.forAllNoShrink

/** A notation reads only the values that a group sets itself (ADR 0006). A value that the group inherits is not such a
  * value, because the look of the `kind` of the group comes before it.
  *
  * Thus these two texts have a different drawing under a notation, and the same drawing in Graphviz:
  *   - `subgraph cluster_p { style=filled; subgraph cluster_a { kind=package; style=filled; y } }`
  *   - `subgraph cluster_p { style=filled; subgraph cluster_a { kind=package; y } }`
  *
  * The laws, for a DOT text `t` with a notation, with `first = render(parse(t))`:
  *   - The canvas draws `first` as it draws `t`.
  *   - `render(parse(first)) == first`.
  *   - A group of `parse(t)` has a `kind` only when its own body sets it.
  */
class NestedLookSpec extends ScalaCheckSuite:
  import NestedLookSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  /** The canvas drawing of `graph`: the graph with the looks of its notation. */
  private def canvas(graph: ViewerGraph): String =
    val text   = DiagramText.render(Notation.drawn(graph))
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    result.output.getOrElse("svg", fail(s"no drawing: ${result.errors.map(_.message)}\n$text"))

  private def canvas(text: String): String = canvas(parse(text))

  /** The print of `source`, after a check of the first two laws. */
  private def checkedPrint(source: String)(using munit.Location): String =
    val first = DiagramText.render(parse(source))
    assertNoDiff(canvas(first), canvas(source), s"the print changed the canvas drawing:\n$source\n$first")
    assertNoDiff(DiagramText.render(parse(first)), first)
    first

  private def own(graph: ViewerGraph, id: String, key: String): Option[String] =
    graph.groups(GroupId(id)).attributes.get(AttributeId(key)).map(_.toString)

  private def count(text: String, part: String): Int = text.sliding(part.length).count(_ == part)

  // ------------------------------------------------- the reader keeps the own values of a group

  test("a group in a group with the same kind keeps its kind, and the canvas draws its look"):
    val source = graph("type-hierarchy", "subgraph cluster_p { kind=package; x; subgraph cluster_a { kind=package; y } }")
    assertEquals(own(parse(source), "a", "kind"), Some("package"))
    val drawn = Notation.drawn(parse(source))
    for key <- Vector("color", CornerStyle.attrId.value) do
      assertEquals(own(drawn, "a", key), own(drawn, "p", key), key)
    assertEquals(own(drawn, "a", CornerStyle.attrId.value), Some("rounded"))
    val first = checkedPrint(source)
    assertEquals(count(first, "kind=\"package\""), 2, first)

  test("a group with no kind in a group with a kind gets no kind and no look"):
    val source = graph("type-hierarchy", "subgraph cluster_p { kind=package; x; subgraph cluster_a { y } }")
    assertEquals(own(parse(source), "a", "kind"), None)
    assertEquals(own(Notation.drawn(parse(source)), "a", CornerStyle.attrId.value), None)
    val first = checkedPrint(source)
    assertEquals(count(first, "kind=\"package\""), 1, first)

  test("a second body of a subgraph can set the kind"):
    val source = graph(
      "type-hierarchy",
      "subgraph cluster_p { kind=package; x; subgraph cluster_a { y } subgraph cluster_b { w } subgraph cluster_a { kind=package; z } }")
    assertEquals(own(parse(source), "a", "kind"), Some("package"))
    assertEquals(own(parse(source), "b", "kind"), None)

  test("an own color that is equal to the inherited color wins over the look"):
    val source = graph("type-hierarchy", "color=red; subgraph cluster_a { kind=package; color=red; y }")
    assertEquals(own(Notation.drawn(parse(source)), "a", "color"), Some("red"))
    val _ = checkedPrint(source)

  for (name, source, expected) <- ownStyles do
    test(s"an own style replaces the look: $name"):
      assertNoDiff(canvas(source), canvas(expected), s"$source\n$expected")
      val _ = checkedPrint(source)

  // A newer build can know the notation, so a print must keep what that build reads.
  test("a print keeps the kind and the solid style also when the app does not know the notation"):
    val source = graph("no-such-notation", "subgraph cluster_p { kind=package; x; subgraph cluster_a { kind=package; y } subgraph cluster_b { style=solid; z } }")
    val first  = DiagramText.render(parse(source))
    assertEquals(count(first, "kind=\"package\""), 2, first)
    assertEquals(count(first, "style=\"solid\""), 1, first)

  // Without a notation, a value that is equal to the inherited value has no effect. The print writes it one time.
  test("a group of a text with no notation keeps only the values that are not equal to the inherited values"):
    val source = "digraph G { subgraph cluster_p { kind=package; style=filled; x; subgraph cluster_a { kind=package; style=filled; y } } }"
    val first  = DiagramText.render(parse(source))
    assertEquals(count(first, "kind="), 1, first)
    assertEquals(count(first, "style="), 1, first)

  // ------------------------------------------------- the print keeps a `solid` that has an effect

  for (name, source) <- neededSolids do
    test(s"a print keeps a solid style that stops the look of a parent: $name"):
      val first = checkedPrint(source)
      assertEquals(count(first, "style=\"solid\""), 1, first)

  test("a print leaves out a solid style when no scope and no look gives a style"):
    val first = checkedPrint(graph("call-graph", "subgraph cluster_p { x; subgraph cluster_a { style=solid; y } }"))
    assertEquals(count(first, "style="), 0, first)

  // ------------------------------------------------- the panel

  /** Checks a panel edit of the group `a` of `source`. The whole print and the patch both keep the canvas drawing that the
    * person sees after the edit, and that drawing is the drawing of `expected`.
    */
  private def checkEdit(source: String, updates: AttributeUpdates, expected: String)(using munit.Location): Unit =
    val before = parse(source)
    val after  = before.updateAttributes(ElementIds.from(GroupId("a")), updates)
    assertNoDiff(canvas(after), canvas(expected), s"the edit gives a wrong drawing:\n$source")
    val whole = DiagramText.render(after)
    assertNoDiff(canvas(whole), canvas(after), s"a save and a load changed the drawing:\n$source\n$whole")
    val patch = DotPatches.plan(source, before, after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
    assertNoDiff(canvas(patch), canvas(after), s"the patch changed the drawing:\n$source\n$patch")

  // The edit gives the group the style `filled,rounded`. In `expected`, `solid` makes the own style not equal.
  test("a new fill color of a group with a kind stays when the style is equal to the style of the root graph"):
    checkEdit(
      graph("type-hierarchy", "style=\"filled,rounded\"; subgraph cluster_a { kind=package; label=A; y }"),
      AttributeUpdates.of(FillColor -> "yellow"),
      graph("type-hierarchy", "style=\"filled,rounded\"; subgraph cluster_a { kind=package; style=\"filled,rounded,solid\"; fillcolor=yellow; label=A; y }"))

  test("a new kind that is equal to the kind of the parent group stays"):
    checkEdit(
      graph("type-hierarchy", "subgraph cluster_p { kind=package; x; subgraph cluster_a { label=A; y } }"),
      AttributeUpdates(Map(Notation.KindAttribute -> AttrStatus.Single(AttrValue("package")))),
      graph("type-hierarchy", "subgraph cluster_p { x; kind=package; subgraph cluster_a { kind=package; label=A; y } }"))

  for (name, updates) <- Vector(
      "no fill"          -> AttributeUpdates.of(FillColor -> FillColor.none),
      "the solid border" -> AttributeUpdates.of(BorderStyle -> BorderStyle.solid)
    )
  do
    test(s"the panel gives $name to a group in a group that the look fills"):
      val source = graph("call-graph", "subgraph cluster_p { kind=package; x; subgraph cluster_a { label=A; y } }")
      checkEdit(source, updates, source.replace("label=A", "style=solid; label=A"))

  // ------------------------------------------------- generated texts

  for notation <- Vector(TypeHierarchy.notation, CallGraph.notation) do
    property(s"the laws hold for nested groups with a kind, a style and colors at each place: ${notation.id}"):
      forAllNoShrink(ClusterFillScopeSpec.genKinds(notation)): source =>
        val first = checkedPrint(source)
        // With a different value in each `kind` statement, no own `kind` is equal to an inherited `kind`.
        val ids     = Iterator.from(1)
        val unequal = "kind=package".r.replaceAllIn(source, _ => s"kind=k${ids.next()}")
        def withKind(text: String): Set[GroupId] =
          parse(text).groups.collect { case (id, g) if g.attributes.contains(Notation.KindAttribute) => id }.toSet
        assertEquals(withKind(source), withKind(unequal), source)
        assertEquals(withKind(first), withKind(unequal), first)
end NestedLookSpec

private object NestedLookSpec:

  def graph(notation: String, body: String): String = s"digraph G { notation=\"$notation\"; $body }"

  /** The name of the case, a text with an own style that is equal to the inherited style, and a text with the same drawing
    * and with an own style that is not equal to the inherited style. `solid` changes no drawing next to a different token.
    */
  val ownStyles: Vector[(String, String, String)] =
    def of(name: String, notation: String, body: String, from: String, to: String) =
      val source = graph(notation, body)
      (name, source, source.reverse.replaceFirst(from.reverse, to.reverse).reverse)
    Vector(
      of(
        "a group with a kind in a filled graph", "type-hierarchy",
        "style=filled; subgraph cluster_a { kind=package; style=filled; fillcolor=yellow; y }",
        "style=filled", "style=\"filled,solid\""),
      of(
        "a group with no kind in a group with a kind", "type-hierarchy",
        "style=filled; subgraph cluster_p { kind=package; x; subgraph cluster_a { style=filled; fillcolor=yellow; y } }",
        "style=filled", "style=\"filled,solid\""),
      of(
        "an empty style of a group with a kind", "call-graph",
        "subgraph cluster_a { kind=package; style=\"\"; y }",
        "style=\"\"", "style=solid"),
      of(
        "an empty style of a group in a group that the look fills", "call-graph",
        "subgraph cluster_p { kind=package; x; subgraph cluster_a { style=\"\"; fillcolor=yellow; y } }",
        "style=\"\"", "style=solid"),
      // The style of `p` stops the fill of the root graph. It does not hide the look of `a`.
      of(
        "an empty style of the parent of a group with a kind", "call-graph",
        "style=dashed; subgraph cluster_c { z } subgraph cluster_p { style=\"\"; x; subgraph cluster_a { kind=package; y } } subgraph cluster_d { w }",
        "style=\"\"", "style=solid")
    )

  /** Groups with a `solid` that stops the look of a parent group. The text gives them no other style. */
  val neededSolids: Vector[(String, String)] = Vector(
    "the look has a fill" ->
      graph("call-graph", "subgraph cluster_p { kind=package; x; subgraph cluster_a { style=solid; fillcolor=yellow; y } }"),
    "the look has round corners" ->
      graph("type-hierarchy", "subgraph cluster_p { kind=package; x; subgraph cluster_a { style=solid; y } }"),
    "a group with no style is between the two groups" ->
      graph("call-graph", "subgraph cluster_p { kind=package; x; subgraph cluster_q { z; subgraph cluster_a { style=solid; fillcolor=yellow; y } } }")
  )
end NestedLookSpec
