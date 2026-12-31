package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.patch.{DotPatches, Fallback}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A removal of the raw `style` removes the whole style of a node or a group. For an arrow, see [[ArrowStyleWriteSpec]].
  *
  * The load keeps the style of an element as parts (the fill, the border, ...). The `style` attribute of the model keeps
  * only the tokens with no part, for example `radial`.
  *
  * The laws, for a text `t` with the style `s` on the element, and the same text `u` with no `style` on it:
  *   - The print of the result is the print of `u`. Thus the look of a `kind` and the style of a parent group apply again.
  *     An unused `fillcolor` goes away for a node with no `kind`. It stays for a node with a `kind` and for a group (a
  *     decision of the owner, 2026-12-30).
  *   - The print does not change after a load and a second print.
  *   - The removal has a text patch, and the print of the patched text is the print of `u`.
  *   - A second removal changes nothing.
  */
class StyleRemovalSpec extends ScalaCheckSuite:
  import StyleRemovalSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  private def run(graph: ViewerGraph, command: SourceCommand): ViewerGraph =
    SourceCommands.run(graph, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  /** The graph after the removal of the `style` of `targets`. */
  private def removed(way: Way, graph: ViewerGraph, targets: Set[ElementId]): ViewerGraph =
    way match
      case Way.Command => run(graph, SourceCommand.RemoveAttribute(targets, Style.attrId.value))
      case Way.Lens =>
        val lens = AttributesOps.elementAttributesUpdates(ElementIds(targets))
        lens.update(graph, AttributeUpdates(lens.get(graph).statuses ++ removal.statuses))

  /** Checks the laws for the removal of the `style` of `targets` in `source`. */
  private def checkRemoval(source: String, targets: Set[ElementId], expected: String)(using munit.Location): Unit =
    for way <- Way.values do
      val before = parse(source)
      val after  = removed(way, before, targets)
      val text   = DiagramText.render(after)
      assertNoDiff(text, print(expected), s"the removal ($way) gives a wrong text:\n$source")
      assertNoDiff(print(text), text, s"the second print is different ($way):\n$source")
      assertNoDiff(DiagramText.render(removed(way, after, targets)), text, s"the second removal changes the text ($way):\n$source")
      val patch = DotPatches.plan(source, before, after, DiagramText.parse).fold(f => fail(s"no patch ($way): $f\n$source"), _.text)
      assertNoDiff(print(patch), print(expected), s"the patch ($way) gives a wrong text:\n$source\n$patch")

  // ------------------------------------------------- the fault

  for (name, target, source, expected) <- removals do
    test(s"the removal of the style removes each part: $name"):
      checkRemoval(source, Set(target), expected)

  test("the patch of a removal changes only the style in the text of the person"):
    val source = "digraph G {\n  // the api\n  a [color=red, style=dashed] // keep\n}\n"
    val after  = removed(Way.Command, parse(source), Set(node))
    val patch  = DotPatches.plan(source, parse(source), after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
    assertNoDiff(patch, "digraph G {\n  // the api\n  a [color=red] // keep\n}\n")

  test("a removal on a node, a group and an arrow in one command removes the style of each one"):
    def text(style: String) = s"digraph G { a [color=red$style]; subgraph cluster_a { label=A${style.replace(",", ";")}; x }; a -> x [color=red$style] }"
    val source  = text(", style=\"bold,setlinewidth(3)\"").replace("bold;setlinewidth", "bold,setlinewidth")
    val targets = Set[ElementId](node, group) ++ parse(source).arrows.keySet
    checkRemoval(source, targets, text(""))

  // ------------------------------------------------- generated texts

  property("the removal of the style of a node gives the text with no style"):
    forAllNoShrink(genRole(_.nodes), Gen.oneOf(styles), Gen.option(genFillColor)): (role, style, color) =>
      def text(style: Option[String]) =
        val own = role.own.toList ++ style.map(styleAttribute) ++ color.map(fillAttribute)
        s"digraph G { ${role.graph}a [${own.mkString(", ")}]; b }"
      checkRemoval(text(Some(style)), Set(node), text(None))

  property("the removal of the style of a group gives the text with no style"):
    forAllNoShrink(genGroup): group =>
      checkRemoval(group.text(Some(group.style)), Set(StyleRemovalSpec.group), group.text(None))

  // A known limit of the load, not of the removal. With no notation, the model of the first text is the model of the
  // second text: the parent gets its style after the group. Thus the group has no style that a removal can remove.
  test("an empty style of a group in a group with a style is not in the model, thus a removal changes nothing"):
    val source = "digraph G { subgraph cluster_p { style=filled; y; subgraph cluster_a { style=\"\"; x } } }"
    val before = parse(source)
    assertEquals(before, parse("digraph G { subgraph cluster_p { y; subgraph cluster_a { x } style=filled } }"))
    assertEquals(removed(Way.Command, before, Set(group)), before)

  // ------------------------------------------------- a default of the text

  // The load gives each default to the nodes, and the model of a text has no default. Thus the removal gives a node with
  // no style, as the removal of a `color` gives a node with no color. The text then has no patch, because the `node`
  // statement gives the style again.
  for (name, source, expected) <- defaults do
    test(s"the removal of a style that covers a default gives a node with no style: $name"):
      val before = parse(source)
      val after  = removed(Way.Command, before, Set(node))
      assertNoDiff(DiagramText.render(after), print(expected))
      DotPatches.plan(source, before, after, DiagramText.parse) match
        case Left(_: Fallback.InheritedValue) => ()
        case other                            => fail(s"expected InheritedValue: $other")

  // ------------------------------------------------- an update with an other value

  for (name, target, text) <- members do
    test(s"a removal of the style and a new fill color in one update fill the element: $name"):
      val source  = text("style=\"radial,dashed\"", "fillcolor=\"red:blue\"")
      val updates = AttributeUpdates(removal.statuses ++ AttributeUpdates.of(FillColor -> "green").statuses)
      val after   = parse(source).updateAttributes(ElementIds.from(target), updates)
      assertNoDiff(DiagramText.render(after), print(text("style=filled", "fillcolor=green")))

    // As for an arrow: a change of a part wins over a `style` in the same update.
    test(s"a removal of the style and a new border in one update keep the other parts: $name"):
      val source  = text("style=\"rounded,setlinewidth(3)\"", "color=red")
      val updates = AttributeUpdates(removal.statuses ++ AttributeUpdates.of(BorderStyle -> BorderStyle.dashed).statuses)
      val after   = parse(source).updateAttributes(ElementIds.from(target), updates)
      assertNoDiff(DiagramText.render(after), print(text("style=\"rounded,dashed\"", "color=red")))

    test(s"a reset of all the attributes also removes the style: $name"):
      for style <- styles; color <- Vector("fillcolor=red", "fillcolor=none") do
        val after = run(parse(text(styleAttribute(style), color)), SourceCommand.ResetAttributes(Set(target)))
        assertNoDiff(DiagramText.render(after), print(text("", "")), style)

  // ------------------------------------------------- Mermaid

  private def mermaidText(graph: ViewerGraph): String = DiagramText.render(graph, DiagramFormat.Mermaid)

  // The corner part of a Mermaid node is its shape `( )`, and its `style` holds CSS declarations. A panel write also
  // carries over the colors of the CSS as DOT colors, and no row of the panel removes the `style`. Thus these tests use
  // only the command.
  for (name, target, source, expected) <- mermaid do
    test(s"the removal of the style of a Mermaid element removes only the CSS: $name"):
      val once = removed(Way.Command, parse(source), Set(target))
      assertNoDiff(mermaidText(once), mermaidText(parse(expected)))
      assertNoDiff(mermaidText(removed(Way.Command, once, Set(target))), mermaidText(once), "the second removal")

  test("the removal of the style removes the rounded corners of a node in a DOT text that comes from Mermaid"):
    val source = DiagramText.render(parse("flowchart LR\n  a(x) --> b\n"))
    assert(source.contains("digraph \"mermaid\"") && source.contains("style=\"rounded\""), source)
    checkRemoval(source, Set(node), source.replaceAll(""",?\s*style="rounded"""", ""))
end StyleRemovalSpec

private object StyleRemovalSpec:

  /** The ways to remove the `style` of an element.
    *
    *   - `Command`: the command of `gx set <file> <element> style=`.
    *   - `Lens`: a write of all the values that the panel read, with no `style`.
    */
  enum Way derives CanEqual:
    case Command, Lens

  val removal: AttributeUpdates = AttributeUpdates.remove(Set(Style.attrId))

  val node: ElementId  = NodeId("a")
  val group: ElementId = GroupId("a")

  val styles: Vector[String] = Vector(
    "", "solid", "dashed", "bold", "invis", "rounded", "filled", "radial", "striped", "wedged", "setlinewidth(3)", "filled,dashed",
    "radial,dashed", "filled,rounded", "filled,rounded,dashed", "dashed,setlinewidth(3)"
  )

  def styleAttribute(style: String): String = s"style=\"$style\""
  def fillAttribute(color: String): String  = s"fillcolor=\"$color\""

  def statements(attributes: Seq[String]): String = attributes.map(_ + "; ").mkString

  val genFillColor: Gen[String] = Gen.oneOf("red", "red:blue", "none")

  /** The statements of the parent of a group. */
  val parents: Vector[List[String]] = Vector(
    Nil, List("style=filled"), List("style=dashed"), List("style=\"filled,rounded\"", "fillcolor=blue"), List("fillcolor=blue")
  )

  /** The texts that give an element a role: a statement of the graph, and an attribute of the element. */
  final case class Role(graph: String, own: Option[String])

  def genRole(rules: Notation => org.jpablo.graphexplorer.viewer.notation.ElementRules): Gen[Role] =
    val plain = Vector(Role("", None), Role("", Some("kind=trait")))
    val known = Notation.all.toVector.flatMap: n =>
      val kinds     = rules(n).kinds.map(k => s"kind=\"${k.name}\"") :+ "kind=other"
      val modifiers = rules(n).modifiers.map(m => s"${m.attribute}=true")
      (None +: (kinds ++ modifiers).map(Some(_))).map(own => Role(s"notation=\"${n.id}\"; ", own))
    Gen.oneOf(Gen.oneOf(plain), Gen.oneOf(known))

  /** A group `a` with the style `style`, in a parent group.
    *
    * @param outer
    *   the statements of the parent
    */
  final case class Group(role: Role, outer: List[String], style: String, color: Option[String]):
    /** The text with the style `style` on the group, or with no `style` on it. */
    def text(style: Option[String]): String =
      val own = role.own.toList ++ style.map(styleAttribute) ++ color.map(fillAttribute)
      s"digraph G { ${role.graph}subgraph cluster_p { ${statements(outer)}y; subgraph cluster_a { ${statements(own)}x } } }"

  val genGroup: Gen[Group] =
    for
      role       <- genRole(_.groups)
      parentRole <- genRole(_.groups)
      parent     <- Gen.oneOf(parents)
      // With no notation, the load loses an empty style in a parent with a style (see the test of this limit).
      losesEmpty  = role.graph.isEmpty && parent.exists(_.startsWith("style"))
      style      <- Gen.oneOf(if losesEmpty then styles.filter(_.nonEmpty) else styles)
      color      <- Gen.option(genFillColor)
    // The parent has the kind only under the same notation.
    yield Group(role, parentRole.own.filter(_ => parentRole.graph == role.graph).toList ++ parent, style, color)

  /** The name of the case, the element, the text, and the text with the expected print. */
  val removals: Vector[(String, ElementId, String, String)] =
    val types = "digraph G { notation=\"type-hierarchy\"; "
    val calls = "digraph G { notation=\"call-graph\"; "
    Vector(
      ("a dashed node", node, "digraph G { a [style=dashed] }", "digraph G { a }"),
      ("a radial and dashed node", node, "digraph G { a [style=\"radial,dashed\", fillcolor=\"red:blue\"] }", "digraph G { a }"),
      ("a filled node", node, "digraph G { a [style=filled, fillcolor=red] }", "digraph G { a }"),
      ("a filled node with its color in `color`", node, "digraph G { a [style=filled, color=red] }", "digraph G { a [color=red] }"),
      (
        "a node with a kind gets its look again, and it keeps its color", node,
        types + "a [kind=trait, style=dashed, fillcolor=red] }", types + "a [kind=trait, fillcolor=red] }"
      ),
      (
        "a node with a kind whose look has no fill keeps its color", node,
        calls + "a [kind=unresolved, style=filled, fillcolor=red] }", calls + "a [kind=unresolved, fillcolor=red] }"
      ),
      (
        "a node with a kind and no notation keeps its color", node,
        "digraph G { a [kind=trait, style=filled, fillcolor=red] }", "digraph G { a [kind=trait, fillcolor=red] }"
      ),
      ("a dashed group", group, "digraph G { subgraph cluster_a { style=dashed; x } }", "digraph G { subgraph cluster_a { x } }"),
      (
        "a filled group keeps its color", group,
        "digraph G { subgraph cluster_a { style=filled; fillcolor=red; x } }", "digraph G { subgraph cluster_a { fillcolor=red; x } }"
      ),
      (
        "a radial and dashed group keeps its color", group,
        "digraph G { subgraph cluster_a { style=\"radial,dashed\"; fillcolor=\"red:blue\"; x } }",
        "digraph G { subgraph cluster_a { fillcolor=\"red:blue\"; x } }"
      ),
      (
        "a group gets the style of its parent again", group,
        "digraph G { style=filled; subgraph cluster_a { style=dashed; fillcolor=red; x } }",
        "digraph G { style=filled; subgraph cluster_a { fillcolor=red; x } }"
      ),
      (
        "a solid group gets the style of its parent again", group,
        "digraph G { style=filled; subgraph cluster_a { style=solid; x } }", "digraph G { style=filled; subgraph cluster_a { x } }"
      ),
      (
        "a group with a kind gets its look again", group,
        types + "subgraph cluster_a { kind=package; style=dashed; fillcolor=red; x } }",
        types + "subgraph cluster_a { kind=package; fillcolor=red; x } }"
      )
    )

  /** The name of the case, the text, and the text with the expected print. */
  val defaults: Vector[(String, String, String)] = Vector(
    ("the node has no style of its own", "digraph G { node [style=dashed]; a; b }", "digraph G { a; b [style=dashed] }"),
    ("the node has a style of its own", "digraph G { node [style=dashed]; a [style=bold]; b }", "digraph G { a; b [style=dashed] }"),
    (
      "the default fills the node", "digraph G { node [style=filled]; a [style=\"filled,dashed\", fillcolor=red]; b }",
      "digraph G { a; b [style=filled] }"
    )
  )

  /** The name of the case, the element, and the text of a graph with two attributes of the element. */
  val members: Vector[(String, ElementId, (String, String) => String)] = Vector(
    ("a node", node, (x, y) => s"digraph G { a [${List(x, y).filter(_.nonEmpty).mkString(", ")}] }"),
    ("a group", group, (x, y) => s"digraph G { subgraph cluster_a { ${statements(List(x, y).filter(_.nonEmpty))}x } }")
  )

  /** The name of the case, the element, the Mermaid text, and the text with the expected print. */
  val mermaid: Vector[(String, ElementId, String, String)] = Vector(
    ("a round node", node, "flowchart LR\n  a(x) --> b\n  style a fill:#f9f\n", "flowchart LR\n  a(x) --> b\n"),
    ("a round node with no CSS", node, "flowchart LR\n  a(x) --> b\n", "flowchart LR\n  a(x) --> b\n"),
    ("a square node", node, "flowchart LR\n  a[x] --> b\n  style a fill:#f9f\n", "flowchart LR\n  a[x] --> b\n"),
    (
      "a subgraph", group, "flowchart LR\n  subgraph a\n    x --> y\n  end\n  style a fill:#f9f\n",
      "flowchart LR\n  subgraph a\n    x --> y\n  end\n"
    )
  )
end StyleRemovalSpec
