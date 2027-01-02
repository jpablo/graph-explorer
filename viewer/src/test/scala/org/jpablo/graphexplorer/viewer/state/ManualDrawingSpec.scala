package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.eventbus.EventBus
import com.raquo.airstream.ownership.{ManualOwner, Owner}
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.{BendPath, FreeLayout, FreePlacement}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.Vec
import org.jpablo.graphexplorer.gxcore.layout.FreePlacement.Box
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, DiagramMetadata, LayoutPoint, NodePlace}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.viewer.backends.graphviz.{BendRender, Graphviz, SvgWithPositions}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.components.selection.{GraphvizSelectionStrategy, SelectableElement}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.util.Try

/** The drawing of a free layout (ADR 0004): the bugs C1 to C9 of the review of the manual mode.
  *
  * The tests use the real Graphviz (viz-js) in the browser, with no canvas. They read the drawn SVG of the state.
  * The places of the layout have the y axis up. The SVG has the y axis down.
  */
class ManualDrawingSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ManualDrawingSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private given CanEqual[DiagramLayout, DiagramLayout] = CanEqual.derived

  private final class View(val state: ViewerState, val infos: () => Vector[String])(using Owner):
    val drawing = state.svgWithPositions.observe

    def svg: dom.Element      = drawing.now().get.svg.ref
    def layout: DiagramLayout = state.layout.now()
    def gesture(): Unit       = state.history.markGesture()

    /** The drawn group box of `name`: the box of its first polygon or path, in the frame of the SVG. */
    def groupBox(name: String): Option[Box] =
      clusters.get(name).flatMap(e => Option(e.querySelector("polygon, path"))).map(ManualDrawingSpec.boxOf)

    def clusters: Map[String, dom.Element] =
      svg.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }
        .flatMap(e => Option(e.querySelector("title")).map(_.textContent -> e))
        .toMap

    /** The drawn box of the node `id`, in the frame of the SVG. */
    def nodeBox(id: String): Box =
      val g = svg.querySelectorAll("g.node").toSeq.collect { case e: dom.Element => e }.find(e => GraphvizSelectionStrategy.extractNodeId(e) == NodeId(id))
      check(g.isDefined, s"the drawing has no node $id")
      ManualDrawingSpec.boxOf(Option(g.get.querySelector("ellipse")).orElse(Option(g.get.querySelector("polygon"))).get)

    /** The center of each drawn node relative to the node `anchor`, in points, with the y axis up. */
    def relative(anchor: String): Map[String, (Double, Double)] =
      val d = drawing.now().get.nodePositions
      val a = d(anchor)
      d.map((id, p) => id -> (p.x - a.x, p.y - a.y))

    def edge(id: ArrowId): dom.Element =
      val e = BendRender.edgesById(svg).get(id)
      check(e.isDefined, s"the drawing has no arrow $id")
      e.get

  private def withView(name: String, source: String, layout: DiagramLayout = DiagramLayout.empty)(body: Owner ?=> View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val bus   = EventBus[String]()
        val infos = scala.collection.mutable.ArrayBuffer.empty[String]
        bus.events.foreach(infos += _)
        val view = View(ViewerState(ViewTarget.diagram(name), graphviz, infoBus = bus, initialSource = Some(source)), () => infos.toVector)
        Waits
          .settle(view.state.fullGraphNow().nodeIds.nonEmpty && view.drawing.now().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(view.drawing.now().nonEmpty, "precondition: the diagram has no drawing")
            if layout != DiagramLayout.empty then view.state.history.adoptLayout(layout)
            Waits.after(20)
          .flatMap(_ => body(view))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def pinned(places: (String, (Double, Double))*): DiagramLayout =
    DiagramLayout(nodes = places.map((id, p) => id -> NodePlace(p._1, p._2)).toMap, manual = true)

  private def arrowOf(view: View, s: String, t: String): ArrowId =
    val a = view.state.fullGraphNow().arrows.values.find(x => x.source == NodeId(s) && x.target == NodeId(t))
    check(a.isDefined, s"precondition: no arrow $s -> $t")
    a.get.id

  /** The points of the drawn path `p`, 32 samples on each segment, in the frame of the SVG. */
  private def samples(p: dom.Element): Vector[Vec] =
    BendPath.parsePath(p.getAttribute("d")).flatMap(s => (0 to 32).map(i => s.at(i / 32.0)))

  private def splines(edge: dom.Element): Vector[dom.Element] =
    edge.querySelectorAll(SelectableElement.splineSelector).toSeq.collect { case e: dom.Element => e }.toVector
      .filter(p => Option(p.getAttribute("fill")).contains("none") && BendPath.parsePath(p.getAttribute("d")).nonEmpty)

  private def distance(points: Seq[Vec], p: Vec): Double = points.map(q => (q - p).length).min

  private def textAt(edge: dom.Element, content: String): Vec =
    val t = edge.querySelectorAll("text").toSeq.collect { case e: dom.Element => e }.find(_.textContent == content)
    check(t.isDefined, s"the arrow has no text $content: ${edge.outerHTML.take(400)}")
    Vec(t.get.getAttribute("x").toDouble, t.get.getAttribute("y").toDouble)

  private def svgBoxHolds(b: Box, p: Vec): Boolean = b.x0 <= p.x && p.x <= b.x1 && b.y0 <= p.y && p.y <= b.y1

  // ------------------------------------------------------------ C1: a node with no stored place

  private val c1Source =
    """digraph G {
      |  subgraph cluster_a { label="Group A"; a; b; c }
      |  start -> a
      |  b -> end
      |  end -> c
      |  start -> c
      |}""".stripMargin

  private val c1Pins = pinned("a" -> (0, 0), "b" -> (0, -90), "c" -> (120, -45))

  test("C1: a node with no stored place gets a stored place outside the box of a group that does not hold it"):
    withView("manual-c1-outside", c1Source, c1Pins): view =>
      Waits.settle(view.layout.point("end").isDefined && view.layout.point("start").isDefined, timeoutMs = 3000).map: _ =>
        val box = view.groupBox("cluster_a")
        check(box.isDefined, "the drawing has no box of cluster_a")
        for id <- Seq("start", "end") do
          check(!view.nodeBox(id).intersects(box.get), s"the node $id ${view.nodeBox(id)} is in the box of cluster_a ${box.get}")
        check(view.layout.point("end").isDefined, s"the node end has no stored place: ${view.layout.nodes.keySet}")
        check(view.layout.point("start").isDefined, s"the node start has no stored place: ${view.layout.nodes.keySet}")
        // The computed places are not a step of the history.
        check(!view.state.history.canUndoNow, "the computed places made a step of the history")

  test("C1: a node that an edit of the source adds to a group goes inside its box, and one undo removes it"):
    val pins   = c1Pins.placed(Map("start" -> LayoutPoint(0, 150), "end" -> LayoutPoint(0, -250)))
    val edited = c1Source.replace("label=\"Group A\"; a; b; c }", "label=\"Group A\"; a; b; c; d }")
    withView("manual-c1-edit", c1Source, pins): view =>
      val before = view.layout
      view.gesture()
      view.state.sourceText.set(edited)
      for
        _ <- Waits.settle(view.state.fullGraphNow().nodeIds.contains(NodeId("d")) && view.layout.point("d").isDefined, timeoutMs = 5000)
        _ = check(view.state.fullGraphNow().nodeIds.contains(NodeId("d")), "precondition: the edit did not add d")
        _ = check(view.layout.point("d").isDefined, s"the new node d has no stored place: ${view.layout.nodes.keySet}")
        box = view.groupBox("cluster_a").get
        _ = check(box.holds(view.nodeBox("d")), s"the node d ${view.nodeBox("d")} is not in the box of its group $box")
        _ = Seq("start", "end").foreach(id => check(!view.nodeBox(id).intersects(box), s"the box of cluster_a covers $id"))
        _ = view.state.history.undo()
        _ <- Waits.settle(!view.state.fullGraphNow().nodeIds.contains(NodeId("d")), timeoutMs = 5000)
        _ <- Waits.after(50)
      yield
        check(!view.state.fullGraphNow().nodeIds.contains(NodeId("d")), "one undo did not remove the node d")
        same(view.layout, before, s"one undo did not give back the layout before the edit: ${view.layout} vs $before")
        check(!view.state.history.canUndoNow, "the edit left a second step in the history")
        check(view.state.history.canRedoNow, "the undo has no redo")

  // ------------------------------------------------------------ C2: nodes that touch

  private val c2Source = "digraph G { a -> b; b -> c; a -> c }"

  test("C2: a move that would make two nodes touch stores the nearest free place on the grid"):
    withView("manual-c2-move", c2Source, pinned("a" -> (0, 0), "b" -> (270, 0), "c" -> (270, -180))): view =>
      view.gesture()
      // b goes 54 points to the right of a: the two boxes share a side.
      view.state.moveNodesBy(Set(NodeId("b")), -216, 0)
      val b = view.layout.point("b").get
      check(!FreePlacement.touch(Box.around(b, 54, 36), Box.around(LayoutPoint(0, 0), 54, 36)), s"the move stored b at $b, where it touches a")
      check(b.x % 9 == 0 && b.y % 9 == 0, s"the place of b is not on the grid: $b")
      Future.unit

  test("C2: a new node at a point next to a node goes to the nearest free place"):
    withView("manual-c2-new", c2Source, pinned("a" -> (0, 0), "b" -> (270, 0), "c" -> (270, -180))): view =>
      view.gesture()
      view.state.selection.clear()
      val ids = view.state.fullGraphNow().nodeIds
      view.state.addNodeWithSmartConnection(at = Some(LayoutPoint(54, 0)))
      val added = view.state.fullGraphNow().nodeIds -- ids
      check(added.size == 1, s"precondition: no new node: $added")
      val p = view.layout.point(added.head.value)
      check(p.isDefined, "the new node has no place")
      check(!FreePlacement.touch(Box.around(p.get, 54, 36), Box.around(LayoutPoint(0, 0), 54, 36)), s"the new node at ${p.get} touches a")
      Future.unit

  test("C2: a drawing with nodes that touch shows one message that names them"):
    withView("manual-c2-message", c2Source, pinned("a" -> (0, 0), "b" -> (54, 0), "c" -> (270, -180))): view =>
      Waits.settle(view.infos().exists(_.contains("touch")), timeoutMs = 3000).flatMap: _ =>
        val messages = view.infos().filter(_.contains("touch"))
        check(messages.size == 1, s"the messages: ${view.infos()}")
        check(messages.head.contains("a") && messages.head.contains("b"), s"the message does not name the nodes: ${messages.head}")
        // A new render with the same nodes that touch shows no second message.
        view.gesture()
        view.state.moveNodesBy(Set(NodeId("c")), 9, 0)
        Waits.after(50).map: _ =>
          check(view.infos().count(_.contains("touch")) == 1, s"a new render showed the message again: ${view.infos()}")

  test("C2: twelve labelled groups in one row, with no nodes that touch, keep the routes of the arrows"):
    val n      = 12
    val groups = (0 until n).map(i => s"subgraph cluster_$i { label=\"Group $i\"; n$i }").mkString("\n  ")
    val arrows = (0 until n - 1).map(i => s"n$i -> n${i + 1}").mkString("\n  ")
    val pins   = DiagramLayout(nodes = (0 until n).map(i => s"n$i" -> NodePlace(i * 90.0, 0)).toMap, manual = true)
    withView("manual-c2-row", s"digraph G {\n  $groups\n  $arrows\n}", pins): view =>
      val drawn = view.drawing.now().get
      check(!drawn.warnings.contains("touch"), s"neato draws the arrows straight: ${drawn.warnings}")
      check(drawn.touching.isEmpty, s"the drawing has nodes that touch: ${drawn.touching}")
      check(view.infos().forall(!_.contains("touch")), s"a message about nodes that touch: ${view.infos()}")
      Future.unit

  // ------------------------------------------------------------ C3: an empty group

  test("C3: an empty group draws no box, and an empty nested group does not stretch its parent"):
    val source =
      """digraph G {
        |  subgraph cluster_e { label="Empty" }
        |  subgraph cluster_p { label="P"; a; subgraph cluster_q { label="Q" } }
        |  b
        |}""".stripMargin
    withView("manual-c3", source, pinned("a" -> (300, 300), "b" -> (0, 0))): view =>
      check(!view.clusters.contains("cluster_e"), s"the empty group draws a box: ${view.groupBox("cluster_e")}")
      check(!view.clusters.contains("cluster_q"), s"the empty nested group draws a box: ${view.groupBox("cluster_q")}")
      val p = view.groupBox("cluster_p").get
      val a = view.nodeBox("a")
      // The box of P is the box of a with its margins and its label band, not a box to the corner of the drawing.
      check(p.width <= a.width + 2 * 8 + 1 && p.height <= a.height + 2 * 8 + 40, s"the box of P stretches: $p, a $a")
      Future.unit

  // ------------------------------------------------------------ C4: attributes that move the pinned nodes

  test("C4: ratio and normalize in the source do not move the pinned nodes, and rotate does not turn the drawing"):
    val pins = pinned("a" -> (0, 0), "b" -> (200, 100), "c" -> (100, 300))
    def near(obtained: (Double, Double), expected: (Double, Double)) =
      math.abs(obtained._1 - expected._1) <= 0.5 && math.abs(obtained._2 - expected._2) <= 0.5
    val sources = Seq("ratio=2", "normalize=true", "ratio=0.5", "rotate=90", "landscape=true")
    sources.foldLeft(Future.unit): (before, attr) =>
      before.flatMap: _ =>
        withView(s"manual-c4-$attr", s"graph G { $attr; a -- b; b -- c }", pins): view =>
          val r = view.relative("a")
          check(near(r("b"), (200, 100)) && near(r("c"), (100, 300)), s"with $attr, the pinned nodes moved: $r")
          val transform = view.svg.querySelector(":scope > g.graph").getAttribute("transform")
          check(transform.contains("rotate(0)"), s"with $attr, the drawing turns: $transform")
          Future.unit

  // ------------------------------------------------------------ C5: a group with an HTML label

  test("C5: the shapes of an HTML label of a group move with its text, and the frame is the box of the group"):
    val table = """<<table bgcolor="yellow"><tr><td>Title</td></tr></table>>"""
    def source(extra: String) = s"digraph G { subgraph cluster_h { label=$table; $extra a; b } c }"
    Seq("", "peripheries=0;").foldLeft(Future.unit): (before, extra) =>
      before.flatMap: _ =>
        withView(s"manual-c5-${extra.length}", source(extra), pinned("a" -> (0, 0), "b" -> (90, 0), "c" -> (0, -200))): view =>
          val cluster = view.clusters("cluster_h")
          val yellow  = Option(cluster.querySelector("polygon[fill=\"yellow\"]")).map(ManualDrawingSpec.boxOf)
          check(yellow.isDefined, s"no yellow table: ${cluster.outerHTML.take(500)}")
          val text = cluster.querySelectorAll("text").toSeq.collect { case e: dom.Element => e }.find(_.textContent == "Title").get
          val at   = Vec(text.getAttribute("x").toDouble, text.getAttribute("y").toDouble)
          check(svgBoxHolds(yellow.get, at), s"[$extra] the text $at is not in its table ${yellow.get}")
          val label = view.drawing.now().get.groupLabels("cluster_h").size.get
          check(yellow.get.width <= label._1 + 1, s"[$extra] the table stretches: ${yellow.get}, label $label")
          // The table is in the label band, above the nodes.
          Seq("a", "b").foreach(id => check(yellow.get.y1 <= view.nodeBox(id).y0 + 0.5, s"[$extra] the table ${yellow.get} covers the node $id ${view.nodeBox(id)}"))
          Future.unit

  // ------------------------------------------------------------ C6: the labels of an arrow with bends

  test("C6: an HTML label of an arrow with a bend moves as one group, off the path, and each color path gets the route"):
    val source =
      """digraph G {
        |  a -> b [label=<<table bgcolor="yellow"><tr><td>T1</td></tr><tr><td>T2</td></tr></table>> xlabel="ex" headlabel="hd" color="red:blue"]
        |}""".stripMargin
    withView("manual-c6", source, pinned("a" -> (0, 0), "b" -> (270, 0))): view =>
      val ab  = arrowOf(view, "a", "b")
      val key = FreeLayout.arrowKeys(view.state.fullGraphNow())(ab)
      view.gesture()
      view.state.layout.set(view.layout.withBends(key, Vector(LayoutPoint(135, 135))))
      Waits.after(30).map: _ =>
        val edge  = view.edge(ab)
        val bend  = BendRender.toSvg(LayoutPoint(135, 135), view.state.layoutOffsetNow())
        val paths = splines(edge)
        check(paths.size == 2, s"the arrow has ${paths.size} color paths: ${edge.outerHTML.take(600)}")
        paths.foreach(p => check(distance(samples(p), bend) <= 3, s"a color path does not go through the bend: ${p.outerHTML}"))
        val yellow = ManualDrawingSpec.boxOf(edge.querySelector("polygon[fill=\"yellow\"]"))
        Seq("T1", "T2").foreach(t => check(svgBoxHolds(yellow, textAt(edge, t)), s"the text $t ${textAt(edge, t)} is not in its table $yellow"))
        val route = samples(paths.head)
        check(route.forall(p => !svgBoxHolds(yellow, p)), s"the table $yellow lies on the path")
        val mid = BendPath.pointAtHalf(BendPath.parsePath(paths.head.getAttribute("d")))
        check((Vec(yellow.center.x, yellow.center.y) - mid).length <= 80, s"the table $yellow is not near the middle of the path $mid")
        val ex = textAt(edge, "ex")
        check(distance(route, ex + Vec(0, -4)) >= 4, s"the xlabel $ex lies on the path")
        val head = view.drawing.now().get.edgePositions(ab.value).endPoint
        check((textAt(edge, "hd") - Vec(head.x, -head.y)).length <= 40, s"the head label ${textAt(edge, "hd")} is not near the head $head")

  // ------------------------------------------------------------ C8: the first bend with no pinned node

  test("C8: the first bend of a manual diagram with no stored place pins the drawn nodes and draws the bend"):
    withView("manual-c8", "digraph G { a -> b }", DiagramLayout(manual = true)): view =>
      val ab = arrowOf(view, "a", "b")
      val d  = view.drawing.now().get.nodePositions
      val p  = LayoutPoint((d("a").x + d("b").x) / 2 + 100, (d("a").y + d("b").y) / 2)
      val before = view.layout
      view.gesture()
      view.state.setArrowBends(ab, Vector(p))
      Waits.after(30).map: _ =>
        val bend = BendRender.toSvg(p, view.state.layoutOffsetNow())
        val path = splines(view.edge(ab)).head
        check(distance(samples(path), bend) <= 3, s"the arrow does not go through the bend $bend: ${path.getAttribute("d")}")
        check(view.layout.nodes.keySet == Set("a", "b"), s"the first bend did not pin the drawn nodes: ${view.layout.nodes.keySet}")
        view.state.history.undo()
        // The first render already stored a place for each node with no place (C1). One undo removes the bend.
        same(view.layout, before, "one undo did not remove the bend")
        check(view.layout.arrows.isEmpty, s"one undo kept the bend: ${view.layout.arrows}")

  // ------------------------------------------------------------ D1: the box of a collapsed group

  /** A Graphviz that counts each render of a drawing (`textToSvg`). The parse of the text is not a render. */
  private def countingGraphviz(count: () => Unit): Future[Graphviz] =
    VizJS.instance().toFuture.map: viz =>
      new Graphviz(viz):
        override def textToSvg(dot: DotText, images: ImageDim.Table): Try[SvgWithPositions] =
          count()
          super.textToSvg(dot, images)

  private val d1Source =
    """digraph G {
      |  subgraph cluster_g { label="Group"; a; b }
      |  a -> b
      |  b -> c
      |  c -> d
      |}""".stripMargin

  // Found on 2026-11-28. The render computed a place for the box of a collapsed group, and the layout did not store
  // it. Thus each render of a manual diagram with a collapsed group drew the diagram two times.
  test("D1: a render of a manual diagram with a collapsed group calls Graphviz once when the box does not change"):
    var renders = 0
    val owner   = ManualOwner()
    countingGraphviz(() => renders += 1)
      .flatMap: graphviz =>
        given Owner = owner
        val state   = ViewerState(ViewTarget.diagram("manual-d1-count"), graphviz, initialSource = Some(d1Source))
        val drawing = state.svgWithPositions.observe
        def group   = state.fullGraphNow().membership(NodeId("a"))
        def box     = group.flatMap(g => drawing.now().flatMap(_.nodePositions.get(g.value)))
        def moveD(y: Double): Future[Int] =
          val n0 = renders
          state.history.markGesture()
          state.placeNodes(Map(NodeId("d") -> LayoutPoint(200, y)))
          Waits.after(50).map(_ => renders - n0)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty && drawing.now().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            state.history.adoptLayout(pinned("a" -> (0, 0), "b" -> (0, -90), "c" -> (200, 0), "d" -> (200, -90)))
            check(group.isDefined, "precondition: a is not in a group")
            state.toggleGroupCollapsed(group.get)
            Waits.settle(box.isDefined).flatMap(_ => Waits.after(50))
          .flatMap: _ =>
            check(box.isDefined, s"precondition: the drawing has no box for the collapsed group: ${state.visibleGraphNow().nodeIds}")
            Future.unit
          .flatMap(_ => moveD(-180))
          .flatMap: withMembers =>
            check(withMembers == 1, s"with stored members, one render of the diagram called Graphviz $withMembers times")
            // The box sits at the center of the stored places of its members.
            val offset = state.layoutOffsetNow()
            box.foreach: p =>
              check(math.abs(p.x + offset._1 - 0) <= 0.6 && math.abs(p.y + offset._2 - -45) <= 0.6, s"the box is not at the center of its members: $p, $offset")
            // A group with no stored member: the first render computes the place of the box, and the layout stores it.
            state.history.adoptLayout(pinned("c" -> (200, 0), "d" -> (200, -90)))
            Waits.after(100)
          .flatMap(_ => moveD(-180))
          .map: withNoMember =>
            check(withNoMember == 1, s"with no stored member, one render of the diagram called Graphviz $withNoMember times")
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  // ------------------------------------------------------------ C9: the cache key of the thumbnails

  test("C9: the cache key of a thumbnail has the version of this drawing rule"):
    val key = ThumbnailRenderer.cacheKeyOf("digraph { a }")
    check(key.startsWith("thumb-v10\u0000"), s"the key has an old version: ${key.takeWhile(_ != '\u0000')}")
    Future.unit

  test("a card draws again when the person opens a stack"):
    val closed = ThumbnailView.of(DiagramMetadata(), DiagramLayout.empty)
    val open   = ThumbnailView.of(DiagramMetadata(openStacks = Set("node:base")), DiagramLayout.empty)
    check(closed.key != open.key, s"one key for two drawings: ${open.key}")
    check(open.metadata.openStacks == Set("node:base"), "the view of the card has no open stack")
    Future.unit

  test("a card draws again when the person turns the columns on"):
    val off = ThumbnailView.of(DiagramMetadata(), DiagramLayout.empty)
    val on  = ThumbnailView.of(DiagramMetadata(columns = true), DiagramLayout.empty)
    check(off.key != on.key, s"one key for two drawings: ${on.key}")
    check(on.metadata.columns, "the view of the card has no columns")
    Future.unit

object ManualDrawingSpec:

  /** The box of a polygon, a path or an ellipse of a Graphviz SVG, in the frame of the SVG. */
  def boxOf(e: dom.Element): Box =
    if e.tagName.equalsIgnoreCase("ellipse") then
      val (cx, cy, rx, ry) = (e.getAttribute("cx").toDouble, e.getAttribute("cy").toDouble, e.getAttribute("rx").toDouble, e.getAttribute("ry").toDouble)
      Box(cx - rx, cy - ry, cx + rx, cy + ry)
    else
      val points =
        if e.tagName.equalsIgnoreCase("path") then BendPath.pathPoints(e.getAttribute("d"))
        else BendPath.pathPoints(e.getAttribute("points"))
      Box(points.map(_.x).min, points.map(_.y).min, points.map(_.x).max, points.map(_.y).max)
