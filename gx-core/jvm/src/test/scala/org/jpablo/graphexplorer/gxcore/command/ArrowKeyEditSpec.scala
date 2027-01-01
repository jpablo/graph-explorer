package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** The `key` of an arrow is its name: Graphviz reads two statements with the same ends and the same `key` as one arrow.
  * Thus an edit must not give the name of an arrow to a different arrow with the same ends.
  */
class ArrowKeyEditSpec extends FunSuite:
  import ArrowKeyEditSpec.*

  for (kind, text) <- List(
      "a string key"                -> """digraph { a -> b [key=x, color=red] }""",
      "an HTML-like key"            -> """digraph { a -> b [key=<x>, color=red] }""",
      "a key in an undirected graph" -> """graph { a -- b [key=x, color=red] }"""
    )
  do
    test(s"a copy of an arrow stays a different arrow after a load: $kind"):
      val g           = parse(text)
      val arrow       = g.arrows.values.head
      val (copied, _) = g.duplicateSelection(IdsByKind(arrows = Set(arrow.id)))
      val after       = reloaded(copied)
      assertEquals(ends(copied), Vector("a b", "a b"))
      assertEquals(ends(after), Vector("a b", "a b"), DiagramText.render(copied))
      assertEquals(after.arrows.values.map(value(_, "color")).toVector, Vector(Some("red"), Some("red")))
      // The original keeps its name.
      assertEquals(after.arrows.values.flatMap(value(_, "key")).toVector, Vector("x"))

  test("a copy of an arrow together with its nodes keeps its look"):
    val g           = parse("""digraph { a -> b [key=x, color=red] }""")
    val (copied, _) = g.duplicateSelection(IdsByKind(nodes = Set(NodeId("a"), NodeId("b"))))
    assertEquals(reloaded(copied).arrows.values.map(value(_, "color")).toVector, Vector(Some("red"), Some("red")))

  for
    (edit, text, change) <- joins
    (kind, key)          <- List("with no key" -> "", "with the same key" -> "key=x,", "with the same HTML-like key" -> "key=<x>,")
  do
    test(s"$edit that gives two arrows the same ends keeps both arrows, $kind"):
      val after  = change(parse(text(key)))
      val loaded = reloaded(after)
      def colors(g: ViewerGraph) = g.arrows.values.flatMap(value(_, "color")).toVector.sorted
      assertEquals(colors(after), Vector("blue", "red"), "the model")
      assertEquals(colors(loaded), Vector("blue", "red"), DiagramText.render(after))
      // One of the two arrows keeps the name.
      assertEquals(loaded.arrows.values.flatMap(value(_, "key")).size, if key.isEmpty then 0 else 1)

  test("a reverse of two arrows that change places keeps the key of both"):
    val g = parse("""digraph { a -> b [key=x, color=red]; b -> a [key=x, color=blue] }""")
    val r = reloaded(g.reverseArrows(ElementIds(g.arrows.keySet.toSet[ElementId])))
    assertEquals(
      r.arrows.values.map(x => (x.source.value, value(x, "color"), value(x, "key"))).toVector.sortBy(_._1),
      Vector(("a", Some("blue"), Some("x")), ("b", Some("red"), Some("x")))
    )

  test("the arrow that the edit does not change keeps the key"):
    val g = parse("""digraph { a -> c [key=x, color=red]; b -> c [key=x, color=blue] }""")
    val r = reloaded(g.moveArrowEndpoint(arrowFrom(g, "a").id, ArrowEndpointId.SourceId(NodeId("b")))._1)
    assertEquals(r.arrows.values.filter(value(_, "key").isDefined).map(value(_, "color")).toVector, Vector(Some("blue")))

  test("an arrow keeps its key when no other arrow with its ends has it"):
    val g = parse("""digraph { a -> b [key=x]; b -> a [key=y]; b -> a [key=<x>]; c -> b [key=x] }""")
    val r = reloaded(g.reverseArrows(ElementIds(Set[ElementId](arrowFrom(g, "a").id))))
    assertEquals(r.arrows.values.flatMap(value(_, "key")).toVector.sorted, Vector("x", "x", "x", "y"))

object ArrowKeyEditSpec:

  def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => throw AssertionError(s"$e\n$text"), identity)

  /** The graph that the load of the printed text gives. */
  def reloaded(graph: ViewerGraph): ViewerGraph = parse(DiagramText.render(graph))

  def value(arrow: Arrow, key: String): Option[String] =
    arrow.attributes.get(AttributeId(key)).map(_.toString).filter(_.nonEmpty)

  def ends(graph: ViewerGraph): Vector[String] =
    graph.arrows.values.map(a => s"${a.source.value} ${a.target.value}").toVector.sorted

  // Each of these edits gives the ends of the blue arrow to the red arrow. The two arrows then have the same ends.
  def arrowFrom(graph: ViewerGraph, source: String): Arrow = graph.arrows.values.find(_.source.value == source).get

  val joins: List[(String, String => String, ViewerGraph => ViewerGraph)] = List(
    ("a reverse", key => s"digraph { a -> b [$key color=red]; b -> a [$key color=blue] }",
      g => g.reverseArrows(ElementIds(Set[ElementId](arrowFrom(g, "a").id)))),
    ("a move of the tail", key => s"digraph { a -> c [$key color=red]; b -> c [$key color=blue] }",
      g => g.moveArrowEndpoint(arrowFrom(g, "a").id, ArrowEndpointId.SourceId(NodeId("b")))._1),
    ("a move of the tail in an undirected graph", key => s"graph { a -- c [$key color=red]; c -- b [$key color=blue] }",
      g => g.moveArrowEndpoint(arrowFrom(g, "a").id, ArrowEndpointId.SourceId(NodeId("b")))._1),
    ("a combine into a record", key => s"digraph { a -> c [$key color=red]; b -> c [$key color=blue] }",
      g => g.combineIntoRecord(Set(NodeId("a"), NodeId("b")))),
    ("a combine into a table", key => s"digraph { a -> c [$key color=red]; b -> c [$key color=blue] }",
      g => g.combineIntoTable(Vector(NodeId("a"), NodeId("b")), vertical = true)),
    ("a combine in an undirected graph", key => s"graph { a -- c [$key color=red]; c -- b [$key color=blue] }",
      g => g.combineIntoRecord(Set(NodeId("a"), NodeId("b"))))
  )
