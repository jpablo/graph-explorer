package org.jpablo.graphexplorer.gxcore.layout

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.DrawnArrow
import org.jpablo.graphexplorer.gxcore.layout.ArrowFans.{Box, FanArrow, FanNode, Flow, Obstacle}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.scalacheck.Prop.{forAll, propBoolean}
import org.scalacheck.{Gen, Prop}

/** The fans: the laws on generated drawings with ranks, and the rules on small drawings. */
class ArrowFansSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters =
    super.scalaCheckTestParameters.withMinSuccessfulTests(200).withWorkers(1)

  /** A drawing with ranks, from left to right. */
  private final case class Drawing(nodes: Vector[FanNode], arrows: Vector[FanArrow], obstacles: Vector[Obstacle] = Vector.empty):
    def spread: Vector[Option[Vector[Cubic]]] = ArrowFans.spread(nodes, arrows, obstacles, Flow.Right)

    /** The drawing with the new paths. */
    def after: Drawing =
      copy(arrows = arrows.zip(spread).map((a, path) => path.fold(a)(p => a.copy(lines = Vector(p)))))

    def crossings: Int = ArrowCrossings.crossings(arrows.map(a => DrawnArrow(a.source, a.target, a.lines))).size

    /** The names of the arrows that changed. */
    def changed: Set[String] =
      arrows.zip(spread).collect { case (a, Some(_)) => s"${a.source.value}-${a.target.value}" }.toSet

  // ------------------------------------------------------------ small drawings

  private def line(a: Vec, b: Vec): Cubic = Cubic(a, a + (b - a) * (1.0 / 3), a + (b - a) * (2.0 / 3), b)

  /** A node with the width 60 and the height 20, with its center at (`x`, `y`). */
  private def node(name: String, x: Double, y: Double): FanNode = FanNode(NodeId(name), Box(x - 30, y - 10, x + 30, y + 10))

  /** The node `a`, and three nodes of the next rank. */
  private val star = Vector(node("a", 0, 0), node("b", 200, -60), node("c", 200, 0), node("d", 200, 60))

  /** An arrow from the node `a` with the path through `points`. It ends 8 pt before its node. */
  private def from(target: String, points: (Double, Double)*): FanArrow =
    val ps = points.toVector.map(Vec(_, _))
    FanArrow(NodeId("a"), NodeId(target), Vector(ps.zip(ps.tail).map(line(_, _))), head = Some(ps.last + Vec(8, 0)))

  /** The arrow to `b` first goes down, and then it crosses the two other arrows. */
  private val tangled = Drawing(
    star,
    Vector(
      from("b", (30, 0), (70, 30), (140, -58), (162, -60)),
      from("c", (30, 0), (162, 0)),
      from("d", (30, 0), (70, -15), (140, 58), (162, 60))
    )
  )

  /** The same arrows, with steep arrowheads. */
  private val steep = tangled.copy(arrows =
    Vector(from("b", (30, 0), (70, 30), (162, -60)), from("c", (30, 0), (162, 0)), from("d", (30, 0), (70, -15), (162, 60)))
  )

  test("the arrows of a node that cross each other get paths with no crossing"):
    assertEquals(tangled.crossings, 3)
    assertEquals(tangled.after.crossings, 0)

  test("a steep arrowhead turns: its tip stays, and the curve comes to it along the ranks"):
    val tip   = Vec(170, 60)
    val base  = Vec(165, 53.755)
    val slant = from("d", (30, 0), (70, -15), (165, 53.755)).copy(head = Some(tip))
    val path  = steep.copy(arrows = steep.arrows.init :+ slant).spread.last.get
    assertEqualsDouble(path.last.p1.x, tip.x - (tip - base).length, 0.001)
    assertEqualsDouble(path.last.p1.y, tip.y, 0.001)
    assertEqualsDouble(path.last.derivative(1).y, 0, 0.001)

  test("an arrowhead at a corner of its node does not turn"):
    val corner = from("d", (30, 0), (70, -15), (140, 40), (165, 45)).copy(head = Some(Vec(172, 50)))
    val path   = steep.copy(arrows = steep.arrows.init :+ corner).spread.last
    assert(path.forall(_.last.p1 == Vec(165, 45)), s"$path")

  test("a steep arrowhead does not push the curve of its arrow over the next curve"):
    assertEquals(steep.crossings, 3)
    assertEquals(steep.after.crossings, 0)

  test("the arrows of a node that do not cross each other keep their paths"):
    val clear = Drawing(star, Vector(from("b", (30, 0), (162, -60)), from("c", (30, 0), (162, 0)), from("d", (30, 0), (162, 60))))
    assertEquals(clear.changed, Set.empty)

  test("the arrows that come to one node get a fan too"):
    def mirror(v: Vec) = Vec(-v.x, v.y)
    val arrows = tangled.arrows.map: a =>
      val path = a.lines.head.reverse.map(c => Cubic(mirror(c.p1), mirror(c.c2), mirror(c.c1), mirror(c.p0)))
      FanArrow(a.target, a.source, Vector(path), tail = a.head.map(mirror))
    val nodes = tangled.nodes.map(n => FanNode(n.id, Box.of(mirror(Vec(n.box.x0, n.box.y0)), mirror(Vec(n.box.x1, n.box.y1)))))
    val drawing = Drawing(nodes, arrows)
    assertEquals(drawing.crossings, 3)
    assertEquals(drawing.after.crossings, 0)

  test("a long arrow goes between the nodes of the next rank, and it comes back to its old path"):
    val far  = node("far", 400, 30)
    val long = from("far", (30, 0), (60, 50), (170, 30), (362, 30))
    val old  = tangled.copy(nodes = star :+ far, arrows = tangled.arrows :+ long)
    val path = old.spread.last
    assertEquals(old.after.crossings, 0)
    assert(path.exists(p => p.last == long.lines.head.last || p.last.p1 == long.lines.head.last.p1), s"$path")
    assert(path.forall(p => MeasuredLine(p).y.max <= 50), "between c and d")

  test("two arrows with the same tail and the same head keep their paths"):
    val twice = tangled.copy(arrows = tangled.arrows ++ tangled.arrows.take(1))
    assertEquals(twice.changed, Set("a-c", "a-d"))

  test("a fan does not go through a text"):
    // The text is on each new way from `a` to `b`. The old path to `b` goes below it.
    val next = tangled.copy(obstacles = Vector(Obstacle(Box(60, -50, 95, -5)))).after
    assertEquals(next.arrows.head, tangled.arrows.head)

  test("a fan goes around a small text when one of its shapes can"):
    val text = Box(80, -45, 100, -15)
    val next = tangled.copy(obstacles = Vector(Obstacle(text))).after
    assertNotEquals(next.arrows.head, tangled.arrows.head)
    assertEquals(next.crossings, 0)

  test("a fan goes through a group only for an arrow from or to a node of the group"):
    val group = Box(60, -50, 95, -5)
    def head(members: String*) =
      tangled.copy(obstacles = Vector(Obstacle(group, members.map(NodeId(_)).toSet))).after.arrows.head
    assertEquals(head("c"), tangled.arrows.head)
    assertEquals(head("c", "b"), tangled.after.arrows.head)

  // ------------------------------------------------------------ the laws

  /** Drawings with 2 to 4 ranks. Each arrow goes from a node to a later rank. Its path has free control points, so the
    * arrows of a node often cross each other.
    */
  private lazy val drawings: Gen[Drawing] =
    val rank = Gen.choose(1, 5).flatMap(n => Gen.listOfN(n, Gen.zip(Gen.choose(20.0, 40.0), Gen.choose(25.0, 60.0))))
    for
      sizes <- Gen.choose(2, 4).flatMap(Gen.listOfN(_, rank))
      nodes = sizes.zipWithIndex.toVector.map: (row, r) =>
        val tops = row.scanLeft(-30.0 * row.size)((y, size) => y + 20 + size._2)
        row.zip(tops).zipWithIndex.toVector.map { case (((half, step), y), i) =>
          FanNode(NodeId(s"n$r-$i"), Box(150.0 * r - half, y, 150.0 * r + half, y + step - 10))
        }
      count  <- Gen.choose(0, 14)
      arrows <- Gen.listOfN(count, arrowOf(nodes))
      corners <- Gen.choose(0, 2).flatMap(Gen.listOfN(_, Gen.zip(Gen.choose(0.0, 400.0), Gen.choose(-100.0, 100.0))))
      members <- Gen.someOf(nodes.flatten.map(_.id))
    yield
      val boxes = corners.toVector.map((x, y) => Box(x, y, x + 30, y + 10))
      // The first obstacle is a group, and the second one is a text.
      Drawing(nodes.flatten, arrows.toVector, boxes.zipWithIndex.map((b, i) => Obstacle(b, if i == 0 then members.toSet else Set.empty)))

  private def arrowOf(ranks: Vector[Vector[FanNode]]): Gen[FanArrow] =
    for
      from   <- Gen.choose(0, ranks.size - 2)
      to     <- Gen.frequency(3 -> Gen.const(from + 1), 1 -> Gen.choose(from + 1, ranks.size - 1))
      source <- Gen.oneOf(ranks(from))
      target <- Gen.oneOf(ranks(to))
      shared <- Gen.oneOf(true, false)
      spot   <- Gen.choose(0.1, 0.9)
      heights <- Gen.listOfN(to - from - 1, Gen.choose(-120.0, 120.0))
      swings  <- Gen.listOfN(2 * (to - from), Gen.choose(-60.0, 60.0))
      tail    <- Gen.oneOf(true, false)
      head    <- Gen.oneOf(true, false)
      free    <- Gen.frequency(9 -> true, 1 -> false)
      two     <- Gen.frequency(9 -> false, 1 -> true)
    yield
      val (a, b) = (source.box, target.box)
      val start  = Vec(a.x1 + (if tail then 7 else 0), a.y0 + (a.y1 - a.y0) * (if shared then 0.5 else spot))
      val end    = Vec(b.x0 - (if head then 7 else 0), (b.y0 + b.y1) / 2)
      val stops  = (start +: heights.toVector.zipWithIndex.map((y, i) => Vec(150.0 * (from + 1 + i), y))) :+ end
      val path = stops.zip(stops.tail).zip(swings.grouped(2)).map { case ((p, q), s) =>
        val dx = (q.x - p.x) / 3
        Cubic(p, Vec(p.x + dx, p.y + s.head), Vec(q.x - dx, q.y + s(1)), q)
      }
      FanArrow(
        source.id,
        target.id,
        if two then Vector(path, path) else Vector(path),
        free,
        Option.when(tail)(start - Vec(7, 0)),
        Option.when(head)(end + Vec(7, 0))
      )

  private def near(a: Vec, b: Vec): Boolean = (a - b).length < 1e-6

  /** Each new path, with its arrow. */
  private def changes(d: Drawing): Vector[(FanArrow, Vector[Cubic], Vector[Cubic])] =
    d.arrows.zip(d.spread).collect { case (a, Some(path)) => (a, a.lines.head, path) }

  property("the number of crossings never grows"):
    forAll(drawings): d =>
      val (before, after) = (d.crossings, d.after.crossings)
      (after <= before) :| s"$before crossings before, $after after"

  property("a drawing with no crossing between two arrows of one node keeps each path"):
    forAll(drawings): d =>
      val together = ArrowCrossings.crossings(d.arrows.map(a => DrawnArrow(a.source, a.target, a.lines))).exists: c =>
        val (a, b) = (d.arrows(c.upper.arrow), d.arrows(c.lower.arrow))
        a.source == b.source || a.target == b.target
      together || d.spread.forall(_.isEmpty)

  property("an arrow that is not free, or that has two lines, keeps its path"):
    forAll(drawings): d =>
      changes(d).forall((a, _, _) => a.free && a.lines.size == 1)

  property("a new path is one line with the same ends, and each decoration stays at its tip"):
    forAll(drawings): d =>
      Prop.all(changes(d).map: (a, old, path) =>
        def same(u: Vec, v: Vec) = u.unit.zip(v.unit).exists((p, q) => (p - q).length < 1e-3)
        // The end of the path did not change, or it turned around the tip.
        def atTip(tip: Option[Vec], was: Vec, wasAlong: Vec, now: Vec, along: Vec, sign: Double) =
          (near(was, now) && (tip.isEmpty || same(wasAlong, along) || same((tip.get - now) * sign, along))) ||
            tip.exists(t => math.abs((t - now).length - (t - was).length) < 1e-6 && same((t - now) * sign, along))
        atTip(a.tail, old.head.p0, old.head.derivative(0), path.head.p0, path.head.derivative(0), -1) :| "the tail" &&
        atTip(a.head, old.last.p1, old.last.derivative(1), path.last.p1, path.last.derivative(1), 1) :| "the head" &&
        path.zip(path.tail).forall((p, q) => near(p.p1, q.p0)) :| "one line"
      *)

  property("a new path stays in the box of the old drawing"):
    forAll(drawings): d =>
      val points = d.arrows.flatMap(_.lines).map(MeasuredLine(_)).flatMap(l => l.x.zip(l.y).map(Vec(_, _))) ++
        (d.nodes.map(_.box) ++ d.obstacles.map(_.box)).flatMap(b => Vector(Vec(b.x0, b.y0), Vec(b.x1, b.y1)))
      Prop.all(changes(d).map: (a, _, path) =>
        val line = MeasuredLine(path)
        (line.x.min > points.map(_.x).min - 0.1 && line.x.max < points.map(_.x).max + 0.1 &&
          line.y.min > points.map(_.y).min - 0.1 && line.y.max < points.map(_.y).max + 0.1) :| s"${a.source} -> ${a.target}"
      *)

  property("a new path goes through no node and no obstacle that the old path did not go through"):
    forAll(drawings): d =>
      Prop.all(changes(d).map: (a, old, path) =>
        def hits(p: Vector[Cubic]) =
          val points = p.flatMap(s => (0 to 60).map(i => s.at(i / 60.0)))
          (d.nodes.map(n => Obstacle(n.box, Set(n.id))) ++ d.obstacles)
            .filterNot(o => o.members(a.source) || o.members(a.target))
            .map(_.box)
            // The test takes samples of the curve, so it allows a small cut of a corner.
            .filter(b => points.exists(q => b.x0 + 0.5 < q.x && q.x < b.x1 - 0.5 && b.y0 + 0.5 < q.y && q.y < b.y1 - 0.5))
            .toSet
        val more = hits(path) -- hits(old)
        // The old path can touch a corner that the samples do not show.
        more.forall(b => meets(old, b)) :| s"${a.source} ${a.target}: $more"
      *)

  private def meets(path: Vector[Cubic], b: Box): Boolean =
    path.flatMap(s => (0 to 600).map(i => s.at(i / 600.0))).exists(q => b.x0 <= q.x && q.x <= b.x1 && b.y0 <= q.y && q.y <= b.y1)

  property("a turned drawing gets the turned paths"):
    forAll(drawings): d =>
      val expected = d.spread
      def check(flow: Flow, turn: Vec => Vec) =
        def box(b: Box) = Box.of(turn(Vec(b.x0, b.y0)), turn(Vec(b.x1, b.y1)))
        def path(p: Vector[Cubic]) = p.map(c => Cubic(turn(c.p0), turn(c.c1), turn(c.c2), turn(c.p1)))
        val turned = ArrowFans.spread(
          d.nodes.map(n => n.copy(box = box(n.box))),
          d.arrows.map(a => a.copy(lines = a.lines.map(path), tail = a.tail.map(turn), head = a.head.map(turn))),
          d.obstacles.map(o => o.copy(box = box(o.box))),
          flow
        )
        turned.zip(expected).forall {
          case (Some(p), Some(q)) => p.size == q.size && p.zip(path(q)).forall((a, b) => near(a.p0, b.p0) && near(a.c1, b.c1) && near(a.c2, b.c2) && near(a.p1, b.p1))
          case (p, q)             => p.isEmpty && q.isEmpty
        } :| s"$flow"
      check(Flow.Left, v => Vec(-v.x, v.y)) && check(Flow.Down, v => Vec(v.y, v.x)) && check(Flow.Up, v => Vec(v.y, -v.x))

  property("many drawings get a fan"):
    // A guard for the generator: with no change, each law above is empty.
    Prop.exists(drawings)(d => d.crossings - d.after.crossings >= 2)

end ArrowFansSpec
