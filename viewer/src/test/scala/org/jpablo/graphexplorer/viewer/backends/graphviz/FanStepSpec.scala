package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.DrawnArrow
import org.jpablo.graphexplorer.gxcore.layout.BendPath.Vec
import org.jpablo.graphexplorer.gxcore.layout.{ArrowCrossings, FreeLayout}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, NodePlace}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.ArrowPosition
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Fan, Layout}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.settings.*
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.util.Success

/** The fans in a real drawing of the `dot` port (`fan=true`). `ArrowFansSpec` has the laws of the paths.
  *
  * The checks throw AssertionError, not munit's `assert`: through the Scala.js test bridge and the sbt client, a munit
  * FailException arrives with no message.
  */
class FanStepSpec extends FunSuite with TestHelpers:

  private given CanEqual[ArrowPosition, ArrowPosition] = CanEqual.derived

  override def munitFixtures = List(mockStorageFixture())

  override def munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[FanStepSpec] $clue")

  // ------------------------------------------------------------ the drawings

  /** The tail port and the head port for each direction of the ranks. */
  private val ports = Map("LR" -> ("e", "w"), "RL" -> ("w", "e"), "TB" -> ("s", "n"), "BT" -> ("n", "s"))

  /** A node with many arrows from one point, and a wide node in the next rank. The arrows cross near `hub`. */
  private def hub(attributes: String, rankdir: String = "LR", first: String = ""): String =
    val (tail, head) = ports(rankdir)
    s"""digraph G {
       |  rankdir=$rankdir $attributes
       |  node [shape=box]; edge [tailport=$tail headport=$head]
       |  wide [label="a wide node of the rank"]
       |  hub -> n1 [$first]
       |  hub -> wide; hub -> n2; hub -> n3; hub -> n4; hub -> n5; hub -> n6
       |  hub -> far1; hub -> far2; hub -> far3
       |  n5 -> far1; n6 -> far2; n5 -> far3; n6 -> far3; n5 -> far2; n6 -> far1
       |}""".stripMargin

  private def graphOf(graphviz: Graphviz, dot: String): Future[ViewerGraph] = DotExtractor(graphviz).textToGraph(dot)

  /** The graph, and its drawing in the app. */
  private def draw(dot: String, layout: DiagramLayout = DiagramLayout.empty): Future[(ViewerGraph, SvgWithPositions)] =
    for
      graphviz <- TestHelpers.sharedGraphviz
      graph    <- graphOf(graphviz, dot)
    yield (graph, GraphvizRenderer.drawGraph(graphviz, graph, layout, FreeLayout.bendsByArrow(graph, layout)).get)

  // ------------------------------------------------------------ reads of an SVG

  private def elements(root: dom.Element, selector: String): Vector[dom.Element] = root.querySelectorAll(selector).toVector

  private def spline(edge: dom.Element): dom.Element = edge.querySelector(SelectableElement.splineSelector)

  private def edges(drawn: SvgWithPositions): Vector[dom.Element] = elements(drawn.svg.ref, "g.edge")

  private def name(edge: dom.Element): String = edge.querySelector("title").textContent.replaceAll(":[nsew]", "")

  private def paths(drawn: SvgWithPositions): Map[String, String] =
    edges(drawn).map(e => name(e) -> ArrowPath.full(spline(e)).get).toMap

  /** The number of crossings between two arrows that leave `hub`. */
  private def crossingsAtHub(graph: ViewerGraph, drawn: SvgWithPositions): Int =
    val arrows =
      for
        (id, edge) <- BendRender.edgesInOrder(drawn.svg.ref)
        arrow      <- graph.arrows.get(id) if arrow.source.value == "hub"
      yield DrawnArrow(arrow.source, arrow.target, Vector(ArrowPath.segments(spline(edge))))
    check(arrows.size == 10, s"precondition: ${arrows.size} arrows leave hub")
    ArrowCrossings.crossings(arrows).size

  /** The drawing with no arrows. */
  private def withNoArrows(drawn: SvgWithPositions): String =
    val copy = drawn.svg.ref.cloneNode(true).asInstanceOf[dom.Element]
    elements(copy, "g.edge").foreach(_.remove())
    copy.outerHTML

  private def points(shape: dom.Element): Vector[Vec] = BendRender.pointsOf(shape.getAttribute("points"))

  // ------------------------------------------------------------ the fan

  for rankdir <- ports.keys.toSeq.sorted do
    test(s"$rankdir: with fan=true, the arrows of a node do not cross each other, and only arrows change"):
      for
        (graph, plain) <- draw(hub("", rankdir))
        (_, drawn)     <- draw(hub("fan=true", rankdir))
      yield
        check(crossingsAtHub(graph, plain) > 3, s"precondition: ${crossingsAtHub(graph, plain)} crossings with no fan")
        check(crossingsAtHub(graph, drawn) == 0, s"${crossingsAtHub(graph, drawn)} crossings with the fan")
        check(withNoArrows(drawn) == withNoArrows(plain), "a node or a text changed")
        check(paths(drawn).keySet == paths(plain).keySet, "the arrows are not the same")

  test("the halo and the stored position of an arrow have the new path, and the arrowhead keeps its tip and its size"):
    for
      (_, plain)     <- draw(hub(""))
      (graph, drawn) <- draw(hub("fan=true"))
    yield
      val before  = edges(plain).map(e => name(e) -> e).toMap
      val changed = edges(drawn).filter(e => ArrowPath.full(spline(e)) != ArrowPath.full(spline(before(name(e)))))
      check(changed.size > 5, s"precondition: ${changed.size} arrows changed")
      for e <- changed do
        val d = spline(e).getAttribute("d")
        check(e.querySelector(s"path.${SelectableElement.hitAreaClass}").getAttribute("d") == d, s"${name(e)}: the halo has another path")
        val line     = ArrowPath.segments(spline(e))
        val (id, _)  = BendRender.edgesInOrder(drawn.svg.ref).find(_._2 eq e).get
        val controls = drawn.edgePositions(id.value).controlPoints.map(p => Vec(p.x, -p.y)).toVector
        val expected = line.head.p0 +: line.flatMap(c => Vector(c.c1, c.c2, c.p1))
        check(controls.size == expected.size && controls.zip(expected).forall((p, q) => (p - q).length < 0.02), s"${name(e)}: the position has another path")
        // The tip is the point of the arrowhead that is farthest from the end of the line.
        def tip(edge: dom.Element): Vec =
          val end = ArrowPath.segments(spline(edge)).last.p1
          points(edge.querySelector("polygon")).maxBy(p => (p - end).length)
        val old = before(name(e))
        check((tip(e) - tip(old)).length < 0.05, s"${name(e)}: the tip went from ${tip(old)} to ${tip(e)}")
        def sides(edge: dom.Element) =
          val ps = points(edge.querySelector("polygon"))
          ps.zip(ps.tail).map((p, q) => (q - p).length)
        check(sides(e).zip(sides(old)).forall((a, b) => math.abs(a - b) < 0.05), s"${name(e)}: the arrowhead has another size")
        // An arrow with a new end has an arrowhead along the end of its line. A long arrow keeps its end.
        val end   = line.last.p1
        val along = (end - line.last.c2).unit.get
        val head  = (tip(e) - end).unit.get
        val kept  = (end - ArrowPath.segments(spline(old)).last.p1).length < 0.01
        check(kept || (along - head).length < 0.05, s"${name(e)}: the line has the direction $along, and the arrowhead $head")
      check(graph.arrows.size == drawn.edgePositions.size, "an arrow has no position")

  test("an arrow with a label, a color list or a tapered arrow keeps its path, and the other arrows get the fan"):
    Future
      .traverse(Seq("label=\"text\"", "xlabel=\"text\"", "color=\"red:blue\"", "style=tapered penwidth=5")): first =>
        for
          (_, plain) <- draw(hub("", first = first))
          (_, drawn) <- draw(hub("fan=true", first = first))
        yield
          // `data-gx-part` is a mark of `BendRender.partsOf`, and it is not a part of the look.
          def look(d: SvgWithPositions) = edges(d).find(e => name(e) == "hub->n1").get.outerHTML.replaceAll(" data-gx-part=\"[^\"]*\"", "")
          check(look(drawn) == look(plain), s"$first: the arrow changed")
          def others(d: SvgWithPositions) = edges(d).filter(e => name(e) != "hub->n1").map(e => spline(e).getAttribute("d"))
          check(others(plain).zip(others(drawn)).count(_ != _) > 3, s"$first: the other arrows have no fan")
      .map(_ => ())

  test("a dashed arrow and an arrow with a link get the fan too"):
    Future
      .traverse(Seq("style=dashed", "URL=\"https://example.com\"")): first =>
        for
          (_, plain)     <- draw(hub("", first = first))
          (graph, drawn) <- draw(hub("fan=true", first = first))
        yield
          check(paths(drawn)("hub->n1") != paths(plain)("hub->n1"), s"$first: the arrow has its old path")
          check(crossingsAtHub(graph, drawn) == 0, s"$first: the fan has crossings")
      .map(_ => ())

  test("a free layout has no fans"):
    val places = for (n, i) <- Seq("hub", "wide", "n1", "n2", "n3", "n4", "n5", "n6", "far1", "far2", "far3").zipWithIndex yield
      n -> NodePlace(if i == 0 then 0 else if i < 8 then 250 else 450, if i == 0 then 0 else (i % 8) * 60)
    val layout = DiagramLayout(nodes = places.toMap, manual = true)
    for
      (_, plain) <- draw(hub(""), layout)
      (_, drawn) <- draw(hub("fan=true"), layout)
    yield check(drawn.svg.ref.outerHTML == plain.svg.ref.outerHTML, "the fan changed the drawing")

  test("the gaps come after the fans: the full path of an arrow with a gap is the path of the fan"):
    for
      (_, fan)  <- draw(hub("fan=true"))
      (_, both) <- draw(hub("fan=true crossings=gap"))
    yield
      check(paths(both) == paths(fan), "the full paths are not the paths of the fan")
      check(both.edgePositions == fan.edgePositions, "the positions of the arrows are not the same")
      check(elements(both.svg.ref, "[data-gx-full-path]").nonEmpty, "precondition: no arrow has a gap")

  // ------------------------------------------------------------ the rule

  // The oracle of the Fan row (ADR 0005): the row applies if and only if the value can change the drawing. `fdp` and
  // `sfdp` are not here: two drawings of one text are not the same in one viz-js instance. `CrossingStepSpec` has them.
  test("the rule of the Fan row agrees with the drawings, for each routing and for an engine with no ranks"):
    val cases = Seq("", "splines=spline", "splines=true", "splines=compound compound=true", "splines=line", "splines=polyline", "splines=ortho",
      "splines=curved", "splines=none", "layout=neato", "layout=circo", "layout=twopi")
    Future
      .traverse(cases): attributes =>
        (for
          (_, plain)     <- draw(hub(attributes))
          (graph, drawn) <- draw(hub(s"$attributes fan=true"))
        yield
          val engine  = Seq(Layout.neato, Layout.circo, Layout.twopi).find(e => attributes == s"layout=$e")
          val drawer  = engine.fold(Drawer.GraphvizPort)(Drawer.GraphvizViz(_))
          val context = Contexts.diagram(Drawing(drawer, Mode.Auto), Language.Dot, graph)
          val applies = Settings.effect(Kind.Diagram, Fan, List(context)).effect.applies
          val changed = drawn.svg.ref.outerHTML != plain.svg.ref.outerHTML
          s"$attributes: the rule says $applies, and the drawing changed: $changed" -> (applies == changed)
        ).transform(r => Success(r.toOption))
      .map: results =>
        val found = results.flatten
        check(found.size >= cases.size - 1, s"only ${found.size} of ${cases.size} cases have a drawing")
        check(found.forall(_._2), found.filterNot(_._2).map(_._1).mkString("\n"))

end FanStepSpec
