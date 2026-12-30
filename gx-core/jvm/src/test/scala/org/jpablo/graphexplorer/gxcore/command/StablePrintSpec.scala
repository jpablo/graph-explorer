package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, NodeId}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters.*

/** The printer gives the same text when it prints its own output again.
  *
  * `gx` writes a whole file with [[DiagramText.render]]. When a second write with no change gives a different text, each
  * write of a file makes a new difference in the version control of the user.
  *
  * The two laws, for a DOT text `t`, with `first = render(parse(t))`:
  *   - `render(parse(first)) == first`.
  *   - `parse(first)` has the nodes of `parse(t)` in the same order. Graphviz makes a node at its first mention, and the
  *     order of the nodes is an input of the layout. Thus a print that changes this order can change the drawing. It
  *     also changes the `_gvid` of each node, and then the next print writes the statements in another order.
  */
class StablePrintSpec extends ScalaCheckSuite:

  // One test reads each `.dot` file (more than 400 files). The limit is for a test that hangs.
  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private lazy val repoRoot =
    Iterator.iterate(Paths.get("").toAbsolutePath)(_.getParent).takeWhile(_ != null)
      .find(dir => Files.isRegularFile(dir.resolve("build.sbt")))
      .getOrElse(fail("repo root (build.sbt) not found"))

  private lazy val files: Vector[(String, String)] =
    Vector("graphviz/corpus", "viewer/src/main/resources/examples", "viewer/src/test/resources/examples").flatMap: dir =>
      Files.walk(repoRoot.resolve(dir)).iterator().asScala.toVector
        .filter(_.toString.endsWith(".dot"))
        .sorted
        .map(path => repoRoot.relativize(path).toString -> String(Files.readAllBytes(path), UTF_8))

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  private def nodeOrder(text: String): Vector[NodeId] = parse(text).elements.nodes.keys.toVector

  test("the second print of each file is equal to the first print"):
    assert(files.size > 400, s"only ${files.size} files found")
    val unstable = files.collect { case (name, text) if { val first = print(text); print(first) != first } => name }
    assertEquals(unstable, Vector.empty[String], s"${unstable.size} files")

  test("the print of each file keeps the order of the nodes"):
    val changed = files.collect { case (name, text) if nodeOrder(print(text)) != nodeOrder(text) => name }
    assertEquals(changed, Vector.empty[String], s"${changed.size} files")

  /** `print(source)`, after a check of the two laws. */
  private def checkedPrint(source: String)(using munit.Location): String =
    val first = print(source)
    assertEquals(nodeOrder(first), nodeOrder(source), s"the order of the nodes changed:\n$first")
    assertNoDiff(print(first), first)
    first

  // ------------------------------------------------- the order of the nodes

  test("a node before a cluster in the source stays before the cluster"):
    val first = checkedPrint("digraph G { a -> b; subgraph cluster_x { b; c } d }")
    assert(first.indexOf("\"a\"") < first.indexOf("subgraph"), first)
    assert(first.indexOf("\"d\"") > first.indexOf("subgraph"), first)

  test("a rank subgraph that names the nodes of other scopes does not change their order"):
    checkedPrint("digraph G { top -> a; top -> mid -> b; { rank=same; a; b } }")

  test("a node between two nodes of a cluster keeps its place, and each node keeps its cluster"):
    val source = "digraph G { a [color=red]; b; c; subgraph cluster_x { c; a } }"
    val first  = checkedPrint(source)
    assertEquals(parse(first).memberships, parse(source).memberships, first)

  test("a node of a cluster stays before a nested cluster"):
    val source = "digraph G { subgraph cluster_s { b; subgraph cluster_t { a -> c } d } }"
    val first  = checkedPrint(source)
    assertEquals(parse(first).memberships, parse(source).memberships, first)
    assertEquals("\"b\"".r.findAllIn(first).size, 1, s"one statement is sufficient for b:\n$first")

  // ------------------------------------------------- the order of the arrows

  test("the arrows of the root graph keep their order, also when there are more than four"):
    val targets = ('b' to 'k').map(_.toString)
    val first   = checkedPrint(s"digraph G { ${targets.map(t => s"a -> $t").mkString("; ")} }")
    assertEquals("-> \"(.)\"".r.findAllMatchIn(first).map(_.group(1)).toVector, targets.toVector, first)

  // ------------------------------------------------- charset

  /** For `charset=latin1`, Graphviz reads each byte of the text as one Latin-1 character. The structure JSON has the
    * decoded text. A print with the same `charset` thus made the next reader decode the text again, and each write
    * damaged each character that is not ASCII.
    */
  test("a file with charset=latin1 decodes one time only"):
    val source = "digraph G { charset=latin1; a [label=\"caf&eacute;\"]; b [label=\"é\"] }"
    val first  = checkedPrint(source)
    assert(first.contains("label=\"café\""), first)
    assert(first.contains("label=\"Ã©\""), s"Graphviz draws the two bytes of `é` as two characters:\n$first")

  test("a charset that is not Latin-1 stays in the text"):
    assert(checkedPrint("digraph G { charset=\"utf-8\"; a [label=\"é\"] }").contains("charset=\"utf-8\""))

  // ------------------------------------------------- style="solid"

  /** The structure JSON has no empty `style`. Thus a print of `style="solid"` as `style=""` went away at the next print.
    * The two texts give the same drawing, and `solid` also resets a default style.
    */
  test("a solid style of a node and of an arrow stays solid"):
    val first = checkedPrint("digraph G { a [style=solid]; a -> b [style=solid] }")
    assertEquals("style=\"solid\"".r.findAllIn(first).size, 2, first)
    assert(!first.contains("style=\"\""), first)

  test("a solid style under a filled default does not become filled"):
    val nodes  = parse(checkedPrint("digraph G { node [style=filled, fillcolor=red]; a; b [style=solid] }")).elements.nodes
    val filled = nodes.collect { case (id, node) if node.attributes.get(AttributeId("fillstyle")).exists(_.isTrue) => id }
    assertEquals(filled.toSet, Set(NodeId("a")))

  for style <- Vector("", "solid", "filled", "dashed", "invis", "rounded", "solid,filled", "solid,tapered", "tapered") do
    test(s"the print of the style '$style' is stable on a node and on an arrow"):
      checkedPrint(s"digraph G { a [style=\"$style\"]; a -> b [style=\"$style\"] }")

  test("a style with a token that has no part prints only that token"):
    val first = checkedPrint("digraph G { a -> b [style=\"solid,tapered\"] }")
    assert(first.contains("style=\"tapered\""), first)

  /** The first print gives `solid` to `b`, which has no style in the source. The reader compares the styles of `b` and
    * `c` to find the place of the style of `a`. Thus `solid` and no style must be equal there (see `ownGraphValues`).
    */
  test("the solid style that a print gives to a cluster does not move the style statement of its parent"):
    val _ = checkedPrint(
      "digraph G { subgraph cluster_a { subgraph cluster_b { b } style=invis; subgraph cluster_c { c } style=solid } style=invis }")

  // ------------------------------------------------- generated texts

  property("the two laws hold for each generated text, and a print keeps the groups and the arrows"):
    forAll(StablePrintSpec.genDot): source =>
      val first = checkedPrint(source)
      val (before, after) = (parse(source), parse(first))
      assertEquals(after.memberships, before.memberships, first)
      def pairs(g: ViewerGraph) = g.arrows.values.map(a => a.source.value -> a.target.value).toVector.sorted
      assertEquals(pairs(after), pairs(before), first)
