package org.jpablo.graphexplorer.gxcore.patch

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.command.{DiagramText, SourceCommand}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.FillColor
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{
  ArrowId,
  AttrStatus,
  AttributeId,
  AttributeUpdates,
  ElementId,
  ElementIds,
  GroupId,
  NodeId
}

import scala.collection.immutable.VectorMap

/** The patch planner on small DOT texts: one test for each kind of patch and each hard case of C.4. */
class DotPatchesSpec extends FunSuite:

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"no parse: $e"), identity)

  private def run(text: String, commands: SourceCommand*): Either[Fallback, Planned] =
    DotPatches.planCommands(text, parse(text), commands, DiagramText.parse)

  private def set(text: String, id: ElementId, key: String, value: String): Either[Fallback, Planned] =
    run(text, SourceCommand.SetAttribute(Set(id), key, value))

  private def remove(text: String, id: ElementId, key: String): Either[Fallback, Planned] =
    run(text, SourceCommand.RemoveAttribute(Set(id), key))

  /** `gx set --diagram key=value`: the lens of the Diagram panel. */
  private def setDiagram(text: String, key: String, value: String): Either[Fallback, Planned] =
    val before  = parse(text)
    val updates = AttributeUpdates(VectorMap(AttributeId(key) -> AttrStatus.Single(AttrValue(value))))
    DotPatches.plan(text, before, AttributesOps.diagramAttributesUpdates.update(before, updates), DiagramText.parse)

  private def arrow(text: String, source: String, target: String): ArrowId =
    parse(text).arrows.values
      .find(a => a.source == NodeId(source) && a.target == NodeId(target))
      .fold(fail(s"no arrow $source -> $target"))(_.id)

  private def patched(result: Either[Fallback, Planned]): String =
    result.fold(f => fail(s"no patch: $f"), _.text)

  private def assertPatch(result: Either[Fallback, Planned], expected: String)(using munit.Location): Unit =
    assertNoDiff(patched(result), expected)
    assertEquals(patched(result), expected)

  private def assertFallback(result: Either[Fallback, Planned], code: String)(using munit.Location): Unit =
    result match
      case Left(f)  => assertEquals(f.code, code, f.toString)
      case Right(p) => fail(s"expected a fallback '$code', got a patch:\n${p.text}")

  private val web = NodeId("web")

  // ------------------------------------------------------------- nodes

  test("a node: change one value"):
    assertPatch(set("digraph { web [color=blue]; }", web, "color", "red"), "digraph { web [color=red]; }")

  test("a node: a quoted value stays quoted"):
    assertPatch(set("""digraph { web [color="blue"] }""", web, "color", "red"), """digraph { web [color="red"] }""")

  test("a node: add an attribute to its list"):
    assertPatch(set("digraph { web [shape=box]; }", web, "color", "red"), "digraph { web [shape=box, color=red]; }")

  test("a node: add a list to its statement, and the comment after it stays"):
    assertPatch(
      set("digraph {\n  web;   // the web app\n}", web, "color", "red"),
      "digraph {\n  web [color=red];   // the web app\n}"
    )

  test("a node: add an attribute to a list with one attribute on each line"):
    val before =
      """digraph {
        |  web [
        |    shape=box,
        |    label="Web"
        |  ];
        |}""".stripMargin
    val after =
      """digraph {
        |  web [
        |    shape=box,
        |    label="Web",
        |    color=red
        |  ];
        |}""".stripMargin
    assertPatch(set(before, web, "color", "red"), after)

  test("a node with no statement of its own gets a statement at the end of the root graph"):
    assertPatch(
      set("digraph {\n  web -> api;\n}", web, "color", "red"),
      "digraph {\n  web -> api;\n  web [color=red];\n}"
    )

  test("a new statement on the line of the last statement: a `;` separates the two statements"):
    assertPatch(set("digraph G { a -> b }", NodeId("a"), "color", "red"), "digraph G { a -> b; a [color=red]; }")

  test("a new statement on a line of its own follows the file: no `;` when the statements have none"):
    assertPatch(
      set("digraph {\n  a -> b\n}", NodeId("a"), "color", "red"),
      "digraph {\n  a -> b\n  a [color=red]\n}"
    )

  test("a new group value on a line of its own follows the file too"):
    assertPatch(
      set("digraph {\n  subgraph cluster_a {\n    x\n  }\n}", GroupId("a"), "color", "red"),
      "digraph {\n  subgraph cluster_a {\n    x\n    color=red\n  }\n}"
    )

  test("a node in a subgraph with no statement of its own: the new statement goes to the root graph"):
    assertPatch(
      set("digraph { subgraph cluster_a { web -> api } }", web, "color", "red"),
      "digraph { subgraph cluster_a { web -> api } web [color=red]; }"
    )

  test("a node in a node list gets a statement of its own"):
    assertPatch(
      set("digraph {\n  web, api [color=blue];\n}", web, "color", "red"),
      "digraph {\n  web, api [color=blue];\n  web [color=red];\n}"
    )

  test("a default after the statement of a node does not reach the node, and the other node keeps it"):
    assertPatch(
      set("digraph {\n  web;\n  node [color=blue];\n  api;\n}", web, "color", "red"),
      "digraph {\n  web [color=red];\n  node [color=blue];\n  api;\n}"
    )

  test("an inherited value: an edit on the node adds an own value"):
    assertPatch(
      set("digraph {\n  node [color=blue];\n  web;\n}", web, "color", "red"),
      "digraph {\n  node [color=blue];\n  web [color=red];\n}"
    )

  test("a node: remove an attribute"):
    assertPatch(remove("digraph { web [color=red, shape=box]; }", web, "color"), "digraph { web [shape=box]; }")

  test("a node: remove the last attribute of a list"):
    assertPatch(remove("digraph { web [shape=box, color=red]; }", web, "color"), "digraph { web [shape=box]; }")

  test("a node: remove the only attribute removes the list"):
    assertPatch(remove("digraph { web [color=red]; }", web, "color"), "digraph { web; }")

  // The reset tests are in DefaultResetSpec.
  test("a node: remove an inherited value changes nothing"):
    for (text, key) <- Vector(
        "digraph { node [color=blue]; web; }"                     -> "color",
        "digraph { node [style=filled, fillcolor=blue]; web; }" -> "fillcolor"
      )
    do assertPatch(remove(text, web, key), text)

  // An edit of the model always gives the value of the statement. Thus these two models come from a different edit: it
  // removes the value of an element, and the element does not get the value of the statement.
  test("a model with no value in place of an inherited value has no patch"):
    val text   = "digraph { node [color=blue]; edge [color=red]; web; a -> b; }"
    val before = parse(text)
    val color  = AttributeId("color")
    val noNodeColor =
      before.modifyElements.using(e => e.copy(nodes = e.nodes.transform((_, n) => n.modifyAttrs.using(_ - color))))
    val noArrowColor =
      before.modifyElements.using(e => e.copy(arrows = e.arrows.transform((_, a) => a.modifyAttrs.using(_ - color))))
    for after <- Vector(noNodeColor, noArrowColor) do
      assertFallback(DotPatches.plan(text, before, after, DiagramText.parse), "inherited-value")

  test("a node: a new style with no fill leaves the unused fillcolor of the default in the text"):
    assertPatch(
      set("digraph { node [style=filled, fillcolor=blue]; web [color=red]; }", web, "style", "dashed"),
      "digraph { node [style=filled, fillcolor=blue]; web [color=red, style=dashed]; }"
    )

  test("no change gives the same text (L2)"):
    val text   = "digraph { web [color=red]; }"
    val result = set(text, web, "color", "red")
    assertEquals(result.map(_.patch), Right(TextPatch.empty))
    assertEquals(patched(result), text)

  test("style: the patch writes the one style string, and the text agrees with the model edit"):
    val text   = "digraph { web [style=rounded]; }"
    val result = set(text, web, "fillcolor", "yellow")
    val after  = patched(result)
    assert(after.startsWith("digraph { web ["), after)
    assert(after.contains("fillcolor=yellow"), after)

  // ------------------------------------------------------------- arrows

  test("an arrow: change one value"):
    val text = "digraph { a -> b [color=blue]; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "red"), "digraph { a -> b [color=red]; }")

  test("an arrow: add a list"):
    val text = "digraph { a -> b; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "red"), "digraph { a -> b [color=red]; }")

  test("an arrow in a statement with more than two ends: the statement splits"):
    val text = "digraph { a -> b -> c [color=gray]; }"
    assertPatch(
      set(text, arrow(text, "b", "c"), "color", "red"),
      "digraph { a -> b [color=gray]; b -> c [color=red]; }"
    )

  test("an arrow in a statement with a subgraph end has no patch"):
    val text = "digraph { a -> {b c} }"
    assertFallback(set(text, arrow(text, "a", "b"), "color", "red"), "shared-statement")

  test("an arrow: set style adds it to the list"):
    val text = "digraph { a -> b [label=\"go\", weight=2]; }"
    assertPatch(set(text, arrow(text, "a", "b"), "style", "dashed"), "digraph { a -> b [label=\"go\", weight=2, style=dashed]; }")

  test("an arrow: set style under an edge default"):
    val text = "digraph {\n  edge [color=gray, arrowhead=vee];\n  a -> b [label=\"go\", weight=2];\n}"
    assertPatch(
      set(text, arrow(text, "a", "b"), "style", "dashed"),
      "digraph {\n  edge [color=gray, arrowhead=vee];\n  a -> b [label=\"go\", weight=2, style=dashed];\n}"
    )

  test("an arrow: remove an attribute"):
    val text = "digraph { a -> b [color=blue, style=dashed]; }"
    assertPatch(remove(text, arrow(text, "a", "b"), "color"), "digraph { a -> b [style=dashed]; }")

  // `dot -Tcanon` gives the same arrows for each result: the list of the arrow wins over the port of the arrow end.

  test("an arrow with a port in the arrow end: a new port goes in the list"):
    val text = "digraph { c:s -> d; /* keep */ }"
    assertPatch(set(text, arrow(text, "c", "d"), "tailport", "n"), "digraph { c:s -> d [tailport=n]; /* keep */ }")
    val head = "digraph { c -> d:s [color=red]; }"
    assertPatch(set(head, arrow(head, "c", "d"), "headport", "n"), "digraph { c -> d:s [color=red, headport=n]; }")

  test("an arrow with a port in the arrow end and in the list: a new port changes the list"):
    val text = "digraph { c:s -> d [tailport=n]; }"
    for port <- List("w", "s") do
      assertPatch(set(text, arrow(text, "c", "d"), "tailport", port), s"digraph { c:s -> d [tailport=$port]; }")

  test("an arrow with a port in the arrow end: the removal of the port writes an empty value"):
    val removed = "digraph { c:s -> d [tailport=\"\"]; }"
    for text <- List("digraph { c:s -> d; }", "digraph { c:s -> d [tailport=n]; }") do
      assertPatch(remove(text, arrow(text, "c", "d"), "tailport"), removed)
    assertEquals(parse(removed).arrows.values.map(_.drawnSourcePort).toList, List(None))

  test("a chain with ports in the arrow ends: a new port of one arrow splits the statement"):
    val text = "digraph { a:s -> b:n -> c; }"
    assertPatch(
      set(text, arrow(text, "b", "c"), "tailport", "e"),
      "digraph { a:s -> b:n; b:n -> c [tailport=e]; }"
    )

  // ------------------------------------------- the arrows of a strict graph

  // In a strict graph, each statement with the same two ends writes the same arrow, and the last write wins. `dot
  // -Tcanon` gives one arrow with the edited value for each result.

  test("strict: a new value replaces the last value of the arrow"):
    val text = "strict digraph { a -> b [color=red]; a -> b [color=blue]; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "green"), "strict digraph { a -> b [color=red]; a -> b [color=green]; }")
    val first = "strict digraph { a -> b [color=red]; a -> b [label=x]; }"
    assertPatch(set(first, arrow(first, "a", "b"), "color", "green"), "strict digraph { a -> b [color=green]; a -> b [label=x]; }")

  test("strict: a value that no statement sets goes in the last statement of the arrow"):
    val text = "strict digraph { a -> b; a -> c; a -> b; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "red"), "strict digraph { a -> b; a -> c; a -> b [color=red]; }")
    val other = "strict graph { a -- b; b -- a; }"
    assertPatch(set(other, arrow(other, "a", "b"), "color", "red"), "strict graph { a -- b; b -- a [color=red]; }")

  test("strict: a remove takes the value out of each statement of the arrow"):
    val text = "strict digraph { a -> b [color=red]; a -> b [color=blue, label=x]; }"
    assertPatch(remove(text, arrow(text, "a", "b"), "color"), "strict digraph { a -> b; a -> b [label=x]; }")

  test("strict: a removal gives the edge default of the first statement of the arrow, and not of a later statement"):
    val later = "strict digraph { a -> b [color=red]; edge [color=blue]; a -> b; }"
    assertPatch(remove(later, arrow(later, "a", "b"), "color"), "strict digraph { a -> b; edge [color=blue]; a -> b; }")
    val first = "strict digraph { edge [color=blue]; a -> b; a -> b [color=red]; }"
    assertPatch(remove(first, arrow(first, "a", "b"), "color"), "strict digraph { edge [color=blue]; a -> b; a -> b; }")

  test("strict: a new port goes after the last port of the arrow"):
    val text = "strict digraph { a -> b [tailport=n]; a:s -> b; }"
    assertPatch(set(text, arrow(text, "a", "b"), "tailport", "e"), "strict digraph { a -> b [tailport=n]; a:s -> b [tailport=e]; }")
    // `tailport` is the port of `a`, also in the statement with the other order of the ends.
    val other = "strict graph { a:s -- b; b:n -- a:e; }"
    assertPatch(set(other, arrow(other, "a", "b"), "tailport", "w"), "strict graph { a:s -- b; b:n -- a:e [tailport=w]; }")

  test("strict: an edit of an arrow in a chain with a duplicate"):
    val text = "strict digraph { a -> b -> c; a -> b [color=red]; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "blue"), "strict digraph { a -> b -> c; a -> b [color=blue]; }")
    assertPatch(set(text, arrow(text, "b", "c"), "color", "blue"), "strict digraph { a -> b; b -> c [color=blue]; a -> b [color=red]; }")

  test("strict: a chain that writes the arrow two times splits at each arrow"):
    val text = "strict digraph { a -> b -> a -> b; }"
    assertPatch(
      set(text, arrow(text, "a", "b"), "color", "red"),
      "strict digraph { a -> b [color=red]; b -> a; a -> b [color=red]; }"
    )

  test("strict: a statement with a subgraph end has no patch when it also writes other arrows"):
    val text = "strict digraph { a -> b; a -> {b c} [color=red]; }"
    assertFallback(set(text, arrow(text, "a", "b"), "color", "blue"), "shared-statement")

  // The attribute `key` is the name of an arrow. Two statements with the same ends and the same key write one arrow.

  test("key: an edit changes the last statement of the arrow with that key"):
    val text = "digraph { a -> b [key=x, color=red]; a -> b [key=x, color=blue]; }"
    assertPatch(
      set(text, arrow(text, "a", "b"), "color", "green"),
      "digraph { a -> b [key=x, color=red]; a -> b [key=x, color=green]; }"
    )

  test("key: an edit skips a statement that writes nothing"):
    // In a strict graph, the second statement has a new key, thus it writes nothing.
    val text = "strict digraph { a -> b; a -> b [key=x, color=red]; }"
    assertPatch(set(text, arrow(text, "a", "b"), "color", "blue"), "strict digraph { a -> b [color=blue]; a -> b [key=x, color=red]; }")

  test("key: a new key for the only arrow between two nodes is a patch"):
    val text = "digraph { a -> b; }"
    assertPatch(set(text, arrow(text, "a", "b"), "key", "x"), "digraph { a -> b [key=x]; }")

  test("key: an edit of a key that changes the number of arrows gives no patch"):
    val joins = "digraph { a -> b [key=x]; a -> b [key=y]; }"
    assertFallback(set(joins, arrow(joins, "a", "b"), "key", "y"), "disagrees")
    val splits = "digraph { a -> b [key=x]; a -> b [key=x, color=red]; }"
    assertFallback(remove(splits, arrow(splits, "a", "b"), "key"), "disagrees")

  test("key: a print of the whole text keeps the key"):
    val text = DiagramText.render(parse("digraph { a -> b [key=x]; a -> b [key=y]; }"))
    assertEquals(parse(text).arrows.values.flatMap(_.attributes.get(AttributeId("key"))).map(_.toString).toSet, Set("x", "y"))

  test("key: a print of the whole text keeps the form of the key, so it joins no arrows"):
    // `<x>` and `x` are two names. With the same form, the next read finds only one arrow.
    val text = DiagramText.render(parse("digraph { a -> b [key=<x>, color=red]; a -> b [key=x]; a -> b [key=\"<b>x</b>\"] }"))
    assertEquals(parse(text).arrows.size, 3, text)
    assert(text.contains("key=<x>") && text.contains("key=\"x\"") && text.contains("key=\"<b>x</b>\""), text)

  test("key: a new HTML-like value of a key keeps its form in a patch"):
    val text = "digraph { a -> b [key=<x>]; a -> b [key=x, color=red]; }"
    val red  = parse(text).arrows.collectFirst { case (id, a) if a.attributes.get(AttributeId("color")).isDefined => id }.get
    assertPatch(set(text, red, "color", "blue"), "digraph { a -> b [key=<x>]; a -> b [key=x, color=blue]; }")

  test("a node list as an end: an edit of all its arrows is a patch, and it keeps the ports"):
    val text   = "digraph { a:n, b:s -> c; }"
    val arrows = parse(text).arrows.keys.map(id => id: ElementId).toSet
    assertPatch(
      run(text, SourceCommand.SetAttribute(arrows, "color", "red")),
      "digraph { a:n, b:s -> c [color=red]; }"
    )
    assertFallback(set(text, arrow(text, "a", "c"), "color", "red"), "shared-statement")

  test("a node list as an end: a print of the whole text keeps the ports and makes no group"):
    val graph = parse("digraph { a:n, b:s -> c:w, d }")
    assertEquals(graph.groups.size, 0)
    def ports(g: ViewerGraph) =
      g.arrows.values.toVector.sortBy(_.seq).map: a =>
        (a.source.value, a.drawnSourcePort.getOrElse(""), a.target.value, a.drawnTargetPort.getOrElse(""))
    val expected = Vector(("a", "n", "c", "w"), ("a", "n", "d", ""), ("b", "s", "c", "w"), ("b", "s", "d", ""))
    assertEquals(ports(graph), expected)
    assertEquals(ports(parse(DiagramText.render(graph))), expected)

  // ------------------------------------------------------------- groups

  test("a group: change one value"):
    assertPatch(
      set("""digraph { subgraph cluster_a { label="A"; x } }""", GroupId("a"), "label", "B"),
      """digraph { subgraph cluster_a { label="B"; x } }"""
    )

  test("a group: a new value goes at the end of the body"):
    assertPatch(
      set("digraph {\n  subgraph cluster_a {\n    x;\n  }\n}", GroupId("a"), "color", "red"),
      "digraph {\n  subgraph cluster_a {\n    x;\n    color=red;\n  }\n}"
    )

  // M.15 (question 3): an edit of a graph value gets to the inner groups that inherit it, as in Graphviz.
  test("a group: a value that a later inner group inherits changes in place, and the inner group gets the new value"):
    assertPatch(
      set("""digraph { subgraph cluster_a { label="A"; subgraph cluster_b { b } } }""", GroupId("a"), "label", "Z"),
      """digraph { subgraph cluster_a { label="Z"; subgraph cluster_b { b } } }"""
    )

  // The model gives a new value no place, and a value with no place is at the top of its scope (`AttributePlaces`).
  // Thus the inner groups get the new value, and the patch must write it before them.
  test("a group with an inner group: a new value goes at the top of the body, so the inner group gets it"):
    assertPatch(
      set("digraph {\n  subgraph cluster_a {\n    subgraph cluster_b {\n      b;\n    }\n  }\n}", GroupId("a"), "color", "red"),
      "digraph {\n  subgraph cluster_a {\n    color=red;\n    subgraph cluster_b {\n      b;\n    }\n  }\n}"
    )

  test("a group with an inner group on one line: the new value goes before the first statement, with a `;`"):
    assertPatch(
      set("digraph { subgraph cluster_a { subgraph cluster_b { b } } }", GroupId("a"), "color", "red"),
      "digraph { subgraph cluster_a { color=red; subgraph cluster_b { b } } }"
    )

  test("the diagram with a group: a new value goes at the top of the root body"):
    assertPatch(
      setDiagram("digraph {\n  a;\n  subgraph cluster_x {\n    b;\n  }\n}", "bgcolor", "yellow"),
      "digraph {\n  bgcolor=yellow;\n  a;\n  subgraph cluster_x {\n    b;\n  }\n}"
    )

  test("a group: remove a value that the parent also sets: the group gets the value of the parent"):
    assertPatch(
      remove("digraph { color=blue; subgraph cluster_a { color=red; b } }", GroupId("a"), "color"),
      "digraph { color=blue; subgraph cluster_a { b } }"
    )

  // The model has `style=solid` for a group with only default style parts. The patch writes it only when the group
  // inherits a style that `solid` changes.
  private def removeFill(text: String, id: GroupId): Either[Fallback, Planned] = set(text, id, "fillcolor", "none")

  test("a group: the removal of the fill in a filled group writes style=solid"):
    assertPatch(
      removeFill("digraph { subgraph cluster_a { style=filled; a; subgraph cluster_b { b } } }", GroupId("b")),
      "digraph { subgraph cluster_a { style=filled; a; subgraph cluster_b { b; style=solid; } } }"
    )
    // Here the fill comes from the diagram, through a group with no style of its own.
    assertPatch(
      removeFill("digraph { style=filled; subgraph cluster_a { a; subgraph cluster_b { b } } }", GroupId("b")),
      "digraph { style=filled; subgraph cluster_a { a; subgraph cluster_b { b; style=solid; } } }"
    )

  test("a group: the removal of its own fill writes style=solid only when the parent gives a fill"):
    assertPatch(
      removeFill("digraph { subgraph cluster_a { style=filled; a } }", GroupId("a")),
      "digraph { subgraph cluster_a { a } }"
    )
    assertPatch(
      removeFill("digraph { style=rounded; subgraph cluster_a { style=filled; a } }", GroupId("a")),
      "digraph { style=rounded; subgraph cluster_a { style=solid; a } }"
    )

  test("a group: the parent resets the style of the diagram, thus the removal of the fill changes no text"):
    val text = "digraph { style=filled; subgraph cluster_a { style=solid; a; subgraph cluster_b { b } } }"
    assertPatch(removeFill(text, GroupId("b")), text)

  test("a group before the style of its parent does not inherit it, thus the removal of the fill changes no text"):
    val text = "digraph { subgraph cluster_a { subgraph cluster_b { b } style=filled } }"
    assertPatch(removeFill(text, GroupId("b")), text)

  test("a group: a set of style=solid writes it, also with no inherited style"):
    assertPatch(
      set("digraph { subgraph cluster_a { a } }", GroupId("a"), "style", "solid"),
      "digraph { subgraph cluster_a { a; style=solid; } }"
    )

  test("a group whose parent group does not exist: the edit is not an attribute edit, and the diff does not fail"):
    val before = parse("digraph { style=filled; subgraph cluster_a { subgraph cluster_b { b } } }")
    val noFill = before.updateAttributes(ElementIds.from(GroupId("b")), AttributeUpdates.of(FillColor -> FillColor.none))
    val after  = noFill.modifyElements.using(e => e.copy(groups = e.groups - GroupId("a")))
    assert(DotPatches.diff(before, after).isLeft)

  // ------------------------------------------------------------- other

  test("a Mermaid text has no patch"):
    assertFallback(set("flowchart LR\n  web --> api\n", web, "fillcolor", "red"), "not-dot")

  test("only attribute edits have a patch"):
    assertFallback(run("digraph { web }", SourceCommand.Group(Set(web), "x", html = false)), "not-attribute-edit")

  test("the A.5 example keeps its comments: one statement changes"):
    val text   = scala.io.Source.fromResource("patch/payments-before.dot").mkString
    val result = set(text, web, "color", "red")
    assertEquals(patched(result), text.replace("    web;   // the web app", "    web [color=red];   // the web app"))
