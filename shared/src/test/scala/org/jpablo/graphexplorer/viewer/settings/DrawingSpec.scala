package org.jpablo.graphexplorer.viewer.settings

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Shape}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

import scala.collection.immutable.VectorMap

/** The drawer of a diagram (law 5), and the contexts of the elements of a graph (ADR 0005, "The context"). */
class DrawingSpec extends ScalaCheckSuite:
  import Drawer.*
  import DiagramFormat.{DOT, Mermaid as Mmd}
  import DrawingSpec.*

  private def drawing(
      format:   DiagramFormat = DOT,
      selected: Option[String] = None,
      noGraph:  Boolean = false,
      manual:   Boolean = false,
      threeD:   Boolean = false,
      layout:   Option[String] = None
  ) = Drawing.of(format, selected, noGraph, manual, threeD, layout)

  test("a DOT source with no layout draws with the dot port"):
    assertEquals(drawing(), Drawing(GraphvizPort, Mode.Auto))
    assertEquals(drawing(layout = Some("dot")), Drawing(GraphvizPort, Mode.Auto))

  test("a DOT source with another engine draws with viz-js"):
    assertEquals(drawing(layout = Some("twopi")), Drawing(GraphvizViz(Layout.twopi), Mode.Auto))
    assertEquals(drawing(layout = Some("patchwork")), Drawing(GraphvizViz(Layout.patchwork), Mode.Auto))

  test("an unknown engine name draws with the dot port"):
    assertEquals(drawing(layout = Some("nonsense")), Drawing(GraphvizPort, Mode.Auto))

  test("the Manual mode draws with neato, whatever the source engine is"):
    assertEquals(drawing(manual = true, layout = Some("dot")), Drawing(GraphvizViz(Layout.neato), Mode.Manual))
    assertEquals(drawing(manual = true, layout = Some("circo")), Drawing(GraphvizViz(Layout.neato), Mode.Manual))
    assertEquals(drawing(Mmd, manual = true), Drawing(GraphvizViz(Layout.neato), Mode.Manual))

  test("a selected renderer wins over the Manual mode, and the positions have no effect"):
    assertEquals(drawing(manual = true, selected = Some("mermaid")), Drawing(Drawer.Mermaid, Mode.Auto))

  test("a Mermaid flowchart draws with Mermaid, or with Graphviz when the person selects it"):
    assertEquals(drawing(Mmd), Drawing(Drawer.Mermaid, Mode.Auto))
    assertEquals(drawing(Mmd, selected = Some("graphviz")), Drawing(GraphvizPort, Mode.Auto))

  test("a render-only diagram draws with the renderer of its language"):
    assertEquals(drawing(Mmd, noGraph = true, selected = Some("graphviz")), Drawing(Drawer.Mermaid, Mode.Auto))
    assertEquals(drawing(Mmd, noGraph = true, manual = true), Drawing(Drawer.Mermaid, Mode.Auto))
    assertEquals(drawing(Mmd, noGraph = true, threeD = true), Drawing(Drawer.Mermaid, Mode.Auto))

  test("a PlantUML diagram draws with the PlantUML engine, whatever the person selects"):
    assertEquals(drawing(DiagramFormat.PlantUML, noGraph = true), Drawing(Drawer.PlantUML, Mode.Auto))
    assertEquals(drawing(DiagramFormat.PlantUML, noGraph = true, selected = Some("mermaid")), Drawing(Drawer.PlantUML, Mode.Auto))
    assertEquals(drawing(DiagramFormat.PlantUML, noGraph = true, manual = true, threeD = true), Drawing(Drawer.PlantUML, Mode.Auto))

  test("the PlantUML engine is not a selection, and it is not an engine that a fix offers"):
    assertEquals(RendererChoice.byId("plantuml"), None)
    assertEquals(drawing(selected = Some("plantuml")), Drawing(GraphvizPort, Mode.Auto))
    assert(!Drawer.all.contains(Drawer.PlantUML))

  test("the 3D view draws a diagram with a graph"):
    assertEquals(drawing(threeD = true), Drawing(ThreeD, Mode.Auto))
    assertEquals(drawing(threeD = true, manual = true), Drawing(ThreeD, Mode.Auto))

  test("an unknown renderer id counts as no selection"):
    assertEquals(drawing(selected = Some("nope")), Drawing(GraphvizPort, Mode.Auto))

  property("law 5: the drawer and the renderer choice agree"):
    forAll(genFormat, genSelected, Gen.oneOf(true, false), Gen.oneOf(true, false), genLayout):
      (format, selected, noGraph, manual, layout) =>
        val renderer = RendererChoice.forDiagram(format, selected, noGraph, manual)
        val d        = Drawing.of(format, selected, noGraph, manual, threeD = false, layout).drawer
        (d == Drawer.Mermaid) == (renderer == RendererChoice.Mermaid)

  property("law 5: the Manual mode draws only when Graphviz draws the free layout"):
    forAll(genFormat, genSelected, Gen.oneOf(true, false), Gen.oneOf(true, false), Gen.oneOf(true, false), genLayout):
      (format, selected, noGraph, manual, threeD, layout) =>
        val d = Drawing.of(format, selected, noGraph, manual, threeD, layout)
        val graphviz = RendererChoice.forDiagram(format, selected, noGraph, manual) == RendererChoice.Graphviz
        (d.mode == Mode.Manual) == (manual && graphviz && !(threeD && !noGraph)) &&
        (d.mode == Mode.Auto || d.drawer == GraphvizViz(FreeLayoutAttributes.engine))

  test("the language of a source"):
    assertEquals(Language.of(DOT, noGraph = false), Language.Dot)
    assertEquals(Language.of(Mmd, noGraph = false), Language.MermaidFlowchart)
    assertEquals(Language.of(Mmd, noGraph = true), Language.RenderOnly)
    assertEquals(Language.of(DiagramFormat.PlantUML, noGraph = false), Language.RenderOnly)

  test("each shape has one family, and each family has its representative"):
    ShapeFamily.values.foreach: f =>
      assertEquals(ShapeFamily.of(f.representative), f)
    assertEquals(Shape.values.toList.map(ShapeFamily.of).toSet, ShapeFamily.values.toSet)

  // --- contexts of a graph ---

  test("the effective shape of a node comes from the node, else from the node defaults"):
    val ctxA = Contexts.element(port, Language.Dot, graph, a).get
    val ctxB = Contexts.element(port, Language.Dot, graph, b).get
    assertEquals(ctxA.kind, Kind.Node)
    assertEquals(ctxA.shape, Some(Shape.hexagon))
    assertEquals(ctxB.shape, Some(Shape.ellipse))

  test("a node with no shape and no defaults gets the shape of the theme"):
    val g = graph.copy(elements = graph.elements.copy(defaultNodeAttributes = Attributes.empty))
    assertEquals(Contexts.element(port, Language.Dot, g, a).get.shape, Some(Shape.box))

  test("an unknown shape name counts as a box, as Graphviz draws it"):
    assertEquals(Contexts.element(port, Language.Dot, graph, c).get.shape, Some(Shape.box))

  test("patchwork draws each node as a box"):
    val pw = Drawing(GraphvizViz(Layout.patchwork), Mode.Auto)
    assertEquals(Contexts.element(pw, Language.Dot, graph, b).get.shape, Some(Shape.box))

  test("a node with no label shows its name; a label set to the empty text shows nothing"):
    assertEquals(Contexts.element(port, Language.Dot, graph, a).get.values.get(AttributeId("label")), Some("a"))
    assertEquals(Contexts.element(port, Language.Dot, graph, b).get.values.get(AttributeId("label")), Some(""))

  test("the diagram context has the graph attributes and no shape"):
    val d = Contexts.diagram(port, Language.Dot, graph)
    assertEquals(d.kind, Kind.Diagram)
    assertEquals(d.shape, None)
    assertEquals(d.values.get(AttributeId("rankdir")), Some("LR"))
    assertEquals(d.values.get(AttributeId("label")), Some("Title"))

  test("an id that the graph does not have gives no context"):
    assertEquals(Contexts.element(port, Language.Dot, graph, NodeId("zz")), None)

object DrawingSpec:
  val genFormat   = Gen.oneOf(DiagramFormat.values.toSeq)
  val genSelected = Gen.oneOf(None, Some("graphviz"), Some("mermaid"), Some("plantuml"), Some("nope"))
  val genLayout   = Gen.oneOf(None +: Layout.values.toList.map(l => Some(l.toString)))

  val a = NodeId("a")
  val b = NodeId("b")
  val c = NodeId("c")
  def node(id: NodeId, attrs: (String, String)*) = id -> ViewerNode.nodeNoDefaults(id, Attributes.of(attrs*))

  val graph = ViewerGraph(
    ViewerGraphElements(
      nodes = VectorMap(node(a), node(b, "shape" -> "ellipse", "label" -> ""), node(c, "shape" -> "nonsense")),
      graphAttributes = Attributes.of("label" -> "Title", "rankdir" -> "LR"),
      defaultNodeAttributes = Attributes.of("shape" -> "hexagon")
    )
  )
  val port = Drawing(Drawer.GraphvizPort, Mode.Auto)

