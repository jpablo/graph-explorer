package org.jpablo.graphexplorer.gxcore.command

import munit.{Location, ScalaCheckSuite}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A write of a panel row whose value comes from the CSS of a Mermaid text: `style a fill:#f9f`, or `linkStyle 0 ...`.
  *
  * The model keeps the CSS as one text. The rows read each declaration of it as a value (`fillcolor` for `fill`).
  *
  * The laws, for a Mermaid text `t` with the declaration `d` of a row, and the same text `u` with no `d`:
  *   - The reset of the row gives the print of `u`. Thus each other declaration, the classes and the shape stay.
  *   - After the reset, the row has the value that a class gives, or no value.
  *   - A value that only a class gives does not change with a reset.
  *   - A write of an other row does not write the values of the CSS to the element.
  */
class MermaidRowResetSpec extends ScalaCheckSuite:
  import MermaidRowResetSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(graph: ViewerGraph): String = DiagramText.render(graph, DiagramFormat.Mermaid)

  private def run(graph: ViewerGraph, command: SourceCommand): ViewerGraph =
    SourceCommands.run(graph, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  /** The value that the row `row` of the elements `ids` shows. */
  private def rowValue(graph: ViewerGraph, ids: Set[ElementId], row: String): Option[String] =
    AttributesOps.elementAttributesUpdates(ElementIds(ids)).get(graph).statuses.get(AttributeId(row)).flatMap(_.toOption).map(_.toString)

  /** The graph after a write of the row `row` of `ids`. `None` is the reset of the row. */
  private def written(way: Way, graph: ViewerGraph, ids: Set[ElementId], row: String, value: Option[String]): ViewerGraph =
    val status = value.fold[AttrValueWithStatus](AttrStatus.Missing)(v => AttrStatus.Single(AttrValue(v)))
    val lens   = AttributesOps.elementAttributesUpdates(ElementIds(ids))
    val next   = lens.get(graph) + (AttributeId(row) -> status)
    way match
      case Way.Lens => lens.update(graph, next)
      case Way.Rows => AttributeForms.elements(graph, ids, next).foldLeft(graph)(run)
      case Way.Command =>
        run(graph, value.fold(SourceCommand.RemoveAttribute(ids, row))(v => SourceCommand.SetAttribute(ids, row, v)))

  /** Checks that the write gives the print of `expected`, also after a load. */
  private def checkWrite(source: String, ids: ViewerGraph => Set[ElementId], row: String, value: Option[String], expected: String)(using
      Location
  ): Unit =
    for way <- Way.values do
      val graph = parse(source)
      val text  = print(written(way, graph, ids(graph), row, value))
      assertNoDiff(text, print(parse(expected)), s"the write of $row ($way) gives a wrong text:\n$source")
      assertNoDiff(print(parse(text)), text, s"the text changes after a load ($way)")

  // ------------------------------------------------- the fault

  test("the reset of the Fill row removes the fill of `style a fill:#f9f`, and the round node stays"):
    val source = "flowchart TD\n  a(Round) --> b[Square]\n  style a fill:#f9f\n"
    for way <- Way.values do
      val graph = parse(source)
      assertEquals(rowValue(graph, node(graph), "fillcolor"), Some("#f9f"))
      val after = written(way, graph, node(graph), "fillcolor", None)
      assertEquals(rowValue(after, node(after), "fillcolor"), None, s"the row keeps its value ($way)")
      assert(!print(after).contains("style a"), print(after))
      assert(print(after).contains("a(Round)"), print(after))

  for kind <- Element.values; row <- kind.rows do
    test(s"the reset of the row ${row.attribute} of a ${kind.name} removes only `${row.declaration}`"):
      val all = kind.rows.map(_.declaration) :+ "rx:6px"
      checkWrite(kind.text(all), kind.ids, row.attribute, None, kind.text(all.filterNot(_ == row.declaration)))

    test(s"the reset of the row ${row.attribute} of a ${kind.name} removes a style line with one declaration"):
      checkWrite(kind.text(Vector(row.declaration)), kind.ids, row.attribute, None, kind.text(Vector.empty))

    test(s"the row ${row.attribute} of a ${kind.name} reads `${row.declaration}`, and it has no value after the reset"):
      for way <- Way.values do
        val graph = parse(kind.text(Vector(row.declaration)))
        assertEquals(rowValue(graph, kind.ids(graph), row.attribute), Some(row.value))
        val after = written(way, graph, kind.ids(graph), row.attribute, None)
        assertEquals(rowValue(after, kind.ids(after), row.attribute), None, s"$way")

    test(s"the reset of the row ${row.attribute} of a ${kind.name} after a new value removes the new value and the CSS"):
      for way <- Way.values do
        val graph = parse(kind.text(Vector(row.declaration, "rx:6px")))
        val ids   = kind.ids(graph)
        val after = written(way, written(way, graph, ids, row.attribute, Some(row.other)), ids, row.attribute, None)
        assertNoDiff(print(after), print(parse(kind.text(Vector("rx:6px")))), s"$way")

  // ------------------------------------------------- a new value takes the place of the declaration

  test("`solid` on a node with a dash in its CSS removes the dash"):
    val kind = Element.Node
    checkWrite(kind.text(Vector("stroke:#333", "stroke-dasharray:5 5")), kind.ids, "borderstyle", Some("solid"), kind.text(Vector("stroke:#333")))

  test("`solid` on a link with a dash in its CSS removes the dash"):
    val kind = Element.Link
    checkWrite(kind.text(Vector("stroke:#333", "stroke-dasharray:5 5")), kind.ids, "style", Some("solid"), kind.text(Vector("stroke:#333")))

  test("CSS as the `style` of a link keeps each declaration of that CSS, and it wins over the style line"):
    val kind = Element.Link
    val css  = "stroke:#f00,stroke-dasharray:3 3"
    for (before, after) <- Vector(
        Vector.empty                                  -> Vector("stroke:#f00", "stroke-dasharray:3 3"),
        Vector("stroke-width:2px")                    -> Vector("stroke-width:2px", "stroke:#f00", "stroke-dasharray:3 3"),
        Vector("stroke:#333", "stroke-dasharray:5 5") -> Vector("stroke:#f00", "stroke-dasharray:3 3")
      )
    do checkWrite(kind.text(before), kind.ids, "style", Some(css), kind.text(after))

  test("`none` in the Fill row removes the fill of the CSS"):
    for kind <- Vector(Element.Node, Element.Group) do
      checkWrite(kind.text(Vector("fill:#f9f", "stroke:#333")), kind.ids, "fillcolor", Some("none"), kind.text(Vector("stroke:#333")))

  // In Mermaid, a `;` ends a statement. A DOT gradient has one (`red;0.5:blue`).
  test("a value with a `;` gives the style line of the part before the `;`, and gx reads the text back"):
    for kind <- Element.values; row <- kind.rows if !row.declaration.startsWith("stroke-dasharray") do
      checkWrite(
        kind.text(Vector("rx:6px")), kind.ids, row.attribute, Some(s"${row.value};0.5:blue"),
        kind.text(Vector(row.declaration, "rx:6px"))
      )

  test("a dash pattern: `2 2` is dotted, `0` and `none` are solid, and each other pattern is dashed"):
    for (pattern, value) <- Vector("2 2" -> "dotted", "0" -> "solid", "none" -> "solid", "5 5" -> "dashed", "3" -> "dashed", "9 5 2" -> "dashed") do
      for (kind, row) <- Vector(Element.Node -> "borderstyle", Element.Link -> "style") do
        val graph = parse(kind.text(Vector(s"stroke-dasharray:$pattern")))
        assertEquals(rowValue(graph, kind.ids(graph), row), Some(value), s"$kind $pattern")

  // ------------------------------------------------- a class

  test("the reset of a row with a value in the style line and in a class gives the value of the class"):
    val classes = "  classDef x fill:#0f0,stroke:#00f\n"
    for kind <- Vector(Element.Node, Element.Group) do
      val source = kind.text(Vector("fill:#f9f", "color:#111"), classes, Some("x"))
      checkWrite(source, kind.ids, "fillcolor", None, kind.text(Vector("color:#111"), classes, Some("x")))
      for way <- Way.values do
        val graph = parse(source)
        val after = written(way, graph, kind.ids(graph), "fillcolor", None)
        assertEquals(rowValue(after, kind.ids(after), "fillcolor"), Some("#0f0"), s"$kind $way")

  test("the reset of a link gives the value of the default link style"):
    val default = "  linkStyle default stroke:#00f,stroke-width:3px\n"
    checkWrite(Element.Link.text(Vector("stroke:#f00"), default), Element.Link.ids, "color", None, Element.Link.text(Vector.empty, default))

  test("the reset of a row whose value comes only from a class changes nothing"):
    val cases = Vector(
      (Element.Node, "fillcolor", Element.Node.text(Vector("stroke:#333"), "  classDef x fill:#0f0\n", Some("x"))),
      (Element.Node, "fillcolor", Element.Node.text(Vector("stroke:#333"), "  classDef default fill:#0f0\n")),
      (Element.Node, "borderstyle", Element.Node.text(Vector("stroke:#333"), "  classDef x stroke-dasharray:5 5\n", Some("x"))),
      (Element.Group, "fillcolor", Element.Group.text(Vector("stroke:#333"), "  classDef x fill:#0f0\n", Some("x"))),
      (Element.Link, "color", Element.Link.text(Vector("stroke-width:2px"), "  linkStyle default stroke:#00f\n"))
    )
    for (kind, row, source) <- cases; way <- Way.values do
      val graph = parse(source)
      assert(rowValue(graph, kind.ids(graph), row).isDefined, s"precondition: the row shows the value of the class:\n$source")
      assertNoDiff(print(written(way, graph, kind.ids(graph), row, None)), print(graph), s"$way")

  test("the reset of two nodes removes the value of the node that has it in its style line"):
    val source   = "flowchart TD\n  classDef x fill:#f9f\n  a(Round) --> b[Square]:::x\n  style a fill:#f9f,stroke:#333\n"
    val expected = "flowchart TD\n  classDef x fill:#f9f\n  a(Round) --> b[Square]:::x\n  style a stroke:#333\n"
    checkWrite(source, _ => Set(NodeId("a"), NodeId("b")), "fillcolor", None, expected)

  // ------------------------------------------------- a write of an other row

  test("a write of an other row does not change the CSS declarations, and it writes no value of a class"):
    val style = Vector("stroke-width:0.5em", "stroke-dasharray:5 5", "font-size:12pt")
    for (kind, before) <- Vector(
        Element.Node  -> "  classDef x fill:#0f0,stroke:#00f\n",
        Element.Group -> "  classDef x fill:#0f0,stroke:#00f\n",
        Element.Link  -> "  linkStyle default stroke:#00f\n"
      )
    do
      val cls = Option.when(kind != Element.Link)("x")
      checkWrite(kind.text(style, before, cls), kind.ids, "fontcolor", Some("#123"), kind.text(style :+ "color:#123", before, cls))

  // ------------------------------------------------- the law, on many texts

  property("a sequence of resets gives the text with no declaration of these rows"):
    val gen =
      for
        kind         <- Gen.oneOf(Element.values.toVector)
        declarations <- Gen.someOf(kind.rows)
        resets       <- Gen.someOf(kind.rows)
        way          <- Gen.oneOf(Way.values.toVector)
        cls          <- Gen.oneOf(true, false)
      yield (kind, declarations.toVector, resets.toVector, way, cls && kind != Element.Link)
    forAllNoShrink(gen): (kind, declarations, resets, way, cls) =>
      def text(rows: Vector[CssRow]) =
        kind.text(rows.map(_.declaration), if cls then "  classDef x fill:#0f0,stroke:#00f,font-size:9px\n" else "", Option.when(cls)("x"))
      val graph = parse(text(declarations))
      val after = resets.foldLeft(graph)((g, row) => written(way, g, kind.ids(g), row.attribute, None))
      assertNoDiff(print(after), print(parse(text(declarations.filterNot(resets.contains)))))
end MermaidRowResetSpec

private object MermaidRowResetSpec:

  /** A write of a row: through the lens of the panel, with the commands of the panel, or with one command, as `gx set`. */
  enum Way derives CanEqual:
    case Lens, Rows, Command

  /** A row whose value comes from the CSS declaration `declaration`.
    *
    * @param value the value that the row shows
    * @param other an other value of the row
    */
  final case class CssRow(attribute: String, declaration: String, value: String, other: String) derives CanEqual

  private def common(stroke: String): Vector[CssRow] = Vector(
    CssRow(stroke, "stroke:#333", "#333", "red"),
    CssRow("penwidth", "stroke-width:4px", "4", "2"),
    CssRow("fontcolor", "color:#00f", "#00f", "red"),
    CssRow("fontname", "font-family:Arial", "Arial", "Verdana"),
    CssRow("fontsize", "font-size:20px", "20", "30")
  )

  private val fill = CssRow("fillcolor", "fill:#f9f", "#f9f", "red")

  /** The elements with a style line. The Border row of a subgraph has no effect with Mermaid (`MermaidReads.group`), so
    * the dash of a subgraph has no row.
    */
  enum Element(val name: String, val rows: Vector[CssRow]) derives CanEqual:
    case Node  extends Element("node", fill +: common("color") :+ CssRow("borderstyle", "stroke-dasharray:6 4", "dashed", "dotted"))
    case Group extends Element("subgraph", fill +: common("pencolor"))
    case Link  extends Element("link", common("color") :+ CssRow("style", "stroke-dasharray:6 4", "dashed", "bold"))

    /** A flowchart with a style line of the element, when `declarations` has a value. `before` comes before the nodes. */
    def text(declarations: Vector[String], before: String = "", cls: Option[String] = None): String =
      val (target, suffix) = this match
        case Node  => ("style a", cls.fold("")(c => s"  class a $c\n"))
        case Group => ("style g", cls.fold("")(c => s"  class g $c\n"))
        case Link  => ("linkStyle 0", "")
      val line = if declarations.isEmpty then "" else s"  $target ${declarations.mkString(",")}\n"
      s"flowchart TD\n$before  subgraph g [Group]\n    a(Round)\n  end\n  a --> b[Square]\n$line$suffix"

    def ids(graph: ViewerGraph): Set[ElementId] = this match
      case Node  => node(graph)
      case Group => Set(GroupId("g"))
      case Link  => graph.arrows.keySet.map(id => id: ElementId)

  def node(graph: ViewerGraph): Set[ElementId] = Set(NodeId("a"))
end MermaidRowResetSpec
