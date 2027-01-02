package org.jpablo.graphexplorer.viewer.notation

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.{Gen, Test}
import org.scalacheck.Prop.*
import upickle.default.read

/** The columns of a call graph (`docs/plan-notations.md`, "Columns"). The `dot` port of the app gives the places. */
class CallGraphColumnsSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters: Test.Parameters = super.scalaCheckTestParameters.withMinSuccessfulTests(200)

  private def load(text: String): ViewerGraph =
    dotJsonToViewerGraph(read[SimpleGraph](ScalaGraphviz.structureJson(text).fold(e => fail(s"parse failed: $e"), identity)))

  private def source(body: String): ViewerGraph = load(s"""digraph G { notation="call-graph"; $body }""")

  private final case class View(
      hidden:    Set[ElementId] = Set.empty,
      collapsed: Set[GroupId] = Set.empty,
      open:      Set[NodeId] = Set.empty,
      free:      Boolean = false
  )

  private def draw(g: ViewerGraph, v: View = View(), columns: Boolean = true): ViewerGraph =
    Notation.drawnView(Notation.drawn(g), ElementIds(v.hidden), v.collapsed, v.open, v.free, columns)

  private def columnsOf(g: ViewerGraph, v: View = View()): Option[Columns] =
    Notation.columnsOf(g, Notation.view(g, ElementIds(v.hidden), v.collapsed, v.open))

  private def hiddenArrows(g: ViewerGraph, v: View = View()): Set[(String, String)] =
    val view = Notation.view(g, ElementIds(v.hidden), v.collapsed, v.open)
    Notation.columnsOf(g, view).fold(Set.empty)(_.hidden.map(view.arrows(_)).map(a => (a.source.value, a.target.value)))

  /** The place of each drawn node along the direction of the calls, from the `dot` port. */
  private def places(drawn: ViewerGraph): Map[String, Double] =
    val text   = viewerGraphToText(drawn, omitInternal = false)
    val result = ScalaGraphviz.renderFormats(text, Seq("json0"))
    assertEquals(result.errors, Vector.empty, text)
    ujson.read(result.output("json0")).obj.get("objects").fold(Map.empty[String, Double]): objects =>
      objects.arr.flatMap(o => o.obj.get("pos").map(p => o("name").str -> p.str.split(',')(0).toDouble)).toMap

  /** Why the drawing of `g` does not have exact columns. None when it has them. */
  private def fault(g: ViewerGraph, v: View): Option[String] =
    columnsOf(g, v).flatMap: columns =>
      val at      = places(draw(g, v))
      val spread  = columns.columnOf.groupMap(_._2)((id, _) => at(id.value))
      val uneven  = spread.collectFirst { case (c, xs) if xs.max - xs.min > 0.01 => s"column $c has the places ${xs.toSeq.distinct.sorted}" }
      val order   = spread.toSeq.sortBy(_._1).map((c, xs) => c -> xs.head)
      val crossed = order.zip(order.drop(1)).collectFirst { case ((a, x), (b, y)) if x >= y => s"column $b is not after column $a" }
      uneven.orElse(crossed)

  // ------------------------------------------------------------ one example for each rule

  /** `a` calls `b`, `b` calls the focus, and `a` also calls the focus: `b` has one step, so `a -> b` is a detour. */
  private def Triangle = """f [focus="true" kind="function"]; a [kind="function"]; b [kind="function"]; b -> f; a -> f; a -> b;"""

  test("an arrow on no shortest way is hidden, and each other arrow stays"):
    val g = source(Triangle)
    assertEquals(hiddenArrows(g), Set("a" -> "b"))
    assertEquals(draw(g).arrows.size, 2)
    assertEquals(draw(g).nodeIds, g.nodeIds)

  test("a loop stays: it crosses no column"):
    assertEquals(hiddenArrows(source(Triangle + "a -> a; f -> f;")), Set("a" -> "b"))

  test("with no focus, or with a focus that the view hides, there are no columns"):
    val noFocus = source("""a [kind="function"]; b [kind="function"]; a -> b;""")
    val g       = source(Triangle)
    val hidden  = View(hidden = Set(NodeId("f")))
    assertEquals(columnsOf(noFocus), None)
    assertEquals(columnsOf(g, hidden), None)
    assertEquals(draw(g, hidden), draw(g, hidden, columns = false))

  test("a graph with no call graph notation has no columns"):
    assertEquals(columnsOf(load("""digraph G { f [focus="true"]; a -> f; b -> f; a -> b; }""")), None)

  test("a collapsed group that holds the focus is the focus"):
    val g     = source(s"""subgraph cluster_t { kind="type"; label="class T"; f; } $Triangle""")
    val group = g.groupIds.head
    val v     = View(collapsed = Set(group))
    val box   = Notation.view(g, ElementIds(), Set(group), Set.empty).proxyForGroup(group)
    assertEquals(columnsOf(g, v).flatMap(_.columnOf.get(box)), Some(0))
    assertEquals(hiddenArrows(g, v), Set("a" -> "b"))

  test("the columns come from the view: a hide can put a function in a new column"):
    val g = source("""f [focus="true"]; a -> b; b -> f; a -> c; c -> d; d -> f;""")
    assertEquals(columnsOf(g).map(_.columnOf(NodeId("a"))), Some(-2))
    assertEquals(columnsOf(g, View(hidden = Set(NodeId("b")))).map(_.columnOf(NodeId("a"))), Some(-3))

  test("only the dot engine has columns: a free layout and a different engine draw each arrow"):
    val g     = source(Triangle)
    val neato = source(s"""layout="neato"; $Triangle""")
    assertEquals(draw(g, View(free = true)), draw(g, View(free = true), columns = false))
    assertEquals(draw(neato), draw(neato, columns = false))

  test("the two sides of a function that is a caller and a callee stay exact"):
    // `b` calls the focus, and the focus reaches `b` in two calls. The first rule, "the arrow goes to the next
    // column", lost the column of `c` in such a graph.
    val g = source("""f [focus="true"]; b -> f; f -> x; x -> b; b -> c; c -> d;""")
    assertEquals(fault(g, View()), None)

  // With no `newrank`, dot ranks the members of a box alone, and the two members of this box then have one rank.
  for newrank <- List("true", "false") do
    test(s"a box of a person around functions of two columns does not move them, newrank=$newrank"):
      val g = source(s"""newrank=$newrank; f [focus="true"]; a -> b; b -> f; subgraph cluster_mine { label="mine"; a; f; }""")
      assertEquals(draw(g).groupIds.size, 1)
      assertEquals(fault(g, View()), None)

  // ------------------------------------------------------------ the law

  private final case class Case(graph: ViewerGraph, view: View)

  /** Call graphs with one focus or more, with cycles, with functions that no focus reaches, with groups of a person, and
    * with layout values in the source that work against the columns.
    */
  private def cases: Gen[Case] =
    for
      n      <- Gen.choose(2, 14)
      foci   <- Gen.choose(1, 3).flatMap(k => Gen.listOfN(k, Gen.choose(1, n))).map(_.toSet)
      size   <- Gen.choose(1, n * 2)
      pairs  <- Gen.listOfN(size, Gen.zip(Gen.choose(1, n), Gen.choose(1, n))).map(_.distinct)
      values <- Gen.listOfN(pairs.size, Gen.frequency(12 -> "", 1 -> "minlen=3", 1 -> "constraint=false", 1 -> "weight=0", 1 -> "weight=9"))
      kinds  <- Gen.listOfN(pairs.size, Gen.frequency(4 -> "call", 1 -> "dispatch"))
      box    <- Gen.frequency(2 -> Gen.const(Nil), 1 -> Gen.listOfN(3, Gen.choose(1, n)))
      same   <- Gen.frequency(3 -> Gen.const(Nil), 1 -> Gen.listOfN(2, Gen.choose(1, n)))
      newer  <- Gen.frequency(4 -> "", 1 -> "newrank=false;")
      hidden <- Gen.frequency(2 -> Gen.const(Nil), 1 -> Gen.listOfN(2, Gen.choose(1, n)))
      fold   <- Gen.frequency(3 -> false, 1 -> true)
    yield
      val nodes = (1 to n).map: i =>
        s"""m$i [kind="function" label="${"m" * (1 + i % 12)}"${if foci(i) then """ focus="true"""" else ""}];"""
      val arrows = pairs.lazyZip(values).lazyZip(kinds).map { case ((a, b), v, k) => s"""m$a -> m$b [kind="$k" $v];""" }
      val boxes  = if box.isEmpty then "" else s"""subgraph cluster_mine { label="mine"; ${box.distinct.map(i => s"m$i;").mkString} }"""
      val align  = if same.isEmpty then "" else s"""subgraph pair { rank="same"; ${same.map(i => s"m$i;").mkString} }"""
      val graph  = source((newer +: nodes) .concat(arrows).appended(boxes).appended(align).mkString("\n"))
      val groups = if fold then graph.groupIds.filterNot(graph.isLayoutOnlyAlignment) else Set.empty[GroupId]
      Case(graph, View(hidden = hidden.map(i => NodeId(s"m$i")).toSet, collapsed = groups))

  property("each function with a way to or from a focus is in the column of its distance"):
    forAllNoShrink(cases): c =>
      val found = fault(c.graph, c.view)
      assert(found.isEmpty, s"${found.mkString}\n${viewerGraphToText(c.graph, omitInternal = false)}\n${c.view}")

  property("each arrow that joins two columns goes to a later column"):
    forAllNoShrink(cases): c =>
      val view = Notation.view(c.graph, ElementIds(c.view.hidden), c.view.collapsed, c.view.open)
      columnsOf(c.graph, c.view).foreach: columns =>
        assertEquals(columns.arrows.keySet, view.arrowIds)
        for case (id, ColumnArrow.Joins(steps)) <- columns.arrows do
          val a = view.arrows(id)
          assertEquals(columns.columnOf(a.target) - columns.columnOf(a.source), steps)
          assert(steps >= 1, a.id.value)

  property("the columns remove only arrows, and with no columns the drawing is the drawing of before"):
    forAllNoShrink(cases): c =>
      val (on, off) = (draw(c.graph, c.view), draw(c.graph, c.view, columns = false))
      val hidden    = columnsOf(c.graph, c.view).fold(Set.empty[ArrowId])(_.hidden)
      assertEquals(on.nodeIds, off.nodeIds)
      assertEquals(on.arrowIds, off.arrowIds -- hidden)
      assertEquals(on.stacks, off.stacks)
      assertEquals(on.proxyOrigins, off.proxyOrigins)
