package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RDefault, RGraph, RSubgraph}

/** The default statements of a text, and the statements that reach each element (ADR 0007, rules G1 to G5).
  *
  * Each expected value of an attribute is the value that `dot -Tcanon` of Graphviz 14.1.5 gives to the element.
  */
class DefaultStatementsSpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  /** The statements `ids` as text, in order: the target, the subgraph of the statement, and the values. */
  private def show(g: RGraph, ids: Vector[Int]): String =
    def names(s: RSubgraph): Vector[(Int, String)] =
      (s.seq -> s.id) +: s.children.flatMap(names)
    val scopes = g.subgraphs.flatMap(names).toMap + (RDefault.RootScope -> "root")
    ids.map(g.defaults(_)).map: d =>
      val values = d.attrs.toMap.toVector.sorted.map((k, v) => s"$k=$v").mkString(",")
      s"${scopes(d.scope)}:$values"
    .mkString(" ")

  private def ofNode(g: RGraph, id: String): String = show(g, g.nodes.find(_.id == id).get.defaults)
  private def ofEdge(g: RGraph, tail: String, head: String): String =
    show(g, g.edges.find(e => e.tail == tail && e.head == head).get.defaults)

  private def value(g: RGraph, id: String, key: String): Option[String] = g.nodes.find(_.id == id).get.attrs.get(key)

  test("G1: a default statement reaches only the elements after it"):
    val g = resolve("digraph { a; node [color=red]; b; node [color=blue, shape=box]; c }")
    assertEquals(Vector("a", "b", "c").map(ofNode(g, _)), Vector("", "root:color=red", "root:color=red root:color=blue,shape=box"))
    assertEquals(Vector("a", "b", "c").map(value(g, _, "color")), Vector(None, Some("red"), Some("blue")))

  test("G2: a node gets the statements of its first mention, also when the mention is an end of an edge"):
    val g = resolve("digraph { node [color=red]; a -> b; subgraph s { node [color=blue]; a; b [shape=box]; c } }")
    assertEquals(Vector("a", "b", "c").map(ofNode(g, _)), Vector("root:color=red", "root:color=red", "root:color=red s:color=blue"))
    assertEquals(Vector("a", "b", "c").map(value(g, _, "color")), Vector(Some("red"), Some("red"), Some("blue")))

  test("G3: an edge gets the edge statements at its place, and not the node statements"):
    val g = resolve("digraph { a -> b; edge [color=red]; node [shape=box]; b -> c; subgraph s { edge [style=dashed]; a -> c } }")
    assertEquals(ofEdge(g, "a", "b"), "")
    assertEquals(ofEdge(g, "b", "c"), "root:color=red")
    assertEquals(ofEdge(g, "a", "c"), "root:color=red s:style=dashed")
    assertEquals(ofNode(g, "c"), "root:shape=box")

  test("G3: an edge with a subgraph end gets the statements of the outer scope"):
    val g = resolve("digraph { edge [color=red]; a -> subgraph s { edge [color=blue]; node [shape=box]; b -> c } }")
    assertEquals(ofEdge(g, "a", "b"), "root:color=red")
    assertEquals(ofEdge(g, "b", "c"), "root:color=red s:color=blue")
    assertEquals(ofNode(g, "b"), "s:shape=box")

  test("G4: the statement of a subgraph wins, also when a statement of the parent comes later in the text"):
    val g = resolve(
      "digraph { node [color=red]; subgraph s { node [color=blue]; a } node [color=green]; subgraph s { b } subgraph t { c } }"
    )
    // The order of the text is red, blue, green. For `b`, the order of the scopes is red, green, blue.
    assertEquals(ofNode(g, "a"), "root:color=red s:color=blue")
    assertEquals(ofNode(g, "b"), "root:color=red root:color=green s:color=blue")
    assertEquals(ofNode(g, "c"), "root:color=red root:color=green")
    assertEquals(Vector("a", "b", "c").map(value(g, _, "color")), Vector(Some("blue"), Some("blue"), Some("green")))

  test("G5: a second body of a subgraph keeps the statements of the first body"):
    val g = resolve("digraph { subgraph s { node [color=red]; edge [style=bold]; a } subgraph s { b; b -> c } subgraph t { node [color=blue]; d } }")
    assertEquals(ofNode(g, "b"), "s:color=red")
    assertEquals(ofEdge(g, "b", "c"), "s:style=bold")
    assertEquals(ofNode(g, "d"), "t:color=blue")

  test("an empty value of a statement stays, because it stops an earlier value"):
    val g = resolve("digraph { node [color=red]; node [color=\"\"]; a }")
    assertEquals(ofNode(g, "a"), "root:color=red root:color=")
    assertEquals(value(g, "a", "color"), Some(""))

  test("graph [...] and a statement of the graph are not default statements"):
    val g = resolve("digraph { graph [color=red]; bgcolor=blue; subgraph s { style=filled; a } }")
    assertEquals(g.defaults, Vector.empty)

  // ── the structure JSON ──────────────────────────────────────────────────

  private def structure(dot: String): ujson.Value =
    ujson.read(Graphviz.structureJson(dot).fold(fail(_), identity))

  private def reachByName(json: ujson.Value): Map[String, Option[Vector[Int]]] =
    json("objects").arr.map(o => o("name").str -> o.obj.get("_reach").map(_.arr.map(_.num.toInt).toVector)).toMap

  test("the structure JSON gives each statement and the statements that reach each element"):
    val json = structure(
      """digraph {
        |  a
        |  node [color=red, label=<x>, fontname=""]
        |  subgraph cluster_s { edge [color="k\"q"]; b -> c }
        |}""".stripMargin)
    val clusterGvid = json("objects").arr.find(_("name").str == "cluster_s").get("_gvid").num.toInt
    assertEquals(
      json("_defaults"),
      ujson.Arr(
        ujson.Obj(
          "target"      -> "Node",
          "beforeGroup" -> clusterGvid,
          "beforeNode"  -> clusterGvid.+(2),
          "values"      -> ujson.Obj("color" -> "red", "fontname" -> "", "label" -> "x"),
          "_html"       -> ujson.Arr("label")
        ),
        ujson.Obj(
          "target"      -> "Edge",
          "scope"       -> clusterGvid,
          "beforeGroup" -> 0,
          "beforeNode"  -> 0,
          "values"      -> ujson.Obj("color" -> "k\"q")
        )
      )
    )
    assertEquals(reachByName(json), Map("a" -> None, "b" -> Some(Vector(0)), "c" -> Some(Vector(0)), "cluster_s" -> None))
    assertEquals(json("edges")(0)("_reach"), ujson.Arr(1))
    assertEquals(structure("digraph { a }")("_defaults"), ujson.Arr(), "the root always has the array")

  test("the structure JSON gives the place of each statement: the next group of its scope and the next new node"):
    val json  = structure(
      """digraph {
        |  node [color=red]; a; edge [color=blue]; subgraph s { b; node [color=gray]; subgraph t { c } node [color=tan] }
        |  node [color=green]; subgraph u { a; node [color=pink]; d } node [color=black]
        |}""".stripMargin)
    val names = json("objects").arr.map(o => o("_gvid").num.toInt -> o("name").str).toMap
    def place(field: String)(statement: ujson.Value): String =
      val isTop = Vector("beforeGroup", "beforeNode").forall(f => statement.obj.get(f).exists(_.num == 0))
      if isTop then "top" else statement.obj.get(field).fold("end")(n => names(n.num.toInt))
    assertEquals(
      json("_defaults").arr.toVector.map(s => (s("values")("color").str, place("beforeGroup")(s), place("beforeNode")(s))),
      Vector(
        ("red", "top", "top"),
        ("blue", "s", "b"),
        ("gray", "t", "c"),
        ("tan", "end", "d"),
        ("green", "u", "d"),
        ("pink", "end", "d"),
        ("black", "end", "end")
      )
    )

  test("the structure JSON does not give an attribute of the text that has the name of one of its own fields"):
    val json = structure(
      """digraph { _defaults=1; _html=2; node [_reach=x, color=red]; subgraph cluster_s { _own=y; a [_html=z] } a -> b [_reach=w] }"""
    )
    assertEquals(
      json("_defaults"),
      ujson.Arr(ujson.Obj("target" -> "Node", "beforeGroup" -> 0, "beforeNode" -> 0, "values" -> ujson.Obj("color" -> "red")))
    )
    assertEquals(json("_html"), ujson.Arr())
    assertEquals(reachByName(json), Map("a" -> Some(Vector(0)), "b" -> Some(Vector(0)), "cluster_s" -> None))
    assertEquals(json("edges")(0).obj.get("_reach"), None)

  test("dot_json and json0 have no statements"):
    val out = Graphviz.renderFormats("digraph { node [color=red]; edge [color=blue]; a -> b }", Seq("dot_json", "json0")).output
    for format <- List("dot_json", "json0"); field <- List("_defaults", "_reach") do
      assert(!out(format).contains(field), s"$format $field")
