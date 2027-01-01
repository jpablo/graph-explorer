package org.jpablo.graphexplorer.graphviz

import munit.{Assertions, FunSuite}
import org.jpablo.graphexplorer.graphviz.layout.{NetworkSimplex, NSBalance}
import org.jpablo.graphexplorer.graphviz.layout.NetworkSimplex.NSEdge

/** Law: the depth of the call stack of a layout does not depend on the number of nodes.
  *
  * The app lays out in a Web Worker. In the desktop app (WebKit), the stack of a worker is about 12 times smaller than
  * the stack of the page. A function that called itself for each node of a path failed there with
  * `RangeError: Maximum call stack size exceeded`: with 600 nodes in one rank, and with a chain of 400 arrows.
  *
  * Each test runs in a thread with a small stack, and its graph has a path with thousands of nodes. Thus one call for
  * each node of the path does not fit.
  */
class SmallStackSpec extends FunSuite:
  import SmallStackSpec.*

  /** Solve the graph and the turned graph. Each difference `to - from` of two ranks must be as in `expected`. */
  private def checkRanks(nodes: Vector[String], edges: Vector[NSEdge], balance: NSBalance)(
      expected: Seq[((String, String), Int)]
  )(using munit.Location): Unit =
    for (name, es, sign) <- Seq(("the graph", edges, 1), ("the turned graph", turned(edges), -1)) do
      val r = onSmallStack(NetworkSimplex.solve(nodes, es, balance))
      expected.foreach { case ((from, to), d) => assertEquals(r(to) - r(from), sign * d, s"$name: $from → $to") }

  // ── the kernel: NetworkSimplex ─────────────────────────────────────────

  test("the ranks of a long chain"):
    checkRanks(ids("a", Long), chain("a", Long), NSBalance.None)(Seq(("a0", s"a${Long - 1}") -> (Long - 1)))

  test("the balance from top to bottom of a long chain"):
    checkRanks(ids("a", Long), chain("a", Long), NSBalance.TopBottom)(Seq(("a0", s"a${Long - 1}") -> (Long - 1)))

  // The shorter chain is a tight tree of its own. The solver looks in all of it for the best edge to the other tree,
  // and then it moves all of it.
  test("a long tight tree that moves to a different tree"):
    val (a, b) = (s"a${Long - 1}", s"b${Long / 2 - 1}")
    val nodes  = ids("a", Long) ++ ids("b", Long / 2)
    val edges  = chain("a", Long) ++ chain("b", Long / 2) :+ NSEdge(b, a, 1, 1)
    checkRanks(nodes, edges, NSBalance.None)(Seq(("a0", a) -> (Long - 1), ("b0", b) -> (Long / 2 - 1), (b, a) -> 1))

  // The chain can move between `s` and `t`: the space is 100 ranks, and the two edges to the chain have no weight.
  // The balance moves the full chain to the middle of the space.
  test("the balance from left to right moves a long chain"):
    val last  = s"a${Long - 1}"
    val nodes = "s" +: ids("a", Long) :+ "t"
    val edges = (NSEdge("s", "a0", 1, 0) +: chain("a", Long)) ++
      Vector(NSEdge(last, "t", 1, 0), NSEdge("s", "t", Long + 1 + 100, 1))
    checkRanks(nodes, edges, NSBalance.LeftRight)(Seq(("s", "a0") -> 51, (last, "t") -> 51))

  // ── the full layout ────────────────────────────────────────────────────

  for (name, count, dot) <- diagrams do
    test(s"the layout of $name"):
      val r = onSmallStack(Graphviz.renderFormats(dot, Seq("svg", "json0")))
      assertEquals(r.errors, Vector.empty[Graphviz.RenderError])
      assertEquals("""class="node"""".r.findAllIn(r.output("svg")).size, count)

end SmallStackSpec

object SmallStackSpec:

  private val StackBytes = 256L * 1024

  /** The result of `body` in a thread with a small stack. An error of `body`, also a stack overflow, fails the test. */
  def onSmallStack[A](body: => A)(using munit.Location): A =
    var result: Either[Throwable, A] = Left(IllegalStateException("the thread gave no result"))
    val run: Runnable = () =>
      result =
        try Right(body)
        catch case e: Throwable => Left(e)
    val thread = Thread(null, run, "small-stack", StackBytes)
    thread.start()
    thread.join()
    result match
      case Right(a)                    => a
      case Left(e: StackOverflowError) => Assertions.fail(s"stack overflow in ${e.getStackTrace.take(3).mkString(", ")}")
      case Left(e)                     => throw e

  /** The number of nodes of a chain for the kernel. */
  private val Long = 20000

  /** The number of nodes of a full layout. */
  private val Many = 3000

  /** The edges of the chain `p0 → p1 → … → p(n-1)`. */
  private def chain(p: String, n: Int): Vector[NSEdge] =
    Vector.tabulate(n - 1)(i => NSEdge(s"$p$i", s"$p${i + 1}", 1, 1))

  private def ids(p: String, n: Int): Vector[String] = Vector.tabulate(n)(i => s"$p$i")

  /** The same graph with each edge turned around. A walk of the tree then uses the in-edges in place of the out-edges. */
  private def turned(edges: Vector[NSEdge]): Vector[NSEdge] =
    edges.map(e => NSEdge(e.head, e.tail, e.minlen, e.weight))

  private def nodes(n: Int): String  = (0 until n).map(i => s"n$i;").mkString
  private def arrows(n: Int): String = (0 until n - 1).map(i => s"n$i->n${i + 1};").mkString

  /** Groups of ten nodes, with no arrows: the diagram of the bug report with `groups = 60`. */
  private def groupsOnly(groups: Int): String =
    def group(g: Int) =
      s"""subgraph cluster_$g { label="Type $g"; ${(0 until 10).map(k => s"""n${g * 10 + k} [label="method $k"];""").mkString(" ")} }"""
    s"digraph G { rankdir=LR; ${(0 until groups).map(group).mkString("\n")} }"

  /** Each diagram has a long path in a different part of the layout: the name, the number of nodes, and the DOT text. */
  private val diagrams: Vector[(String, Int, String)] = Vector(
    ("nodes in one rank", Many, s"digraph { rankdir=LR; ${nodes(Many)} }"),
    ("groups with no arrows", 1000, groupsOnly(100)),
    ("a chain of arrows", Many, s"digraph { ${arrows(Many)} }"),
    ("a chain of arrows in a group", Many, s"digraph { subgraph cluster_x { ${arrows(Many)} } }"),
    ("a cycle", Many, s"digraph { ${arrows(Many)} n${Many - 1}->n0 }"),
    ("a chain of arrows in one rank", Many, s"digraph { { rank=same; ${arrows(Many)} } }"),
    ("a chain of arrows in one rank of a group", Many, s"digraph { subgraph cluster_x { { rank=same; ${arrows(Many)} } } }"),
    ("an arrow over many ranks", Many, s"digraph { ${arrows(Many)} n0->n${Many - 1} }"),
    ("a chain of curved arrows", 1000, s"digraph { splines=curved; ${arrows(1000)} }"),
    ("a chain of orthogonal arrows", 1000, s"digraph { splines=ortho; ${arrows(1000)} n0->n999 }")
  )
