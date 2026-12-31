package org.jpablo.graphexplorer.gxcore.command

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidShapeAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidShapes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, Shape}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.{CallGraph, TypeHierarchy}

/** The commands of a form write give the same graph as the write of the new map through the lens of the form.
  *
  * Before D1, the rows of the selection toolbar, of the Diagram panel and of a table cell wrote through a lens: a
  * row changed one value of the map, and the lens wrote the whole map back. Now the rows send source commands
  * (`AttributeForms`). The behavior must not change, so each test here does a row write in the two ways and compares
  * the graphs and the printed text.
  */
class AttributeFormsSpec extends FunSuite:
  import AttributeFormsSpec.table

  // --------------------------------------------------------------- the selection toolbar

  test("a row of a DOT node, a DOT arrow and a DOT group"):
    val text = """digraph { subgraph cluster_g { label="G"; a [color=red, fillcolor=yellow, style=filled] } a -> b }"""
    val g    = parse(text)
    val a    = Set[ElementId](NodeId("a"))
    toolbar(text, a)(row("color", "blue"))
    toolbar(text, a)(remove("color"))
    toolbar(text, a)(row("fillcolor", "none"))
    toolbar(text, a)(row("style", "dashed"))
    toolbar(text, a)(row("label", "<b>A</b>", html = true))
    toolbar(text, g.arrows.keySet.map(id => id: ElementId))(row("color", "green"))
    toolbar(text, g.groupIds.filter(_.value != "%0").map(id => id: ElementId))(row("pencolor", "blue"))

  test("a row of a selection with shared and different values"):
    val text = """digraph { a [color=red, shape=box]; b [color=red, shape=ellipse]; c }"""
    val all  = Set[ElementId](NodeId("a"), NodeId("b"), NodeId("c"))
    toolbar(text, Set(NodeId("a"), NodeId("b")))(row("fontsize", "20"))
    toolbar(text, all)(row("shape", "diamond"))
    toolbar(text, all)(remove("color"))

  test("the port rows of an arrow"):
    val text = """digraph { a:n -> b:s:w; r [shape=record, label="<f1> x|<f2> y"]; a -> r:f1:e }"""
    val ids  = parse(text).arrows.keySet.map(id => id: ElementId)
    for id <- ids do
      toolbar(text, Set(id))(row("tailport", "s"))
      toolbar(text, Set(id))(remove("headport"))
      toolbar(text, Set(id))(row("color", "red"))

  test("a row under a notation, where the first style takes the style of the look"):
    val text = s"""digraph { notation="${TypeHierarchy.notation.id}"; t [kind=trait]; c [kind=class, style=dashed] }"""
    toolbar(text, Set(NodeId("t")))(row("fillstyle", "false"))
    toolbar(text, Set(NodeId("t"), NodeId("c")))(row("color", "red"))

  test("a row of a group with a fill color under a notation, where the look decides the fill"):
    // The look of `package` fills the group in a call graph, and it gives no fill in a type hierarchy.
    for notation <- Vector(TypeHierarchy.notation.id, CallGraph.notation.id); graph <- Vector("", "style=filled; ") do
      val text = s"""digraph { notation="$notation"; ${graph}subgraph cluster_g { kind=package; fillcolor=blue; label="G"; a } }"""
      toolbar(text, Set(GroupId("g")))(row("fontcolor", "red"))
      toolbar(text, Set(GroupId("g")))(row("fillcolor", "green"))
      toolbar(text, Set(GroupId("g")))(row(BorderStyle.attrId.value, "dashed"))

  test("a row of a Mermaid node with a class: the toolbar writes the values of the class to the node"):
    // The map of the toolbar has the values that the class gives, and the write of the lens gives them to the node.
    // The commands keep this behavior. A later change can stop it (see `AttributeForms.elements`).
    val text = "flowchart LR\n  classDef foo fill:#f00,stroke:#0f0\n  a:::foo --> b\n"
    val out  = toolbar(text, Set(NodeId("a")))(row("label", "Hello"))
    assert(out.contains("style a fill:#f00,stroke:#0f0"), out)

  test("a row of a Mermaid arrow with a default link style"):
    val text = "flowchart LR\n  a --> b\n  linkStyle default stroke:#00f\n"
    toolbar(text, parse(text).arrows.keySet.map(id => id: ElementId))(row("label", "x"))

  test("the Shape row of a Mermaid node removes the kept Mermaid name"):
    val text = "flowchart LR\n  a@{ shape: lin-rect }\n  b[(db)]\n  a --> b\n"
    toolbar(text, Set(NodeId("a")))(row("shape", "box"))
    toolbar(text, Set(NodeId("a"), NodeId("b")))(row("shape", "ellipse"))

  test("the Mermaid Shape row: each entry of the palette, and the reset"):
    val text = "flowchart LR\n  a\n  b@{ shape: lin-rect }\n  c(round)\n  d[(db)]\n  a --> b\n"
    val sets = Vector(Set("a"), Set("b"), Set("c"), Set("d"), Set("a", "b"), Set("b", "c", "d"))
    for names <- sets do
      val targets = names.map(n => NodeId(n): ElementId)
      for entry <- MermaidShapes.palette do
        toolbar(text, targets)(u => MermaidShapes.rowWrite(u, AttrStatus.Single(AttrValue(entry.name))))
      toolbar(text, targets)(u => MermaidShapes.rowWrite(u, AttrStatus.Missing))

  test("the Mermaid Shape row on a node whose kept name does not agree with its shape"):
    // The pick writes the kept name again with no change, and a new shape. The two go together: a new shape alone
    // removes the kept name (`MermaidShapes.forWrite`), and the write of the lens keeps it.
    val text = """digraph { a [shape=ellipse, mermaid_shape="lin-rect"] }"""
    toolbar(text, Set(NodeId("a")))(u => MermaidShapes.rowWrite(u, AttrStatus.Single(AttrValue("lin-rect"))))

  test("a write that changes no value sends no command"):
    val g       = parse("digraph { a [color=red] }")
    val targets = Set[ElementId](NodeId("a"))
    val current = AttributesOps.elementAttributesUpdates(ElementIds(targets)).get(g)
    assertEquals(AttributeForms.elements(g, targets, current), Vector.empty)
    assertEquals(AttributeForms.elements(g, Set.empty, row("color", "blue")(current)), Vector.empty)

  test("the toolbar sends one command for a write of several values"):
    // The Mermaid Shape row writes the shape, the kept name and the corners. They go to the elements in one write.
    val g       = parse("flowchart LR\n  a\n")
    val targets = Set[ElementId](NodeId("a"))
    val current = AttributesOps.elementAttributesUpdates(ElementIds(targets)).get(g)
    AttributeForms.elements(g, targets, MermaidShapes.rowWrite(current, AttrStatus.Single(AttrValue("lin-rect")))) match
      case Vector(SourceCommand.ChangeAttributes(t, changes)) =>
        assertEquals(t, targets)
        assertEquals(changes.map(_.attribute).toSet, Set(Shape.attrId.value, MermaidShapeAttr.value))
      case other => fail(s"expected one change-attributes, got $other")

  // --------------------------------------------------------------- the Diagram panel

  test("a row of the Diagram panel"):
    val text = """digraph { rankdir=LR; label="Old"; a -> b }"""
    diagram(text)(row("rankdir", "TB"))
    diagram(text)(row("nodesep", "1"))
    diagram(text)(remove("label"))
    diagram(text)(row("label", "<b>New</b>", html = true))
    diagram("flowchart LR\n  a --> b\n")(row("rankdir", "TB"))

  test("a write of the Diagram panel sends one diagram command for each changed row"):
    val g    = parse("""digraph { rankdir=LR; label="T" }""")
    val next = (row("rankdir", "TB") andThen remove("label") andThen row("title", "<i>x</i>", html = true))(
      AttributesOps.diagramAttributesUpdates.get(g)
    )
    assertEquals(
      AttributeForms.diagram(g, next).toSet,
      Set[SourceCommand](
        SourceCommand.SetDiagramAttribute("rankdir", "TB"),
        SourceCommand.RemoveDiagramAttribute("label"),
        SourceCommand.SetDiagramAttribute("title", "<i>x</i>", html = true)
      )
    )

  // --------------------------------------------------------------- the rows of a table cell

  test("a row of a table cell"):
    cell(table, List(0, 1))(row("bgcolor", "red"))
    cell(table, List(0, 1))(remove("bgcolor"))
    cell(table, List(0, 1))(row("bgcolor", ""))
    cell(table, List(0, 0))(row("color", "blue"))
    cell(table, List(0, 0))(row("port", "q"))
    cell(table, List(0, 0))(remove("port"))
    cell(table, List(0, 1))(row("align", "left"))

  test("a write of a cell row sends one cell command"):
    val g    = parse(table)
    val path = List(0, 1)
    val next = row("bgcolor", "red")(g.cellAttributesUpdates(NodeId("t"), path).getOrElse(fail("no cell")))
    assertEquals(
      AttributeForms.cell(g, NodeId("t"), path, next),
      Vector(SourceCommand.SetCellAttribute(NodeId("t"), path, "bgcolor", "red"))
    )

  // --------------------------------------------------------------- helpers

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(e), identity)

  private def formatOf(text: String): DiagramFormat = DiagramFormat.detect(text)

  /** A row write of `value` to `attribute`, as `RowBuilder.simpleInputVar` does it. */
  private def row(attribute: String, value: String, html: Boolean = false): AttributeUpdates => AttributeUpdates =
    val v = if html then AttrValue(AttrEq(value, html = true)) else AttrValue(value)
    u => MermaidShapes.afterRowWrite(u + (AttributeId(attribute) -> AttrStatus.Single(v)), AttributeId(attribute))

  /** The reset of a row. */
  private def remove(attribute: String): AttributeUpdates => AttributeUpdates =
    u => u + (AttributeId(attribute) -> AttrStatus.Missing)

  /** The graph after `commands`, as the viewer runs them: in order, in one edit. */
  private def run(graph: ViewerGraph, commands: Seq[SourceCommand])(using Location): ViewerGraph =
    commands.foldLeft(graph): (g, command) =>
      SourceCommands.run(g, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  /** Compare the two writes of a form, and give the printed text of the write of the commands. */
  private def same(text: String, viaLens: ViewerGraph, viaCommands: ViewerGraph)(using Location): String =
    assertEquals(viaCommands.elements, viaLens.elements)
    val printed = DiagramText.render(viaCommands, formatOf(text))
    assertEquals(printed, DiagramText.render(viaLens, formatOf(text)))
    printed

  private def toolbar(text: String, targets: Set[? <: ElementId])(write: AttributeUpdates => AttributeUpdates)(using
      Location
  ): String =
    val g    = parse(text)
    val ids  = targets.map(id => id: ElementId)
    val lens = AttributesOps.elementAttributesUpdates(ElementIds(ids))
    val next = write(lens.get(g))
    same(text, lens.update(g, next), run(g, AttributeForms.elements(g, ids, next)))

  private def diagram(text: String)(write: AttributeUpdates => AttributeUpdates)(using Location): String =
    val g    = parse(text)
    val lens = AttributesOps.diagramAttributesUpdates
    val next = write(lens.get(g))
    same(text, lens.update(g, next), run(g, AttributeForms.diagram(g, next)))

  private def cell(text: String, path: List[Int])(write: AttributeUpdates => AttributeUpdates)(using Location): String =
    val g      = parse(text)
    val node   = NodeId("t")
    val next   = write(g.cellAttributesUpdates(node, path).getOrElse(fail(s"no cell at $path")))
    val viaRow = g.updateCellAttributes(node, path, next).getOrElse(fail("no cell"))
    same(text, viaRow, run(g, AttributeForms.cell(g, node, path, next)))

object AttributeFormsSpec:
  /** A node `t` with an HTML-like table label, and an arrow to the port `p1` of its first cell. */
  val table: String =
    """digraph { a -> t:p1; t [shape=plain, label=<<table border="0" cellborder="0"><tr><td port="p1">A</td><td bgcolor="yellow" sides="LR">B</td></tr></table>>] }"""
