package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId}

/** An arrow name with a port (editable ports, the gx part).
  *
  * An end of an arrow name can give a port after the node: `r:f0..x`, `r:f1:s..y`, `a..b:s`. The port has the same
  * form as in DOT: a cell, a compass point, or a cell and a compass point. It matches the port that Graphviz draws,
  * thus a `tailport` or `headport` attribute counts, and the attribute wins over the port in the arrow statement.
  *
  *   - A cell matches each arrow end at that cell, with any compass point.
  *   - A compass point matches only that compass point.
  *   - An end with no port matches each arrow end, as before.
  *
  * The name that gx prints for an arrow: when several arrows go between the same nodes and the ports tell them apart,
  * the name gives the ports (`r:f0..x`, `r:f1..x`), not `#1` and `#2`. In all other cases the name stays as before. For
  * each arrow, a resolve of its name gives back that arrow.
  */
class ElementNamesPortSpec extends FunSuite:

  private def names(text: String): ElementNames =
    DiagramText.parseNamed(text).fold(e => fail(e), _.names)

  private def ok(n: ElementNames, name: String): Vector[ElementId] =
    n.resolve(name).fold(e => fail(s"'$name' should resolve, but: $e"), identity)

  private def refused(n: ElementNames, name: String): String =
    n.resolve(name).fold(identity, ids => fail(s"'$name' should be refused, but it gave $ids"))

  private val ported = names(
    """digraph G {
      |  r [shape=record label="<f0> A|<f1> B"]
      |  r:f0 -> x
      |  r:f1 -> x
      |  r -> y [tailport="f1:s"]
      |  a -> b:s
      |  a -> b:n
      |  c -> d:e
      |}
      |""".stripMargin
  )

  private def arrowTo(n: ElementNames, name: String): ArrowId =
    ok(n, name) match
      case Vector(a: ArrowId) => a
      case other              => fail(s"'$name' gave $other, not one arrow")

  test("src:cell..dst names the arrow from that cell"):
    assertEquals(ok(ported, "r:f0..x"), Vector(ArrowId("r:f0->x/0")))
    assertEquals(ok(ported, "r:f1..x"), Vector(ArrowId("r:f1->x/1")))

  test("src..dst still names each arrow, with any port"):
    assertEquals(ok(ported, "r..x").size, 2)

  test("the port of a tailport attribute counts"):
    assertEquals(ok(ported, "r:f1..y").size, 1)
    assertEquals(ok(ported, "r:f1:s..y").size, 1)

  test("a tailport attribute wins over the port in the arrow statement"):
    val n = names("""digraph G { r [shape=record label="<f0> A|<f1> B"]; r:f0 -> y [tailport="f1:s"] }""")
    assertEquals(ok(n, "r:f1:s..y").size, 1)
    val why = refused(n, "r:f0..y")
    assert(why.contains("no arrow"), why)

  // The id of an arrow has its structural ports. A load gives the drawn port as the structural port, thus the id does
  // not depend on the place of the port in the text, and a print and a load keep it.
  test("the id of an arrow has the port of the attribute, as in a text with only that port"):
    def graph(text: String) = DiagramText.parse(text).fold(e => fail(e), identity)
    val both = graph("digraph { c:s -> d:w [tailport=n, headport=e] }")
    assertEquals(both.arrows.keySet, Set(ArrowId("c:n->d:e/0")))
    assertEquals(both.arrows.keySet, graph("digraph { c:n -> d:e }").arrows.keySet)
    assertEquals(graph(DiagramText.render(both)).arrows.keySet, both.arrows.keySet)

  test("a strict graph has one arrow for each pair of nodes, and the last port counts"):
    val n = names("strict digraph { a:s -> b; a -> b [tailport=n] }")
    assertEquals(ok(n, "a..b"), Vector(ArrowId("a:n->b/0")))
    val why = refused(n, "a:s..b")
    assert(why.contains("no arrow"), why)

  test("a cell matches each compass point of that cell, and a compass point matches only itself"):
    val why = refused(ported, "r:f1:n..y")
    assert(why.contains("no arrow"), why)
    assert(why.contains("f1:n"), why)

  test("dst:compass names the arrow that ends at that side"):
    val s = arrowTo(ported, "a..b:s")
    val n = arrowTo(ported, "a..b:n")
    assertNotEquals(s, n)

  test("a port that no arrow end has is an error that lists the ports of the arrows"):
    val why = refused(ported, "a..b:w")
    assert(why.contains("no arrow"), why)
    assert(why.contains("a..b:s") && why.contains("a..b:n"), why)

  test("#n counts among the arrows that the ports match"):
    assertEquals(ok(ported, "r:f0..x#1"), Vector(ArrowId("r:f0->x/0")))
    assert(refused(ported, "r:f0..x#2").contains("#2"))

  test("a port on a node that does not exist is not a port reading"):
    val why = refused(ported, "q:f0..x")
    assert(why.contains("q"), why)

  test("a node id that holds a colon still names its arrows"):
    val n = names("""digraph G { "a:b" -> c }""")
    assertEquals(ok(n, "a:b..c").size, 1)

  test("two arrows between the same nodes with different ports get the port names, not #1 and #2"):
    val printed = ported.arrows.map(_._2)
    assert(printed.contains("r:f0..x"), printed.toString)
    assert(printed.contains("r:f1..x"), printed.toString)
    assert(printed.contains("a..b:s") && printed.contains("a..b:n"), printed.toString)
    assert(!printed.exists(_.startsWith("r..x#")), printed.toString)

  test("a single arrow between two nodes keeps the short name, also when it has a port"):
    val printed = ported.arrows.map(_._2)
    assert(printed.contains("r..y"), printed.toString)
    assert(printed.contains("c..d"), printed.toString)

  test("two arrows with the same port keep #1 and #2"):
    val n       = names("digraph G { r [shape=record label=\"<f0> A\"]; r:f0 -> x; r:f0 -> x }")
    val printed = n.arrows.map(_._2)
    assertEquals(printed, Vector("r..x#1", "r..x#2"))

  test("each printed arrow name gives back that arrow"):
    ported.arrows.foreach: (id, name) =>
      assertEquals(ok(ported, name), Vector(id), name)

  test("in an undirected graph, the port stays with its node when the order of the nodes changes"):
    val n = names("graph G { r [shape=record label=\"<f0> A|<f1> B\"]; r:f0 -- x; r:f1 -- x }")
    assertEquals(ok(n, "r:f0..x"), ok(n, "x..r:f0"))
    assertEquals(ok(n, "r:f0..x").size, 1)
