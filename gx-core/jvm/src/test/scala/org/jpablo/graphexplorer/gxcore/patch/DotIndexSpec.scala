package org.jpablo.graphexplorer.gxcore.patch

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.dotlang.{CstParser, DotParser}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph, RSubgraph}
import org.jpablo.graphexplorer.gxcore.command.{DiagramText, SourceCommand}
import org.jpablo.graphexplorer.viewer.models.ArrowId
import org.scalacheck.rng.Seed
import org.scalacheck.{Gen, Prop}

/** [[DotIndex]] repeats the rules of the resolver (`AttrResolver`) on the concrete syntax tree. The two must give the
  * same edges and the same subgraphs for each text. If they do not agree, an edit can change the wrong statement.
  *
  * The texts are random, with few nodes. Thus many statements have the same two ends, and one edge can have many
  * statements.
  */
class DotIndexSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters =
    super.scalaCheckTestParameters.withMinSuccessfulTests(1000).withWorkers(1)

  private def resolve(text: String): RGraph =
    AttrResolver.resolve(DotParser.parse(text).fold(e => fail(s"$e\n$text"), identity))

  private def index(text: String): DotIndex =
    DotIndex(CstParser.parse(text).fold(e => fail(s"$e\n$text"), identity))

  private def preorder(g: RGraph): Vector[RSubgraph] =
    def walk(s: RSubgraph): Vector[RSubgraph] = s +: s.children.flatMap(walk)
    g.subgraphs.flatMap(walk)

  // ------------------------------------------------------------- texts

  private val node = Gen.oneOf("a", "b", "c")
  private val port = Gen.oneOf("n", "s", "e", "w")

  /** An attribute list. With `keys`, it can have a `key`, the name of an edge. */
  private def attrs(keys: Boolean): Gen[String] =
    val attr = Gen.frequency(
      1 -> Gen.oneOf("red", "blue").map(v => s"color=$v"),
      1 -> Gen.oneOf("x", "y").map(v => s"label=$v"),
      1 -> port.map(v => s"tailport=$v"),
      1 -> port.map(v => s"headport=$v"),
      (if keys then 2 else 0) -> Gen.oneOf("k", "m").map(v => s"key=$v")
    )
    Gen.choose(1, 2).flatMap(Gen.listOfN(_, attr)).map(_.mkString(" [", ", ", "]"))

  private def stmts(op: String, depth: Int, keys: Boolean): Gen[String] =
    def block: Gen[String] =
      for
        name <- Gen.oneOf("", "subgraph s ", "subgraph t ", "subgraph cluster_u ")
        body <- stmts(op, depth - 1, keys)
      yield s"$name{ $body }"
    val ref = Gen.frequency(3 -> node, 1 -> Gen.zip(node, port).map((n, p) => s"$n:$p"))
    val end =
      if depth == 0 then ref
      else Gen.frequency(8 -> ref, 1 -> block, 1 -> Gen.listOfN(2, ref).map(_.mkString(", ")))
    val edge =
      for
        n    <- Gen.frequency(4 -> 2, 1 -> 3, 1 -> 4)
        ends <- Gen.listOfN(n, end)
        list <- Gen.frequency(2 -> Gen.const(""), 1 -> attrs(keys))
      yield ends.mkString(s" $op ") + list
    val stmt =
      if depth == 0 then Gen.frequency(5 -> edge, 1 -> attrs(keys).map("edge" + _))
      else Gen.frequency(8 -> edge, 1 -> attrs(keys).map("edge" + _), 2 -> block)
    Gen.choose(1, 5).flatMap(Gen.listOfN(_, stmt)).map(_.mkString("; "))

  private def texts(strict: Gen[Boolean], keys: Boolean): Gen[String] =
    for
      s        <- strict
      directed <- Gen.oneOf(true, false)
      body     <- stmts(if directed then "->" else "--", depth = 2, keys)
    yield s"${if s then "strict " else ""}${if directed then "digraph" else "graph"} { $body }"

  // -------------------------------------------------------- agreement

  /** The values of the `edge [...]` statements that reach `e` (ADR 0007). */
  private def defaultsOf(g: RGraph, e: REdge): Map[String, String] =
    e.defaults.foldLeft(Map.empty[String, String])((base, i) => base ++ g.defaults(i).attrs.toMap)

  property("the index has the edges, the numbers, the edge defaults and the subgraphs of the resolver"):
    Prop.forAllNoShrink(texts(Gen.oneOf(true, false), keys = true)): text =>
      val (g, ix) = (resolve(text), index(text))
      val nodeIdx = g.nodes.map(_.id).zipWithIndex.toMap
      val byGvid  = g.edges.indices.sortBy(i => (nodeIdx(g.edges(i).tail), nodeIdx(g.edges(i).head), i))
      Prop.all(
        Prop(ix.edges.map(e => (e.tail, e.head)) == g.edges.map(e => (e.tail, e.head))) :| "the edges",
        Prop(ix.edgeOfGvid == byGvid.zipWithIndex.map((i, gvid) => gvid -> i).toMap) :| "the numbers of the edges",
        Prop(ix.edges.map(_.defaults) == g.edges.map(defaultsOf(g, _))) :| "the values of the edge [...] statements",
        Prop(ix.subgraphs.map(_.name) == preorder(g).map(_.id)) :| "the names of the subgraphs"
      ) :| text

  property("a strict graph with no keys has at most one edge between the same two nodes"):
    Prop.forAllNoShrink(texts(Gen.const(true), keys = false)): text =>
      val g    = resolve(text)
      val ends = g.edges.map(e => if g.directed then Vector(e.tail, e.head) else Vector(e.tail, e.head).sorted)
      Prop(ends.distinct == ends) :| text

  // ------------------------------------------------------------- edits

  private val edits: Gen[(String, ArrowId, SourceCommand)] =
    for
      text  <- texts(Gen.oneOf(true, false), keys = true).suchThat(t => resolve(t).edges.nonEmpty)
      arrow <- Gen.oneOf(DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity).arrows.values.toVector.sortBy(_.seq))
      set   <- Gen.oneOf("color" -> "green", "label" -> "new", "tailport" -> "nw", "headport" -> "se")
      gone  <- Gen.frequency(2 -> false, 1 -> true)
    yield
      val command =
        if gone then SourceCommand.RemoveAttribute(Set(arrow.id), set._1)
        else SourceCommand.SetAttribute(Set(arrow.id), set._1, set._2)
      (text, arrow.id, command)

  private def values(e: REdge): Map[String, String] =
    (e.attrs.toMap -- Set("tailport", "headport") ++
      e.tailPortStr.map("tailport" -> _) ++ e.headPortStr.map("headport" -> _)).filter((_, v) => v.nonEmpty)

  // A loop and not a property: the test also counts the patches. A planner that always falls back must not pass.
  test("a patch changes only the named value of the named arrow"):
    var patches = 0
    for seed <- 1 to 1500; (text, id, command) <- edits(Gen.Parameters.default, Seed(seed.toLong)) do
      val before = DiagramText.parse(text).fold(e => fail(e), identity)
      DotPatches.planCommands(text, before, Seq(command), DiagramText.parse).foreach: planned =>
        patches += 1
        val target = index(text).edgeOfGvid(before.arrows(id).seq)
        // A removal gives the value of the `edge [...]` statements that reach the arrow.
        val base = index(text).edges(target).defaults.filter((_, v) => v.nonEmpty)
        val (key, want) = command match
          case SourceCommand.SetAttribute(_, k, v) => (k, Some(v))
          case SourceCommand.RemoveAttribute(_, k) => (k, base.get(k))
          case other                               => fail(s"not an edit of a value: $other")
        val expected = resolve(text).edges.zipWithIndex.map: (e, i) =>
          (e.tail, e.head, if i == target then values(e) - key ++ want.map(key -> _) else values(e))
        assertEquals(
          resolve(planned.text).edges.map(e => (e.tail, e.head, values(e))),
          expected,
          s"seed $seed, $command\n$text\n${planned.text}"
        )
    assert(patches > 700, s"only $patches patches")
