package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidShapeAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidShape, MermaidShapes}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{CornerStyle, Layout, Shape}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}

/** The shape palette offers the shapes that the current drawer draws and that the source language can store (ADR 0005,
  * "What the UI does", the batch "the shape palette by renderer").
  *
  *   - A DOT source drawn by Graphviz (each engine except patchwork, the Manual mode): each Graphviz shape of the
  *     palette.
  *   - A Mermaid flowchart drawn by Mermaid: the Mermaid figures (`MermaidShapes.palette`), in the Mermaid Shape row.
  *     The Graphviz Shape row hides.
  *   - A DOT source drawn by Mermaid, or a Mermaid flowchart drawn by Graphviz: only the Graphviz shapes with an exact
  *     Mermaid shape (the exact pairs of `MermaidShapes`).
  *   - The 3D view draws each node as a card: no shape, and both rows hide.
  */
class ShapePaletteRulesSpec extends FunSuite:

  private def node(d: Drawer, language: Language, mode: Mode = Mode.Auto): Context =
    Context(Kind.Node, language, mode, d, shape = Some(Shape.box), values = Map(org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label.attrId -> "Node label"))

  private val manual = Mode.Manual
  private val neato  = Drawer.GraphvizViz(Layout.neato)

  private def graphvizOffered(c: Context): List[String] = Settings.offered(Kind.Node, Shape, c)
  private def mermaidOffered(c: Context): List[String]  = Settings.offered(Kind.Node, MermaidShape, c)

  private def rowApplies(attr: org.jpablo.graphexplorer.viewer.formats.dot.attributes.DotAttribute[?], c: Context): Boolean =
    Settings.effect(Kind.Node, attr, List(c)).effect.applies

  private val palette: List[String] = Shape.palette.map(_.toString)

  /** The Graphviz shapes of the palette with an exact Mermaid shape. */
  private val exact = List(
    "box", "circle", "ellipse", "point", "hexagon", "triangle", "diamond", "invtriangle", "invtrapezium", "trapezium",
    "parallelogram", "doublecircle", "plaintext", "cylinder", "folder"
  )

  test("the Graphviz palette is the list of today, with hexagon and doublecircle (they have an exact Mermaid shape)"):
    assert(palette.contains("star") && palette.contains("record") && palette.contains("noverhang"), palette.toString)
    assert(palette.contains("hexagon") && palette.contains("doublecircle"), palette.toString)
    List("rect", "rectangle", "none", "oval", "pentagon", "septagon", "octagon", "doubleoctagon", "tripleoctagon")
      .foreach(s => assert(!palette.contains(s), s"the palette offers the synonym $s"))

  test("each shape of the palette and each Mermaid figure is a setting of the registry"):
    val names = Settings.all.map(_.name).toSet
    palette.foreach(s => assert(names.contains(s"node shape=$s"), s"no setting node shape=$s"))
    MermaidShapes.palette.foreach(p => assert(names.contains(s"node mermaid_shape=${p.name}"), s"no setting node mermaid_shape=${p.name}"))
    assert(names.contains("node mermaid_shape"), "no setting node mermaid_shape")

  test("a DOT source drawn by Graphviz offers each Graphviz shape, star too, and no Mermaid figure"):
    val drawers = Drawer.GraphvizPort :: Layout.values.toList.filter(e => e != Layout.dot && e != Layout.patchwork).map(Drawer.GraphvizViz(_))
    (drawers.map(node(_, Language.Dot)) :+ node(neato, Language.Dot, manual)).foreach: c =>
      assertEquals(graphvizOffered(c), palette, s"$c")
      assertEquals(mermaidOffered(c), Nil, s"$c")
      assert(rowApplies(Shape, c), s"the Shape row hides in $c")
      assert(!rowApplies(MermaidShape, c), s"the Mermaid Shape row shows in $c")

  test("patchwork and the 3D view offer no shape, and both rows hide"):
    List(node(Drawer.GraphvizViz(Layout.patchwork), Language.Dot), node(Drawer.ThreeD, Language.Dot), node(Drawer.ThreeD, Language.MermaidFlowchart))
      .foreach: c =>
        assertEquals(graphvizOffered(c), Nil, s"$c")
        assertEquals(mermaidOffered(c), Nil, s"$c")
        assert(!rowApplies(Shape, c) && !rowApplies(MermaidShape, c), s"a Shape row shows in $c")

  test("a Mermaid flowchart drawn by Mermaid offers the Mermaid figures (doc, hourglass, …), and not star"):
    val c = node(Drawer.Mermaid, Language.MermaidFlowchart)
    val offered = mermaidOffered(c)
    assertEquals(offered, MermaidShapes.palette.map(_.name))
    List("rect", "rounded", "doc", "hourglass", "lean-l", "bang", "cloud", "cyl", "lin-cyl", "flag").foreach: n =>
      assert(offered.contains(n), s"no $n in $offered")
    assert(!offered.contains("star"), "the Mermaid palette offers star")
    assertEquals(graphvizOffered(c), Nil)
    assert(!rowApplies(Shape, c), "the Graphviz Shape row shows")
    assert(rowApplies(MermaidShape, c), "the Mermaid Shape row hides")

  test("a DOT source drawn by Mermaid offers only the exact pairs"):
    val c = node(Drawer.Mermaid, Language.Dot)
    assertEquals(graphvizOffered(c), exact)
    assertEquals(mermaidOffered(c), Nil)
    assert(rowApplies(Shape, c) && !rowApplies(MermaidShape, c))
    Settings.ruleOf(Kind.Node, Shape, Some("star")).effect(c) match
      case Effect.Inactive(reason, _) => assertEquals(reason.text, "Mermaid does not draw this shape (star).")
      case other                      => fail(s"star in $c: $other")

  test("a Mermaid flowchart drawn by Graphviz offers only the exact pairs: the Manual mode, the port and neato"):
    List(node(neato, Language.MermaidFlowchart, manual), node(Drawer.GraphvizPort, Language.MermaidFlowchart), node(neato, Language.MermaidFlowchart))
      .foreach: c =>
        assertEquals(graphvizOffered(c), exact, s"$c")
        assertEquals(mermaidOffered(c), Nil, s"$c")
        assert(rowApplies(Shape, c) && !rowApplies(MermaidShape, c), s"$c")
    Settings.ruleOf(Kind.Node, Shape, Some("star")).effect(node(neato, Language.MermaidFlowchart, manual)) match
      case Effect.Inactive(reason, Fix.RemoveValue) => assertEquals(reason.text, "A Mermaid flowchart has no Mermaid shape for this shape (star).")
      case other                                    => fail(s"star in the Manual mode of a flowchart: $other")

  test("each exact pair is exact both ways: the Mermaid name gives the same DOT form back"):
    exact.foreach: s =>
      val form = MermaidShapes.formOf(s)
      val name = MermaidShapes.nameOf(form).getOrElse(fail(s"$s has no Mermaid name"))
      assertEquals(MermaidShapes.dotForm(name), Some(form), s)
    palette.filterNot(exact.contains).foreach(s => assertEquals(MermaidShapes.nameOf(MermaidShapes.formOf(s)), None, s))

  test("a row applies if and only if one of its options applies, in each context"):
    val contexts =
      for
        d <- Drawer.all
        l <- Language.values.toList
        m <- List(Mode.Auto, Mode.Manual)
      yield node(d, l, m)
    contexts.foreach: c =>
      assertEquals(rowApplies(Shape, c), graphvizOffered(c).nonEmpty, s"the Shape row in $c")
      assertEquals(rowApplies(MermaidShape, c), mermaidOffered(c).nonEmpty, s"the Mermaid Shape row in $c")

  // ------------------------------------------------------------------ the palette of the Mermaid figures

  test("the Mermaid palette has one entry for each figure: no name in two entries, and no broken figure"):
    val all = MermaidShapes.palette.flatMap(_.aliases)
    assertEquals(all.distinct.size, all.size)
    assertEquals(MermaidShapes.palette.map(_.name).distinct.size, MermaidShapes.palette.size)
    // `[ ]` and `rect` draw the same figure; `( )` and `rounded` too.
    assertEquals(MermaidShapes.paletteShape("square").map(_.name), Some("rect"))
    assertEquals(MermaidShapes.paletteShape("round").map(_.name), Some("rounded"))
    assertEquals(MermaidShapes.paletteShape("document").map(_.name), Some("doc"))
    List("ellipse", "state", "choice", "note", "icon", "anchor").foreach: n =>
      assertEquals(MermaidShapes.paletteShape(n), None, n)

  private def single(v: String) = AttrStatus.Single(AttrValue(v))

  private def value(u: AttributeUpdates, id: org.jpablo.graphexplorer.viewer.models.AttributeId): Option[String] =
    u.statuses.get(id).collect { case AttrStatus.Single(v) => v.toString }

  test("a pick of doc writes the DOT form note and the kept name doc"):
    val u = MermaidShapes.pick(AttributeUpdates(Map(Shape.attrId -> single("box"))), "doc")
    assertEquals(value(u, Shape.attrId), Some("note"))
    assertEquals(value(u, MermaidShapeAttr), Some("doc"))

  test("a pick of rect writes a box with no kept name, and removes the rounded corners"):
    val u = MermaidShapes.pick(AttributeUpdates(Map(Shape.attrId -> single("box"), CornerStyle.attrId -> single("rounded"), MermaidShapeAttr -> single("delay"))), "rect")
    assertEquals(value(u, Shape.attrId), Some("box"))
    assertEquals(u.statuses.get(MermaidShapeAttr), Some(AttrStatus.Missing))
    assertEquals(u.statuses.get(CornerStyle.attrId), Some(AttrStatus.Missing))

  test("a pick of rounded writes a box with rounded corners"):
    val u = MermaidShapes.pick(AttributeUpdates(Map(Shape.attrId -> single("note"))), "rounded")
    assertEquals(value(u, Shape.attrId), Some("box"))
    assertEquals(value(u, CornerStyle.attrId), Some("rounded"))
    assertEquals(u.statuses.get(MermaidShapeAttr), Some(AttrStatus.Missing))

  test("each figure of the palette shows itself after a pick, and the printer writes one of its names"):
    MermaidShapes.palette.foreach: p =>
      val u       = MermaidShapes.pick(AttributeUpdates(), p.name)
      val rounded = value(u, CornerStyle.attrId).contains("rounded")
      assertEquals(MermaidShapes.shownShape(value(u, Shape.attrId), rounded, value(u, MermaidShapeAttr)).map(_.name), Some(p.name), p.name)
      val printed = MermaidShapes.printedName(value(u, MermaidShapeAttr), MermaidShapes.formOf(value(u, Shape.attrId).get, rounded))
      assert(printed.exists(p.aliases.contains), s"${p.name}: the printer writes $printed")

  test("the DOT form of each figure has the Graphviz spelling of its shape (Mcircle, not mcircle)"):
    val shapes = Shape.values.map(_.toString).toSet
    MermaidShapes.palette.foreach(p => assert(shapes.contains(p.form.shape), s"${p.name}: ${p.form.shape}"))

  // ------------------------------------------------------------------ the menu of a new node

  test("the menu of a new node offers the shapes that the palette offers: Graphviz names for DOT, Mermaid names for a flowchart"):
    def names(d: Drawer, l: Language, m: Mode = Mode.Auto) = NewNodeShapes.offered(Drawing(d, m), l).map(_.name)
    assertEquals(names(Drawer.GraphvizPort, Language.Dot), List("box", "circle", "ellipse", "diamond", "star"))
    assertEquals(names(Drawer.Mermaid, Language.Dot), List("box", "circle", "ellipse", "diamond"))
    assertEquals(names(neato, Language.MermaidFlowchart, manual), List("box", "circle", "ellipse", "diamond"))
    assertEquals(names(Drawer.Mermaid, Language.MermaidFlowchart), List("rect", "rounded", "circle", "diam", "bang"))
    assertEquals(names(Drawer.GraphvizViz(Layout.patchwork), Language.Dot), Nil)

  test("a new node of a Mermaid flowchart gets the DOT form and the Mermaid name of its figure"):
    val bang = NewNodeShapes.offered(Drawing(Drawer.Mermaid, Mode.Auto), Language.MermaidFlowchart).find(_.name == "bang").get
    assertEquals(bang.attributes.get(Shape.attrId).map(_.toString), Some("star"))
    assertEquals(bang.attributes.get(MermaidShapeAttr).map(_.toString), Some("bang"))
    val rounded = NewNodeShapes.offered(Drawing(Drawer.Mermaid, Mode.Auto), Language.MermaidFlowchart).find(_.name == "rounded").get
    assertEquals(rounded.attributes.get(CornerStyle.attrId).map(_.toString), Some("rounded"))
    assertEquals(rounded.attributes.get(MermaidShapeAttr), None)

  test("the Mermaid Shape row reads the figure of a node, and a reset gives the default box"):
    val delay = AttributeUpdates(Map(Shape.attrId -> single("box"), CornerStyle.attrId -> single("rounded"), MermaidShapeAttr -> single("delay")))
    assertEquals(MermaidShapes.rowValue(delay), single("delay"))
    assertEquals(MermaidShapes.rowValue(AttributeUpdates(Map(Shape.attrId -> single("note"), MermaidShapeAttr -> single("document")))), single("doc"))
    assertEquals(MermaidShapes.rowValue(AttributeUpdates()), single("rect"))
    // Mermaid has no figure for a record: the row shows the DOT shape as text.
    assertEquals(MermaidShapes.rowValue(AttributeUpdates(Map(Shape.attrId -> single("record")))), single("record"))
    assertEquals(MermaidShapes.rowValue(AttributeUpdates(Map(Shape.attrId -> AttrStatus.Multiple))), AttrStatus.Multiple)
    val reset = MermaidShapes.rowWrite(delay, AttrStatus.Missing)
    assertEquals(reset.statuses.get(Shape.attrId), Some(AttrStatus.Missing))
    assertEquals(reset.statuses.get(MermaidShapeAttr), Some(AttrStatus.Missing))
    assertEquals(reset.statuses.get(CornerStyle.attrId), Some(AttrStatus.Missing))
