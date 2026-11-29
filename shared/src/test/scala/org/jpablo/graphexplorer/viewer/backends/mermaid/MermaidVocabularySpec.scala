package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.{MermaidShapeAttr, ShapeClassPrefix}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLinks.{End, Link, Stroke}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{ArrowHead, ArrowTail, CornerStyle, Shape, Style}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** The shared table of the Mermaid shapes and links (`MermaidShapes`, `MermaidLinks`), and the reader, the printer and
  * the JVM parser that read it. The oracle with real Mermaid is `MermaidRoundTripLossSpec` (viewer).
  */
class MermaidVocabularySpec extends FunSuite:

  /** The facts that Mermaid reads from a flowchart: the shape of each node, and the type, stroke and length of each
    * link. Here the JVM parser reads them.
    */
  private def factsOf(text: String): (Map[String, String], Vector[String]) =
    val g = MermaidFlowchartParser.parse(text).fold(e => fail(s"the JVM parser rejects: $e\n$text"), identity)
    val shapes = g.vertices.values.map(v => v.id -> v.shape.getOrElse("-")).toMap
    val links = g.edges.toVector.map: e =>
      val l = MermaidLinks.fromFacts(e.edgeType, e.stroke, e.length)
      s"${e.start}->${e.end} ${l.typeName} ${l.stroke} ${l.length}"
    (shapes, links)

  /** The text that the app writes after a canvas edit of `text`. */
  private def printed(text: String): String =
    val g = MermaidFlowchartParser.parse(text).fold(e => fail(s"the JVM parser rejects: $e\n$text"), identity)
    viewerGraphToMermaidText(toViewerGraph(g))

  private def graphOf(nodes: (String, Attributes)*)(arrows: Arrow*): ViewerGraph =
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap.from(nodes.map((id, a) => NodeId(id) -> ViewerNode.nodeNoDefaults(NodeId(id), a))),
        arrows = arrows.map(a => a.id -> a).toMap
      )
    )

  /** Each link that Mermaid can read. An invisible link has no ends. */
  private val allLinks: Seq[Link] =
    for
      end    <- End.values.toSeq
      double <- Seq(false, true) if !(double && end == End.NoEnd)
      stroke <- Stroke.values.toSeq if stroke != Stroke.invisible || (end == End.NoEnd && !double)
      length <- 1 to 4
    yield Link(end, double, stroke, length)

  // ------------------------------------------------------------------ the shape table

  test("each Mermaid shape name has a DOT form with a shape that Graphviz knows"):
    val dotShapes = Shape.values.map(_.toString).toSet
    val bad = MermaidShapes.names.filterNot(n => MermaidShapes.dotForm(n).exists(f => dotShapes.exists(_.equalsIgnoreCase(f.shape))))
    assertEquals(bad, Vector.empty)

  test("each bracket form has a name in the table"):
    MermaidShapes.brackets.foreach((_, _, name) => assert(MermaidShapes.dotForm(name).isDefined, name))

  test("each name is a bracket name or a name of the shape data"):
    val neither = MermaidShapes.names.filter(n => MermaidShapes.bracketsOf(n).isEmpty && !MermaidShapes.isShapeDataName(n))
    assertEquals(neither, Vector.empty)

  test("an exact DOT form gives its Mermaid name, and that name gives the DOT form back"):
    MermaidShapes.names.foreach: name =>
      val form = MermaidShapes.dotForm(name).get
      MermaidShapes.nameOf(form).foreach(n => assertEquals(MermaidShapes.dotForm(n), Some(form), s"$name -> $n"))

  test("the printer writes each shape name back, and the JVM parser reads the same name"):
    val text = MermaidShapes.names.zipWithIndex
      .map((name, i) => f"  n$i%03d" + MermaidShapes.bracketsOf(name).fold(s"@{ shape: $name, label: \"L\" }")((o, c) => s"${o}L$c"))
      .mkString("flowchart LR\n", "\n", "\n")
    val (before, _) = factsOf(text)
    assertEquals(before.size, MermaidShapes.names.size)
    val out        = printed(text)
    val (after, _) = factsOf(out)
    assertEquals(after, before, out)
    assert(!out.contains(ShapeClassPrefix), out)

  test("a DOT shape with an exact Mermaid name keeps the shape through the Mermaid text"):
    MermaidShapes.dotShapesWithName.filterNot(Set("stadium", "trapezoid")).foreach: dot =>
      val g    = graphOf("a" -> Attributes.of(Shape.attrId.value -> dot))()
      val text = viewerGraphToMermaidText(g)
      assert(!text.contains(ShapeClassPrefix), text)
      val back = toViewerGraph(MermaidFlowchartParser.parse(text).fold(fail(_), identity))
      assertEquals(back.nodes(NodeId("a")).attributes.get(Shape.attrId).map(_.toString), Some(dot), text)
      assertEquals(back.nodes(NodeId("a")).attributes.get(MermaidShapeAttr), None, text)

  test("the reader keeps a Mermaid name only when the DOT form does not give it back"):
    val g = toViewerGraph(
      MermaidFlowchartParser
        .parse("flowchart LR\n  a@{ shape: doc, label: \"A\" }\n  b[\\B\\]\n  c[/C/]\n  d[D]")
        .fold(fail(_), identity)
    )
    def attrs(id: String) = g.nodes(NodeId(id)).attributes
    assertEquals(attrs("a").get(Shape.attrId).map(_.toString), Some("note"))
    assertEquals(attrs("a").get(MermaidShapeAttr).map(_.toString), Some("doc"))
    assertEquals(attrs("b").get(Shape.attrId).map(_.toString), Some("parallelogram"))
    assertEquals(attrs("b").get(MermaidShapeAttr).map(_.toString), Some("lean_left"))
    assertEquals(attrs("c").get(MermaidShapeAttr), None)
    assertEquals(attrs("d").get(MermaidShapeAttr), None)

  test("the printer ignores a kept Mermaid name that does not match the DOT form of the node"):
    val g = graphOf("a" -> Attributes.of("label" -> "A", "shape" -> "diamond", MermaidShapeAttr.value -> "doc"))()
    val text = viewerGraphToMermaidText(g)
    assert(text.contains("a{A}"), text)
    assert(!text.contains("doc"), text)

  test("the printer writes a rounded box for a kept box shape with rounded corners"):
    val g = graphOf(
      "a" -> Attributes.of("label" -> "A", "shape" -> "box", MermaidShapeAttr.value -> "lin-rect", CornerStyle.attrId.value -> "rounded")
    )()
    assert(viewerGraphToMermaidText(g).contains("a(A)"), viewerGraphToMermaidText(g))

  test("a write of the shape removes the kept Mermaid name, and other writes keep it"):
    val g = graphOf("a" -> Attributes.of("label" -> "A", "shape" -> "box", MermaidShapeAttr.value -> "lin-rect"))()
    val ids = ElementIds.from(NodeId("a"))
    val shapeWrite = g.updateAttributes(ids, AttributeUpdates.of(Shape -> Shape.box))
    assertEquals(shapeWrite.nodes(NodeId("a")).attributes.get(MermaidShapeAttr), None)
    val fillWrite = g.updateAttributes(ids, AttributeUpdates(Map(AttributeId("fillcolor") -> AttrStatus.Single(AttrValue("red")))))
    assertEquals(fillWrite.nodes(NodeId("a")).attributes.get(MermaidShapeAttr).map(_.toString), Some("lin-rect"))
    // A row writes all the attributes of the element, the kept name too. Only the row can say that the shape changed.
    val all = g.getAttributesUpdatesById(ids) + (Shape.attrId -> AttrStatus.Single(AttrValue("box")))
    assertEquals(g.updateAttributes(ids, all).nodes(NodeId("a")).attributes.get(MermaidShapeAttr).map(_.toString), Some("lin-rect"))
    val row = MermaidShapes.afterRowWrite(all, Shape.attrId)
    assertEquals(g.updateAttributes(ids, row).nodes(NodeId("a")).attributes.get(MermaidShapeAttr), None)

  test("a shape in the shape data gets its classes on a class line"):
    val g    = graphOf("a" -> Attributes.of("label" -> "A", "shape" -> "note", MermaidShapeAttr.value -> "doc", "mermaid_class" -> "hot"))()
    val text = viewerGraphToMermaidText(g)
    assert(text.contains("a@{ shape: doc, label: \"A\" }\n"), text)
    assert(text.contains("class a hot"), text)

  // ------------------------------------------------------------------ the link table

  test("each link token reads back to the same link"):
    allLinks.foreach(l => assertEquals(MermaidLinks.decode(l.token), Some(l), l.token))

  test("the link tokens read as Mermaid 11.12 reads them (FlowDB.destructEndLink)"):
    val cases = Map(
      "-->"    -> ("arrow_point", Stroke.normal, 1),
      "--->"   -> ("arrow_point", Stroke.normal, 2),
      "---"    -> ("arrow_open", Stroke.normal, 1),
      "----"   -> ("arrow_open", Stroke.normal, 2),
      "-.-"    -> ("arrow_open", Stroke.dotted, 1),
      "-..->"  -> ("arrow_point", Stroke.dotted, 2),
      "==>"    -> ("arrow_point", Stroke.thick, 1),
      "===="   -> ("arrow_open", Stroke.thick, 2),
      "~~~"    -> ("arrow_open", Stroke.invisible, 1),
      "~~~~"   -> ("arrow_open", Stroke.invisible, 2),
      "--o"    -> ("arrow_circle", Stroke.normal, 1),
      "--x"    -> ("arrow_cross", Stroke.normal, 1),
      "o--o"   -> ("double_arrow_circle", Stroke.normal, 1),
      "x==x"   -> ("double_arrow_cross", Stroke.thick, 1),
      "<-.->"  -> ("double_arrow_point", Stroke.dotted, 1),
      "<==>"   -> ("double_arrow_point", Stroke.thick, 1),
      // Mermaid reads the start of `<---` as a part of the line.
      "<---"   -> ("arrow_open", Stroke.normal, 2)
    )
    cases.foreach: (token, want) =>
      val l = MermaidLinks.decode(token).getOrElse(fail(s"not a link: $token"))
      assertEquals((l.typeName, l.stroke, l.length), want, token)
    assertEquals(MermaidLinks.decode("->"), None)

  test("the JVM parser reads the circle, cross and invisible links and the length (ADR 0005, defect 3)"):
    val (_, links) = factsOf("flowchart LR\n  a --o b\n  b --x c\n  c ~~~ d\n  d ---> e\n  e x--x f\n  f -..- g")
    assertEquals(
      links,
      Vector(
        "a->b arrow_circle normal 1",
        "b->c arrow_cross normal 1",
        "c->d arrow_open invisible 1",
        "d->e arrow_point normal 2",
        "e->f double_arrow_cross normal 1",
        "f->g arrow_open dotted 2"
      )
    )

  test("each link keeps its type, stroke and length through a canvas edit"):
    val text = allLinks.zipWithIndex
      .map((l, i) => f"  n$i%03d ${l.token} m$i%03d")
      .mkString("flowchart LR\n", "\n", "\n")
    val (_, before) = factsOf(text)
    val out         = printed(text)
    val (_, after)  = factsOf(out)
    assertEquals(after.sorted, before.sorted, out)

  test("the reader gives a link its DOT form"):
    val g = toViewerGraph(MermaidFlowchartParser.parse("flowchart LR\n  a --o b\n  b x-.-x c\n  c ~~~~ d").fold(fail(_), identity))
    def attrs(src: String) = g.arrows.values.find(_.source == NodeId(src)).get.attributes
    def get(src: String, key: AttributeId) = attrs(src).get(key).map(_.toString)
    assertEquals(get("a", ArrowHead.attrId), Some("dot"))
    assertEquals(get("a", ArrowTail.attrId), None)
    assertEquals((get("b", ArrowHead.attrId), get("b", ArrowTail.attrId), get("b", Style.attrId)), (Some("tee"), Some("tee"), Some("dashed")))
    assertEquals((get("c", ArrowHead.attrId), get("c", Style.attrId), get("c", MermaidLinks.MinLenAttr)), (Some("none"), Some("invis"), Some("2")))

  test("a DOT arrow with a dot or a tee head, `style=invis` or `minlen` gets its Mermaid link"):
    val g = graphOf("a" -> Attributes.empty, "b" -> Attributes.empty, "c" -> Attributes.empty, "d" -> Attributes.empty)(
      Arrow(NodeId("a"), NodeId("b"), attributes = Attributes.of("arrowhead" -> "dot")),
      Arrow(NodeId("b"), NodeId("c"), attributes = Attributes.of("arrowhead" -> "tee", "arrowtail" -> "tee")),
      Arrow(NodeId("c"), NodeId("d"), attributes = Attributes.of("style" -> "invis", "minlen" -> "3"))
    )
    val text = viewerGraphToMermaidText(g)
    assert(text.contains("a --o b"), text)
    assert(text.contains("b x--x c"), text)
    assert(text.contains("c ~~~~~ d"), text)

end MermaidVocabularySpec
