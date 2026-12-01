package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.unsafeWindowOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The label of a group in a free layout (ADR 0004).
  *
  * `dot` keeps space for the label of a group (a DOT cluster) above its nodes. `neato` draws the free layout. It draws
  * each group as a box around its nodes, with no space for the label. The label then goes on the nodes, and a node
  * hides it.
  *
  * Found on 2026-11-27 in the example "Groups": after Manual, the node `b0` hid the label "process #2".
  */
class ClusterLabelSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "ClusterLabelSpec"
  def canvasDiagramId = "cluster-label"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val groups =
    """digraph G {
      |  subgraph cluster_0 {
      |    style=filled; color=lightgrey; node [style=filled, color=white]
      |    a0 -> a1 -> a2 -> a3
      |    label = "process #1"
      |  }
      |  subgraph cluster_1 {
      |    node [style=filled]
      |    b0 -> b1 -> b2 -> b3
      |    label = "process #2"
      |    color = blue
      |  }
      |  start -> a0
      |  start -> b0
      |  a1 -> b3
      |  b2 -> a3
      |  a3 -> a0
      |  a3 -> end
      |  b3 -> end
      |  start [shape=Mdiamond]
      |  end [shape=Msquare]
      |}""".stripMargin

  private type Box = (Double, Double, Double, Double) // left, top, right, bottom

  private def boxOf(e: dom.Element): Box =
    val r = e.getBoundingClientRect()
    (r.left, r.top, r.right, r.bottom)

  private def overlaps(p: Box, q: Box): Boolean =
    p._1 < q._3 - 0.5 && q._1 < p._3 - 0.5 && p._2 < q._4 - 0.5 && q._2 < p._4 - 0.5

  private def inside(p: Box, q: Box): Boolean =
    p._1 >= q._1 - 1 && p._3 <= q._3 + 1 && p._2 >= q._2 - 1 && p._4 <= q._4 + 1

  private def fmt(b: Box): String = f"(${b._1}%.1f,${b._2}%.1f,${b._3}%.1f,${b._4}%.1f)"

  /** Each fault of the group labels: a label that a node covers, or a label outside the box of its group. */
  private def labelFaults(canvas: TestCanvas): Seq[String] =
    val nodes = canvas.box.querySelectorAll("g.node").toSeq.collect { case g: dom.Element => g }.map: g =>
      val shape = Option(g.querySelector("ellipse")).orElse(Option(g.querySelector("polygon"))).getOrElse(g)
      (Option(g.querySelector("title")).map(_.textContent).getOrElse(g.id), boxOf(shape))
    val clusters = canvas.box.querySelectorAll("g.cluster").toSeq.collect { case g: dom.Element => g }
    clusters.flatMap: cluster =>
      val name  = Option(cluster.querySelector("title")).map(_.textContent).getOrElse(cluster.id)
      val frame = Option(cluster.querySelector("polygon")).orElse(Option(cluster.querySelector("path"))).map(boxOf)
      cluster.querySelectorAll("text").toSeq.collect { case t: dom.Element => t }.flatMap: text =>
        val label   = boxOf(text)
        val covered = nodes.filter((_, b) => overlaps(label, b)).map((id, b) => s"$id ${fmt(b)}")
        val coveredFault =
          Option.when(covered.nonEmpty)(s"$name: the label '${text.textContent}' ${fmt(label)} is under the nodes ${covered.mkString(", ")}")
        val outsideFault = frame.filterNot(f => inside(label, f)).map: f =>
          s"$name: the label '${text.textContent}' ${fmt(label)} is not in the box of its group ${fmt(f)}"
        coveredFault.toSeq ++ outsideFault.toSeq

  /** Each group box, and each label, that the sheet of the drawing does not hold. The sheet is the background polygon
    * of Graphviz, and the svg must show all of it.
    */
  private def sheetFaults(canvas: TestCanvas): Seq[String] =
    // A graph with a URL or a tooltip has its sheet in a link (emit_page in Graphviz).
    Option(canvas.svg.querySelector("g.graph > polygon, g.graph > g > a > polygon")).map(boxOf)
      .fold(Seq("the drawing has no sheet")): sheet =>
        val parts = canvas.box.querySelectorAll("g.cluster polygon, g.cluster path, g.cluster text").toSeq.collect { case e: dom.Element => e }
        parts.map(boxOf).filterNot(inside(_, sheet)).map(b => s"the part ${fmt(b)} is not on the sheet ${fmt(sheet)}")

  /** Freeze the diagram, and wait for the drawing of the free layout. */
  private def freeze(canvas: TestCanvas, first: NodeId): Future[Unit] =
    val before = canvas.svg
    canvas.state.history.markGesture()
    canvas.state.freezeLayout()
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(first).isDefined, timeoutMs = 10000)
      .flatMap(_ => Waits.after(100))
      .map(_ => check(canvas.state.layout.now().isManual, "precondition: Freeze did not set the manual mode"))

  test("in a free layout, the label of each group is in the box of the group, and no node covers it"):
    withCanvas(groups, NodeId("a0")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      Waits
        .after(300)
        .flatMap: _ =>
          // The automatic layout (dot) keeps space for each label: this is the look to keep.
          val auto = labelFaults(canvas)
          check(auto.isEmpty, s"precondition: the automatic layout already has a fault: ${auto.mkString("; ")}")
          freeze(canvas, NodeId("a0"))
        .map: _ =>
          val faults = labelFaults(canvas) ++ sheetFaults(canvas)
          check(faults.isEmpty, s"in the free layout: ${faults.mkString("; ")}")

  test("in a free layout of a graph with a URL and a tooltip, the sheet holds each group box and each label"):
    val linked = groups.replaceFirst("""digraph (\w+) \{""", """digraph $1 { tooltip="About"; URL="https://example.com";""")
    withCanvas(linked, NodeId("a0")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      Waits
        .after(300)
        .flatMap(_ => freeze(canvas, NodeId("a0")))
        .map: _ =>
          check(
            canvas.svg.querySelector("g.graph > g > a > polygon") != null,
            s"precondition: the sheet is not in the link of the graph: ${canvas.svg.outerHTML.take(600)}"
          )
          val faults = labelFaults(canvas) ++ sheetFaults(canvas)
          check(faults.isEmpty, s"in the free layout: ${faults.mkString("; ")}")

  private val bottomRight =
    """digraph G {
      |  subgraph cluster_x {
      |    labelloc = b; labeljust = r
      |    label = "short"
      |    p -> q
      |  }
      |  r -> p
      |}""".stripMargin

  test("in a free layout, labelloc=b and labeljust=r put the label at the bottom right of the box"):
    withCanvas(bottomRight, NodeId("p")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      // Two nodes far apart: the box is wider than the label, so the place of the label shows the justification.
      val before = canvas.svg
      canvas.state.history.markGesture()
      canvas.state.placeNodes(Map(NodeId("p") -> LayoutPoint(0, 0), NodeId("q") -> LayoutPoint(200, -90), NodeId("r") -> LayoutPoint(0, 120)))
      Waits
        .settle(!(canvas.svg eq before) && canvas.nodeGroup(NodeId("q")).isDefined, timeoutMs = 10000)
        .flatMap(_ => Waits.after(200))
        .map: _ =>
          val faults = labelFaults(canvas) ++ sheetFaults(canvas)
          check(faults.isEmpty, s"in the free layout: ${faults.mkString("; ")}")
          val cluster = Option(canvas.box.querySelector("g.cluster"))
          check(cluster.exists(c => c.querySelector("polygon") != null && c.querySelector("text") != null), s"no group box with a label: ${cluster.map(_.outerHTML)}")
          val frame = boxOf(cluster.get.querySelector("polygon"))
          val label = boxOf(cluster.get.querySelector("text"))
          val q     = boxOf(canvas.nodeGroup(NodeId("q")).get)
          check(label._2 >= q._4, s"the label ${fmt(label)} is not below the lowest node ${fmt(q)}")
          check(frame._3 - label._3 < (label._1 - frame._1) / 4, s"the label ${fmt(label)} is not at the right of the box ${fmt(frame)}")

  private val mermaidGroups =
    """flowchart TB
      |  subgraph one [process number one]
      |    A --> B
      |  end
      |  S --> A
      |""".stripMargin

  test("in a free layout, the label of a Mermaid subgraph is in the box of the group, and no node covers it"):
    withCanvasWhen(mermaidGroups, "the Mermaid drawing shows a group")(_.box.querySelector("g.cluster") != null): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      val before = canvas.svg
      canvas.state.history.markGesture()
      canvas.state.freezeLayout()
      Waits
        .settle(!(canvas.svg eq before) && canvas.nodeGroup(NodeId("A")).isDefined, timeoutMs = 10000)
        .flatMap(_ => Waits.after(100))
        .map: _ =>
          check(canvas.state.layout.now().isManual, "precondition: Freeze did not set the manual mode")
          check(canvas.box.querySelector("g.cluster text") != null, "precondition: the free layout shows no group label")
          val faults = labelFaults(canvas) ++ sheetFaults(canvas)
          check(faults.isEmpty, s"in the free layout: ${faults.mkString("; ")}")

  // ------------------------------------------------------------ E1: a label band over a pinned node of a different group

  /** Pin the nodes at `places`, and wait for the drawing that shows the node `first`. */
  private def pinned(canvas: TestCanvas, first: NodeId, places: Map[String, LayoutPoint]): Future[Unit] =
    val before = canvas.svg
    canvas.state.history.markGesture()
    canvas.state.placeNodes(places.map((id, p) => NodeId(id) -> p))
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(first).isDefined, timeoutMs = 10000)
      .flatMap(_ => Waits.after(100))

  private def clusterFrame(canvas: TestCanvas): Box =
    val cluster = Option(canvas.box.querySelector("g.cluster"))
    check(cluster.isDefined, "precondition: the drawing has no group box")
    boxOf(Option(cluster.get.querySelector("polygon")).orElse(Option(cluster.get.querySelector("path"))).get)

  private def labelBox(canvas: TestCanvas): Box =
    val text = Option(canvas.box.querySelector("g.cluster text"))
    check(text.isDefined, "precondition: the group box has no label")
    boxOf(text.get)

  private def nodeBox(canvas: TestCanvas, id: String): Box =
    val g = canvas.nodeGroup(NodeId(id))
    check(g.isDefined, s"precondition: the drawing has no node $id")
    boxOf(Option(g.get.querySelector("ellipse")).orElse(Option(g.get.querySelector("polygon"))).get)

  private def infosOf(canvas: TestCanvas): (scala.collection.mutable.Buffer[String], () => Unit) =
    val owner = com.raquo.airstream.ownership.ManualOwner()
    val infos = scala.collection.mutable.Buffer.empty[String]
    canvas.state.infoBus.events.foreach(infos += _)(using owner)
    (infos, () => owner.killSubscriptions())

  private val bandSource =
    """digraph G {
      |  subgraph cluster_g { label="Group"; a; b }
      |  a -> b
      |  w
      |}""".stripMargin

  test("E1: when the top band of a group covers a pinned node of no group, the band and the label go to the bottom"):
    withCanvas(bandSource, NodeId("a")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      // The content box of the group ends 26 points above the centers (18 + the margin of 8). The node w is above
      // that, in the band of the label.
      pinned(canvas, NodeId("w"), Map("a" -> LayoutPoint(0, 0), "b" -> LayoutPoint(120, 0), "w" -> LayoutPoint(60, 54))).map: _ =>
        val frame = clusterFrame(canvas)
        val w     = nodeBox(canvas, "w")
        val label = labelBox(canvas)
        val a     = nodeBox(canvas, "a")
        check(!overlaps(frame, w), s"the group box ${fmt(frame)} covers the node w ${fmt(w)}")
        check(label._2 >= a._4, s"the label ${fmt(label)} is not below the nodes of the group ${fmt(a)}")
        check(inside(label, frame), s"the label ${fmt(label)} is not in the box ${fmt(frame)}")
        // The places of a new node (FreePlacement) use the side that the drawing uses.
        val side = canvas.state.renderState.observe(using unsafeWindowOwner).now().drawing.flatMap(_.groupLabels.get("cluster_g")).map(_.top)
        same(side, Some(false), "the drawing gives the top band to the places of a new node")

  test("E1: a group with labelloc=b mirrors the rule: a node under the bottom band puts the band at the top"):
    val source = bandSource.replace("label=\"Group\";", "label=\"Group\"; labelloc=b;")
    withCanvas(source, NodeId("a")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      pinned(canvas, NodeId("w"), Map("a" -> LayoutPoint(0, 0), "b" -> LayoutPoint(120, 0), "w" -> LayoutPoint(60, -54))).map: _ =>
        val frame = clusterFrame(canvas)
        val w     = nodeBox(canvas, "w")
        val label = labelBox(canvas)
        val a     = nodeBox(canvas, "a")
        check(!overlaps(frame, w), s"the group box ${fmt(frame)} covers the node w ${fmt(w)}")
        check(label._4 <= a._2, s"the label ${fmt(label)} is not above the nodes of the group ${fmt(a)}")

  test("E1: when both bands cover a node, the box keeps its band, nothing moves, and one message names the node and the group"):
    val source =
      """digraph G {
        |  subgraph cluster_g { label="Group"; a; b }
        |  a -> b
        |  w
        |  v
        |  far
        |}""".stripMargin
    withCanvas(source, NodeId("a")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      val (infos, stop) = infosOf(canvas)
      val places = Map(
        "a"   -> LayoutPoint(0, 0),
        "b"   -> LayoutPoint(120, 0),
        "w"   -> LayoutPoint(60, 54),
        "v"   -> LayoutPoint(60, -54),
        "far" -> LayoutPoint(400, 0)
      )
      pinned(canvas, NodeId("w"), places)
        .flatMap: _ =>
          val label = labelBox(canvas)
          val a     = nodeBox(canvas, "a")
          check(label._4 <= a._2, s"the label ${fmt(label)} left the top band")
          same(canvas.state.layout.now().point("w"), Some(LayoutPoint(60, 54)), "a pinned node moved")
          same(canvas.state.layout.now().point("v"), Some(LayoutPoint(60, -54)), "a pinned node moved")
          val notes = infos.filter(m => m.contains("cluster_g") || m.contains("Group"))
          check(notes.size == 1, s"the view did not show one message about the band: $infos")
          check(notes.head.contains("w") && notes.head.contains("Group"), s"the message does not name the node and the group: ${notes.head}")
          // The next drawing with the same node and group shows no new message.
          pinned(canvas, NodeId("far"), places + ("far" -> LayoutPoint(450, 0)))
        .map: _ =>
          stop()
          val notes = infos.filter(m => m.contains("cluster_g") || m.contains("Group"))
          check(notes.size == 1, s"the message showed again on a new drawing: $infos")

  // ------------------------------------------------------------ E7: an arrow to a group box (lhead, ltail)

  /** The group of the drawn arrow with the title `title` (for example `x->a`). */
  private def edgeTitled(canvas: TestCanvas, title: String): dom.Element =
    val edge = canvas.box.querySelectorAll("g.edge").toSeq.collect { case e: dom.Element => e }
      .find(e => Option(e.querySelector("title")).exists(_.textContent == title))
    check(edge.isDefined, s"precondition: the drawing has no arrow $title")
    edge.get

  private val compound =
    """digraph G {
      |  compound=true
      |  subgraph cluster_a { label="A"; a; b }
      |  x -> a [lhead=cluster_a]
      |  b -> y [ltail=cluster_a]
      |  x -> b
      |}""".stripMargin

  test("E7: in a free layout, an arrow with lhead ends at the border of the group box, and one with ltail starts there"):
    withCanvas(compound, NodeId("a")): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      val places = Map(
        "a" -> LayoutPoint(0, 0),
        "b" -> LayoutPoint(0, -90),
        "x" -> LayoutPoint(-250, 0),
        "y" -> LayoutPoint(250, -90)
      )
      pinned(canvas, NodeId("y"), places).map: _ =>
        val frame = clusterFrame(canvas)
        // x -> a goes to the right: the tip of its arrowhead is its point at the right.
        val head = edgeTitled(canvas, "x->a").querySelector("polygon")
        check(head != null, "precondition: the arrow x->a has no arrowhead")
        val tip = boxOf(head)._3
        check(math.abs(tip - frame._1) <= 2, f"the arrowhead of x->a ends at $tip%.1f, and the group box starts at ${frame._1}%.1f")
        // b -> y goes to the right: its path starts at its point at the left.
        val path  = edgeTitled(canvas, "b->y").querySelector("path")
        val start = boxOf(path)._1
        check(math.abs(start - frame._3) <= 2, f"the arrow b->y starts at $start%.1f, and the group box ends at ${frame._3}%.1f")
        // An arrow with no lhead keeps its end at the node.
        val plain = boxOf(edgeTitled(canvas, "x->b").querySelector("polygon"))._3
        check(plain > frame._1 + 4, f"the arrow x->b with no lhead ends at the box ($plain%.1f, the box starts at ${frame._1}%.1f)")
