package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeNoDefaults

import scala.collection.immutable.VectorMap

/** An attribute of one end of an arrow is about the node at that end. Example: `taillabel` is the label near the tail
  * node. A reverse exchanges the nodes of the two ends, thus it also exchanges the keys of each pair. Each node then keeps
  * its values.
  *
  * The shapes of the ends (`arrowhead`, `arrowtail`, `dir`) are about the direction, thus a reverse keeps their keys. The
  * command "Reverse head/tail style" exchanges them. [[ArrowPortSpec]] has the tests of the ports.
  */
class ReverseArrowEndsSpec extends FunSuite:

  private val a = NodeId("a")
  private val b = NodeId("b")

  // Each edge attribute of Graphviz that is about the node at one end: the key for the tail, and the key for the head.
  private val pairs = List(
    "taillabel"   -> "headlabel",
    "ltail"       -> "lhead",
    "tailclip"    -> "headclip",
    "sametail"    -> "samehead",
    "tailURL"     -> "headURL",
    "tailhref"    -> "headhref",
    "tailtarget"  -> "headtarget",
    "tailtooltip" -> "headtooltip",
    "tail_lp"     -> "head_lp"
  )

  private def graphOf(arrows: Arrow*): ViewerGraph =
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(a -> nodeNoDefaults(a), b -> nodeNoDefaults(b)),
        arrows = VectorMap.from(arrows.map(ar => ar.id -> ar))
      ),
      nodeCounter = 2
    )

  private def attributes(values: (String, String)*): Attributes =
    Attributes.fromOrdered(values.map((k, v) => AttributeId(k) -> AttrValue(v)))

  /** The arrow `a -> b` with these attributes, after one reverse for each of `times`. */
  private def reversed(attrs: Attributes, times: Int = 1): Arrow =
    val after = (1 to times).foldLeft(graphOf(Arrow(a, b, attrs))): (graph, _) =>
      graph.reverseArrows(ElementIds(graph.arrows.keySet.toSet[ElementId]))
    assertEquals(after.arrows.size, 1)
    after.arrows.values.head

  private def listOf(arrow: Arrow): List[(String, String)] =
    arrow.attributes.values.iterator.map((k, v) => k.value -> v.toString).toList

  for (tail, head) <- pairs do
    test(s"a reverse keeps the value of `$tail` and of `$head` at its node"):
      assertEquals(listOf(reversed(attributes(tail -> "1"))), List(head -> "1"))
      assertEquals(listOf(reversed(attributes(head -> "2"))), List(tail -> "2"))
      assertEquals(listOf(reversed(attributes(tail -> "1", head -> "2"))).toMap, Map(head -> "1", tail -> "2"))

  test("a reverse keeps an empty value at its node, because an empty value stops a default"):
    assertEquals(listOf(reversed(attributes("taillabel" -> ""))), List("headlabel" -> ""))

  test("a reverse keeps the keys and the values of all other attributes, and the order of the attributes"):
    val before = attributes(
      "label"      -> "uses",
      "taillabel"  -> "1",
      "arrowhead"  -> "dot",
      "arrowtail"  -> "box",
      "dir"        -> "both",
      "tailmarker" -> "diamond",
      "kind"       -> "association",
      "headtooltip" -> "t",
      "labelangle" -> "30",
      "URL"        -> "http://example.com",
      "color"      -> "red"
    )
    val after = listOf(reversed(before))
    assertEquals(
      after,
      listOf(Arrow(a, b, before)).map:
        case ("taillabel", v)   => "headlabel"   -> v
        case ("headtooltip", v) => "tailtooltip" -> v
        case other              => other
    )

  test("a second reverse gives the first attributes back"):
    val all    = pairs.flatMap((tail, head) => List(tail -> s"$tail of a", head -> s"$head of b"))
    val before = attributes(("color" -> "red") :: all*)
    assertEquals(listOf(reversed(before, times = 2)), listOf(Arrow(a, b, before)))

  test("an HTML label of one end is an HTML label after a reverse"):
    val html  = AttrValue(AttrEq("<b>1</b>", html = true))
    val after = reversed(Attributes.fromOrdered(List(AttributeId("taillabel") -> html)))
    assertEquals(after.attributes.get(AttributeId("headlabel")), Some(html))

  test("a reverse of a loop exchanges the values of its two ends"):
    val loop  = Arrow(a, a, attributes("taillabel" -> "1", "headlabel" -> "*"))
    val after = graphOf(loop).reverseArrows(ElementIds.from(loop.id)).arrows.values.head
    assertEquals(listOf(after).toMap, Map("headlabel" -> "1", "taillabel" -> "*"))

  test("a reverse does not change the attributes of a different arrow"):
    val first  = Arrow(a, b, attributes("taillabel" -> "1"), seq = 1)
    val second = Arrow(a, b, attributes("taillabel" -> "2"), seq = 2)
    val after  = graphOf(first, second).reverseArrows(ElementIds.from(first.id))
    assertEquals(after.arrows(second.id), second)
    assertEquals(after.arrows.values.filter(_.source == b).map(listOf).toList, List(List("headlabel" -> "1")))
