package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.gxcore.layout.{BendPath, FreeLayout}
import org.jpablo.graphexplorer.gxcore.model.{ArrowBends, DiagramLayout, LayoutPoint, NodePlace}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.ArrowPosition
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Crossings, GapGroups, GapOpacity, GapWidth, Layout}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.settings.*
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.util.Success

/** The look of the crossings of the arrows in a real drawing (`crossings="gap"`).
  *
  * The tests draw as the canvas and the library do (`GraphvizRenderer.drawGraph`), with the `dot` port, with the
  * engines of viz-js, and with a free layout.
  *
  * The checks throw AssertionError, not munit's `assert`: through the Scala.js test bridge and the sbt client, a munit
  * FailException arrives with no message.
  */
class CrossingStepSpec extends FunSuite with TestHelpers:

  private given CanEqual[ArrowPosition, ArrowPosition] = CanEqual.derived

  override def munitFixtures = List(mockStorageFixture())

  override def munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[CrossingStepSpec] $clue")

  // ------------------------------------------------------------ the drawings

  /** Each of four nodes has an arrow to each of four other nodes. This graph is not planar, so arrows cross with each
    * engine, and some of these arrows share no node. The nodes are points, so the arrows are long.
    */
  private val crossed: String =
    "  node [shape=point]\n" + (for i <- 1 to 4; j <- 1 to 4 yield s"  a$i -> b$j").mkString("\n")

  /** Each of six nodes has an arrow to each later node. */
  private val complete: String =
    (for i <- 1 to 6; j <- i + 1 to 6 yield s"  n$i -> n$j").mkString("\n")

  private def text(attributes: String, body: String = crossed): String = s"digraph G {\n  $attributes\n$body\n}"

  private def graphOf(graphviz: Graphviz, dot: String): Future[ViewerGraph] = DotExtractor(graphviz).textToGraph(dot)

  private def draw(graphviz: Graphviz, dot: String, layout: DiagramLayout = DiagramLayout.empty): Future[SvgWithPositions] =
    graphOf(graphviz, dot).map: graph =>
      GraphvizRenderer.drawGraph(graphviz, graph, layout, FreeLayout.bendsByArrow(graph, layout)).get

  /** The places of four nodes at the corners of a box, so the arrows `a -> d` and `c -> b` cross in the middle. */
  private val corners = DiagramLayout(
    nodes = Map("a" -> NodePlace(0, 200), "b" -> NodePlace(300, 200), "c" -> NodePlace(0, 0), "d" -> NodePlace(300, 0)),
    manual = true
  )

  /** A free layout of two arrows that cross in the middle. The arrow `c -> b` comes later. */
  private def cross(first: String = "", second: String = "", attributes: String = """crossings="gap""""): String =
    s"digraph G {\n  $attributes\n  a -> d [$first]\n  c -> b [$second]\n}"

  // ------------------------------------------------------------ reads of an SVG

  private def elements(root: dom.Element, selector: String): Vector[dom.Element] = root.querySelectorAll(selector).toVector

  private def edge(drawn: SvgWithPositions, source: String): dom.Element =
    val found = elements(drawn.svg.ref, "g.edge").find(_.querySelector("title").textContent.startsWith(source))
    check(found.isDefined, s"the drawing has no arrow from $source")
    found.get

  private def splines(edge: dom.Element): Vector[dom.Element] = elements(edge, SelectableElement.splineSelector)

  /** The number of gaps of a path: one less than its pieces. */
  private def gapsOf(path: dom.Element): Int = path.getAttribute("d").count(_ == 'M') - 1

  private def gaps(drawn: SvgWithPositions): Int =
    elements(drawn.svg.ref, s"g.edge ${SelectableElement.splineSelector}").map(gapsOf).sum

  /** The text of the drawing with each arrow whole: as with no gap. */
  private def whole(drawn: SvgWithPositions): String =
    val copy = drawn.svg.ref.cloneNode(true).asInstanceOf[dom.Element]
    elements(copy, "path").foreach(p => ArrowPath.full(p).foreach(ArrowPath.draw(p, _)))
    copy.outerHTML

  private def pieces(path: dom.Element): Vector[Vector[Cubic]] =
    path.getAttribute("d").split("(?=M)").toVector.map(BendPath.parsePath)

  // ------------------------------------------------------------ no value

  test("a diagram with no value has the drawing of Graphviz, and no finish step changes it"):
    withGraphvizAsync: graphviz =>
      Future
        .traverse(Seq(
          "", "layout=fdp", "layout=neato splines=curved", "crossings=none", """crossings="unknown"""",
          "gapwidth=9 gapopacity=0.5 gapgroups=true", "fan=false", "layout=fdp fan=true", "splines=ortho fan=true"
        )): attributes =>
          graphOf(graphviz, text(attributes)).map: graph =>
            val plain  = graphviz.textToSvg(DotText(DotPrinter.graphToText(graph, omitInternal = false))).get
            val before = plain.svg.ref.outerHTML
            check(FinishStep.applyAll(plain, graph) eq plain, s"$attributes: a finish step made a new drawing")
            check(plain.svg.ref.outerHTML == before, s"$attributes: a finish step changed the drawing")
            val drawn = GraphvizRenderer.drawGraph(graphviz, graph, DiagramLayout.empty, Map.empty).get
            check(drawn.svg.ref.outerHTML == before, s"$attributes: the drawing of the app is not the drawing of Graphviz")
        .map(_ => ())

  // ------------------------------------------------------------ each engine

  // sfdp gives a new drawing for each render in one viz-js instance, so two of its drawings do not compare.
  for engine <- Layout.values.toSeq if engine != Layout.sfdp do
    test(s"$engine: the gaps change only the arrow paths, and each full path stays"):
      withGraphvizAsync: graphviz =>
        for
          plain <- draw(graphviz, text(s"layout=$engine"))
          drawn <- draw(graphviz, text(s"""layout=$engine crossings="gap""""))
        yield
          check(whole(drawn) == plain.svg.ref.outerHTML, "the drawing with each arrow whole is not the drawing with no value")
          check(drawn.edgePositions.keySet == plain.edgePositions.keySet, "the positions of the arrows changed")

  test("a free layout: the gaps change only the arrow paths, also with a bend and with a node that gets a new place"):
    val source = cross(attributes = "").replace("}", "  a -> new\n}")
    withGraphvizAsync: graphviz =>
      for
        graph <- graphOf(graphviz, source)
        keys   = FreeLayout.arrowKeys(graph)
        bends  = graph.arrows.values.filter(_.target.value == "d").map(a => keys(a.id) -> ArrowBends(Vector(LayoutPoint(150, 30))))
        bent   = corners.copy(arrows = bends.toMap)
        plain <- draw(graphviz, source, bent)
        drawn <- draw(graphviz, source.replace("digraph G {", """digraph G { crossings="gap";"""), bent)
      yield
        check(drawn.placed.keySet == Set("new"), s"precondition: the renderer placed ${drawn.placed.keySet}")
        check(gaps(drawn) == 1, s"${gaps(drawn)} gaps, and one crossing")
        check(whole(drawn) == plain.svg.ref.outerHTML, "the drawing with each arrow whole is not the drawing with no value")

  // ------------------------------------------------------------ the options

  /** The attributes of a diagram with gaps. */
  private def gap(options: String): String = s"crossings=gap $options"

  private def paleParts(root: dom.Element): Vector[dom.Element] = elements(root, s".${SelectableElement.gapPartClass}")

  /** The gap of the one arrow of `drawn` that has a gap: its two ends. */
  private def gapOf(drawn: SvgWithPositions): (Vec, Vec) =
    val Vector(first, second) = pieces(splines(edge(drawn, "a")).head): @unchecked
    (first.last.p1, second.head.p0)

  test("the option gapwidth gives the length of a gap"):
    def length(options: String) =
      TestHelpers.sharedGraphviz.flatMap(draw(_, cross(attributes = gap(options)), corners)).map(gapOf).map((p, q) => (q - p).length)
    for normal <- length(""); same <- length("gapwidth=3"); wide <- length("gapwidth=6"); wrong <- length("gapwidth=wide") yield
      check(math.abs(wide / normal - 2) < 0.01, s"the gap is $normal pt, and $wide pt with gapwidth=6")
      check(same == normal && wrong == normal, s"gapwidth=3 gives $same, gapwidth=wide gives $wrong, and no value gives $normal")

  test("the option gapopacity draws the part of the lower arrow in the gap, in a pale look"):
    withGraphvizAsync: graphviz =>
      for
        plain <- draw(graphviz, cross(attributes = ""), corners)
        empty <- draw(graphviz, cross(), corners)
        drawn <- draw(graphviz, cross("style=dashed color=red", attributes = gap("gapopacity=0.3")), corners)
        full  <- draw(graphviz, cross(attributes = gap("gapopacity=0.3")), corners)
      yield
        check(paleParts(empty.svg.ref).isEmpty, "a gap with no option has a pale part")
        val parts = paleParts(drawn.svg.ref)
        check(parts.size == 1 && (parts.head.previousElementSibling eq splines(edge(drawn, "a")).head), s"the pale parts: ${parts.map(_.outerHTML)}")
        val pale = parts.head
        def value(name: String) = pale.getAttribute(name)
        check(value("opacity") == "0.3" && value("pointer-events") == "none" && value("fill") == "none", s"the look: ${pale.outerHTML}")
        check(value("stroke") == "red" && value("stroke-dasharray") != null, s"the pale part has not the color and the dashes of the arrow: ${pale.outerHTML}")
        val line = BendPath.parsePath(value("d"))
        val (from, to) = gapOf(drawn)
        check((line.head.p0 - from).length < 0.02 && (line.last.p1 - to).length < 0.02, s"the pale part is not in the gap: ${value("d")}")
        check(whole(full) == plain.svg.ref.outerHTML, "the drawing with each arrow whole is not the drawing with no value")

  /** An arrow that goes into a group, and the style of the group. */
  private def grouped(attributes: String, style: String): String =
    s"digraph G {\n  rankdir=LR $attributes\n  subgraph cluster_g { label=\"Group\" $style; b; c }\n  a -> b; a -> c; b -> d\n}"

  /** The parts of the border that the dashes leave out, in the drawing with a solid border. */
  private def borderOf(drawn: SvgWithPositions): dom.Element = drawn.svg.ref.querySelector("g.cluster > polygon, g.cluster > path")

  test("the option gapgroups gives the border of a group a gap at each arrow, and no other part of the group changes"):
    withGraphvizAsync: graphviz =>
      Future
        .traverse(Seq("", "style=rounded", "style=filled fillcolor=yellow", "style=\"rounded,filled\"", "penwidth=3")): style =>
          for
            plain  <- draw(graphviz, grouped("", style))
            gaps   <- draw(graphviz, grouped(gap(""), style))
            drawn  <- draw(graphviz, grouped(gap("gapgroups=true"), style))
            pale   <- draw(graphviz, grouped(gap("gapgroups=true gapopacity=0.4"), style))
          yield
            val clusters = (d: SvgWithPositions) => elements(d.svg.ref, "g.cluster").map(_.outerHTML)
            check(clusters(gaps) == clusters(plain), s"$style: a group changed with no gapgroups")
            val dashes = borderOf(drawn).getAttribute("stroke-dasharray").split(",").map(_.toDouble).toVector
            // A dash, a space, and so on. The last space is after the end of the border. Three arrows go through it: two
            // of them with the arrowhead, so their gaps are longer.
            val spaces = dashes.grouped(2).map(_.last).toVector.init
            check(spaces.size == 3, s"$style: the spaces of the border are $spaces")
            check(spaces.count(s => s >= 6 && s < 7) == 1 && spaces.count(s => s >= 11 && s < 14) == 2, s"$style: the spaces of the border are $spaces")
            borderOf(drawn).removeAttribute("stroke-dasharray")
            check(clusters(drawn) == clusters(plain), s"$style: another part of the group changed")
            check(paleParts(pale.svg.ref).count(_.closest("g.cluster") != null) == 1, s"$style: the border has no pale part")
            paleParts(pale.svg.ref).foreach(_.remove())
            borderOf(pale).removeAttribute("stroke-dasharray")
            check(clusters(pale) == clusters(plain), s"$style: with the pale part, another part of the group changed")
        .map(_ => ())

  test("a dashed border keeps its dashes between the gaps"):
    withGraphvizAsync: graphviz =>
      for
        plain <- draw(graphviz, grouped("", "style=dashed"))
        drawn <- draw(graphviz, grouped(gap("gapgroups=true"), "style=dashed"))
      yield
        val pattern = borderOf(plain).getAttribute("stroke-dasharray").split(",").map(_.toDouble).toVector
        val dashes  = borderOf(drawn).getAttribute("stroke-dasharray").split(",").map(_.toDouble).toVector
        check(dashes.take(pattern.size) == pattern && dashes.size > 10 * pattern.size, s"the pattern is $pattern, and the dashes are $dashes")
        check(dashes.grouped(2).map(_.last).exists(_ >= 6), s"the border has no gap: $dashes")

  test("an invisible border gets no gap"):
    withGraphvizAsync: graphviz =>
      for
        plain <- draw(graphviz, grouped("", "color=transparent"))
        drawn <- draw(graphviz, grouped(gap("gapgroups=true gapopacity=0.4"), "color=transparent"))
      yield check(
        elements(drawn.svg.ref, "g.cluster").map(_.outerHTML) == elements(plain.svg.ref, "g.cluster").map(_.outerHTML),
        "the group changed"
      )

  test("two arrows that share a node get a gap at a real crossing, and none at the common node"):
    val source = "digraph G {\n  crossings=gap\n  a -> b\n  a -> d\n}"
    withGraphvizAsync: graphviz =>
      for
        graph <- graphOf(graphviz, source)
        keys   = FreeLayout.arrowKeys(graph)
        // The arrow to `d` first goes above the arrow to `b`, and then it goes down through it.
        bends  = graph.arrows.values.filter(_.target.value == "d").map(a => keys(a.id) -> ArrowBends(Vector(LayoutPoint(100, 290), LayoutPoint(200, 110))))
        apart <- draw(graphviz, source, corners)
        drawn <- draw(graphviz, source, corners.copy(arrows = bends.toMap))
      yield
        check(gaps(apart) == 0, s"${gaps(apart)} gaps between two arrows that do not cross")
        check(gaps(drawn) == 1, s"${gaps(drawn)} gaps, and one crossing")

  // The oracle of the rows of the options (ADR 0005): a row applies if and only if its value can change the drawing.
  test("the rules of the options agree with the drawings"):
    val body = crossed.replace("point", "box") + "\n  subgraph cluster_g { b1; b2 }"
    val rows = Seq(GapWidth -> "gapwidth=8", GapOpacity -> "gapopacity=0.5", GapGroups -> "gapgroups=true")
    withGraphvizAsync: graphviz =>
      Future
        .traverse(for base <- Seq("", "crossings=gap", "crossings=none", "crossings=gap splines=none"); row <- rows yield (base, row)):
          case (base, (row, value)) =>
            for
              graph  <- graphOf(graphviz, text(base, body))
              before <- draw(graphviz, text(base, body))
              after  <- draw(graphviz, text(s"$base $value", body))
            yield
              val context = Contexts.diagram(Drawing(Drawer.GraphvizPort, Mode.Auto), Language.Dot, graph)
              val applies = Settings.effect(Kind.Diagram, row, List(context)).effect.applies
              val changed = before.svg.ref.outerHTML != after.svg.ref.outerHTML
              check(applies == changed, s"'$base', $value: the rule says $applies, and the drawing changed: $changed")
        .map(_ => ())

  // The oracle of the Crossings row (ADR 0005): the row applies if and only if the value can change the drawing. The
  // oracle of the other rows reads only the engine (`SettingsBrowserOracleSpec`), and the engine ignores this value.
  private val routings = Seq("", "line", "polyline", "ortho", "curved", "spline", "none")

  for engine <- Layout.values.toSeq do
    test(s"$engine: the rule of the Crossings row agrees with the drawings, for each routing"):
      withGraphvizAsync: graphviz =>
        Future
          .traverse(routings): routing =>
            val attributes = s"layout=$engine" + (if routing.isEmpty then "" else s" splines=$routing")
            // One graph is not sufficient: with some engines and routings, no two arrows of it cross at a large angle.
            val bodies = Seq(crossed, complete, crossed.replace("point", "box"))
            // ortho fails on some graphs (viz-js throws). Then there is no drawing to compare.
            def found(body: String): Future[Option[(Boolean, Int)]] =
              Future.unit
                .flatMap(_ => graphOf(graphviz, text(s"""$attributes crossings="gap"""", body)))
                .map: graph =>
                  val drawer  = if engine == Layout.dot then Drawer.GraphvizPort else Drawer.GraphvizViz(engine)
                  val context = Contexts.diagram(Drawing(drawer, Mode.Auto), Language.Dot, graph)
                  val applies = Settings.effect(Kind.Diagram, Crossings, List(context)).effect.applies
                  (applies, gaps(GraphvizRenderer.drawGraph(graphviz, graph, DiagramLayout.empty, Map.empty).get))
                .transform(result => Success(result.toOption))
            Future.traverse(bodies)(found).map(_.flatten).map: results =>
              check(results.nonEmpty, s"$attributes: no drawing")
              val applies = results.forall(_._1)
              check(results.forall(_._1 == applies), s"$attributes: the rule depends on the graph: $results")
              check(applies == results.exists(_._2 > 0), s"$attributes: the rule says $applies, and the gaps are ${results.map(_._2)}")
          .map(_ => ())

  // ------------------------------------------------------------ one crossing

  test("the later of two arrows with the same length is whole, and the other arrow has one gap of 6 pt"):
    withGraphvizAsync: graphviz =>
      draw(graphviz, cross(), corners).map: drawn =>
        val (lower, upper) = (splines(edge(drawn, "a")).head, splines(edge(drawn, "c")).head)
        check(gapsOf(upper) == 0 && gapsOf(lower) == 1, s"the gaps: lower ${gapsOf(lower)}, upper ${gapsOf(upper)}")
        val Vector(first, second) = pieces(lower): @unchecked
        val (from, to) = (first.last.p1, second.head.p0)
        // The angle between the two diagonals of the box.
        val angle = 2 * math.atan2(200, 300)
        check(math.abs((to - from).length - 6 / math.sin(angle)) < 0.05, s"the gap is ${(to - from).length} pt long")
        // The two arrows cross in the middle of the gap.
        val middle = (from + to) * 0.5
        val near   = pieces(upper).flatten.flatMap(c => (0 to 1000).map(i => (c.at(i / 1000.0) - middle).length)).min
        check(near < 0.2, s"the upper arrow is $near pt from the middle of the gap")

  test("the hit halo and the arrowhead stay whole, and the positions stay"):
    withGraphvizAsync: graphviz =>
      for
        plain <- draw(graphviz, cross(attributes = ""), corners)
        drawn <- draw(graphviz, cross(), corners)
      yield
        for name <- Seq("a", "c") do
          def parts(d: SvgWithPositions) = elements(edge(d, name), s"path.${SelectableElement.hitAreaClass}, polygon").map(_.outerHTML)
          check(parts(plain).size == 2 && parts(drawn) == parts(plain), s"the halo or the arrowhead of $name changed")
        check(drawn.edgePositions == plain.edgePositions, "the positions of the arrows changed")

  // ------------------------------------------------------------ the kinds of arrows

  /** The gaps of each line of the two arrows of [[cross]]. */
  private def gapsOfBoth(first: String, second: String): Future[(Vector[Int], Vector[Int])] =
    TestHelpers.sharedGraphviz.flatMap(draw(_, cross(first, second), corners)).map: drawn =>
      def of(source: String) = elements(drawn.svg.ref, "g.edge")
        .filter(_.querySelector("title").textContent.startsWith(source))
        .flatMap(splines)
        .map(gapsOf)
      (of("a"), of("c"))

  test("each line of a color list has the gap"):
    gapsOfBoth("color=\"red:blue\"", "").map(found => check(found == (Vector(1, 1), Vector(0)), s"$found"))

  test("the parts of a color list with fractions: the part at the crossing has the gap"):
    Future
      .traverse(Seq("", " dir=both")): ends =>
        gapsOfBoth(s"color=\"red;0.3:blue\"$ends", "").map: (lower, upper) =>
          check(lower == Vector(0, 1) && upper == Vector(0), s"$ends: lower $lower, upper $upper")
      .map(_ => ())

  test("a color list above makes one gap below it"):
    gapsOfBoth("", "color=\"red:white:blue\"").map(found => check(found == (Vector(1), Vector(0, 0, 0)), s"$found"))

  test("a tapered arrow is above, and it stays whole"):
    Future
      .traverse(Seq("", " dir=both", " dir=back", " dir=none")): ends =>
        gapsOfBoth(s"style=tapered penwidth=6$ends", "").map: found =>
          check(found == (Vector.empty, Vector(1)), s"$ends: $found")
      .map(_ => ())

  test("a dashed arrow, a dotted arrow and an arrow with a link have the gap"):
    Future
      .traverse(Seq("style=dashed", "style=dotted", "URL=\"https://example.com\"")): attributes =>
        gapsOfBoth(attributes, "").map(found => check(found == (Vector(1), Vector(0)), s"$attributes: $found"))
      .map(_ => ())

  test("an arrow that is not visible makes no gap"):
    Future
      .traverse(Seq("style=invis", "color=transparent", "color=transparent style=tapered")): attributes =>
        gapsOfBoth("", attributes).map(found => check(found._1 == Vector(0), s"$attributes: $found"))
      .map(_ => ())

  test("an arrowhead that is a path stays whole"):
    Future
      .traverse(Seq("arrowhead=curve", "arrowhead=icurve", "arrowhead=curve arrowsize=3")): head =>
        gapsOfBoth(s"$head dir=both arrowtail=curve", "").map: (lower, upper) =>
          check(lower.size == 3 && lower.sum == 1 && upper == Vector(0), s"$head: lower $lower, upper $upper")
      .map(_ => ())

  test("a crossing at an arrowhead makes no gap in the arrowhead"):
    // The arrow `c -> b` goes through the arrowhead of `a -> d`, which is a path.
    val close = corners.copy(nodes = corners.nodes ++ Map("c" -> NodePlace(150, -60), "b" -> NodePlace(400, 120)))
    withGraphvizAsync: graphviz =>
      draw(graphviz, cross(first = "arrowhead=curve arrowsize=3"), close).map: drawn =>
        check(splines(edge(drawn, "a")).tail.map(gapsOf).sum == 0, "the arrowhead has a gap")

  test("the gap is longer below a thick arrow"):
    def length(penwidth: Int) =
      TestHelpers.sharedGraphviz.flatMap(draw(_, cross("", s"penwidth=$penwidth"), corners)).map: drawn =>
        val Vector(first, second) = pieces(splines(edge(drawn, "a")).head): @unchecked
        (second.head.p0 - first.last.p1).length
    for thin <- length(1); thick <- length(7) yield check(math.abs(thick / thin - 2) < 0.05, s"thin $thin, thick $thick")

  test("each part of a merged arrow (concentrate) keeps its full path"):
    val body = "  a -> x; b -> x; c -> x; a -> y; b -> y; c -> y; a -> z; b -> z; c -> z"
    withGraphvizAsync: graphviz =>
      for
        plain <- draw(graphviz, text("concentrate=true", body))
        drawn <- draw(graphviz, text("""concentrate=true crossings="gap"""", body))
      yield check(whole(drawn) == plain.svg.ref.outerHTML, "the drawing with each arrow whole is not the drawing with no value")

  // ------------------------------------------------------------ the copies

  test("a copy with no marks has the same look"):
    withGraphvizAsync: graphviz =>
      draw(graphviz, cross(), corners).map: drawn =>
        val shown = elements(drawn.svg.ref, "path").map(_.getAttribute("d"))
        ArrowPath.forget(drawn.svg.ref)
        check(!drawn.svg.ref.outerHTML.contains("data-gx-full-path"), "a mark stays")
        check(elements(drawn.svg.ref, "path").map(_.getAttribute("d")) == shown, "the look changed")

end CrossingStepSpec