end StablePrintSpec

private object StablePrintSpec:

  /** A DOT text with nested subgraphs, rank subgraphs, and nodes that more than one scope names.
    *
    * A text has clusters, or arrows in its rank subgraphs, and not both. The structure JSON gives the arrow of a rank
    * subgraph to a cluster that has both ends of the arrow, as `node_induce` of Graphviz does. The reader then takes the
    * cluster as the owner of the arrow, and the first print moves the arrow. The rank subgraph has no arrow after that,
    * so the second read does not give it its nodes. This fault is not a fault of the printer. The smallest text is
    * `digraph G { { rank=same; c; a -> b } subgraph cluster_x { a; b } }`.
    */
  val genDot: Gen[String] =
    val node = Gen.choose(0, 9).map(i => s"n$i")
    val edge = Gen.zip(node, node).map((a, b) => s"$a -> $b")
    def statements(depth: Int, clusters: Boolean, inRank: Boolean): Gen[List[String]] =
      val leaf = if inRank && clusters then node else Gen.frequency(3 -> node, 3 -> edge)
      val one  = if depth == 0 then leaf else Gen.frequency(5 -> leaf, 2 -> subgraph(depth - 1, clusters, inRank))
      Gen.choose(0, 6).flatMap(Gen.listOfN(_, one))
    def subgraph(depth: Int, clusters: Boolean, inRank: Boolean): Gen[String] =
      for
        header <- Gen.oneOf(if clusters then "SUB cluster_ID" else "SUB ID", "SUB ID", "")
        rank   <- Gen.oneOf("", "", "rank=same;")
        // A nested subgraph inherits `rank`.
        body   <- statements(depth, clusters, inRank || rank.nonEmpty)
      yield s"$header { $rank ${body.mkString("; ")} }"
    Gen.oneOf(true, false).flatMap(statements(3, _, inRank = false)).map: body =>
      // Each subgraph gets a name of its own.
      val ids  = Iterator.from(1)
      val text = "ID".r.replaceAllIn(body.mkString("; "), _ => s"s${ids.next()}").replace("SUB", "subgraph")
      s"digraph G { $text }"
end StablePrintSpec
