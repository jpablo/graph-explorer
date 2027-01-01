package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, ValueSource, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Prop.forAllNoShrink

/** The source of the value of each row (ADR 0007, step 3): an own value, a Mermaid class, or a default statement.
  *
  * The oracle of the generated test is the reset of the row. A row has an own value only when its reset changes the graph.
  */
class ValueSourceSpec extends ScalaCheckSuite:
  import ValueSourceSpec.*

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val d = NodeId("d")

  private def sources(graph: ViewerGraph, ids: ElementId*)(key: String): Set[ValueSource] =
    graph.rowSources(ElementIds(ids.toSet)).of(AttributeId(key))

  private def node(scope: Option[String]) = ValueSource.Statement(DefaultTarget.Node, scope.map(GroupId(_)))

  private val text =
    """digraph {
      |  node [color=red, shape=box]; edge [style=dashed, tailport=n]
      |  a; b [color=blue]
      |  subgraph cluster_x { label="Group X"; node [color=green, style="filled,dashed"]; c; d [style=filled, shape=""] }
      |  a -> b; b -> c [style=dotted, tailport=s]
      |}""".stripMargin

  test("a value that a node inherits comes from the last statement that has it"):
    val g = parse(text)
    assertEquals(sources(g, a)("color"), Set(node(None)))
    assertEquals(sources(g, c)("color"), Set(node(Some("x"))))
    assertEquals(sources(g, c)("shape"), Set(node(None)))
    assertEquals(sources(g, a)("penwidth"), Set.empty[ValueSource])

  test("an own value takes the place of the value of a statement"):
    val g = parse(text)
    assertEquals(sources(g, b)("color"), Set(ValueSource.Own(overStatement = true)))
    val plain = parse("digraph { node [shape=box]; a [color=blue] }")
    assertEquals(sources(plain, a)("color"), Set(ValueSource.Own(overStatement = false)))

  test("the parts of a style: an equal part comes from the statement, and an absent part is an own choice"):
    val g = parse(text)
    assertEquals(sources(g, c)(BorderStyle.attrId.value), Set(node(Some("x"))))
    assertEquals(sources(g, d)(FillStyle.attrId.value), Set(node(Some("x"))))
    assertEquals(sources(g, d)(BorderStyle.attrId.value), Set(ValueSource.Own(overStatement = true)), "no dash is an own choice")

  test("an empty value that stops a statement is an own choice"):
    assertEquals(sources(parse(text), d)("shape"), Set(ValueSource.Own(overStatement = true)))

  test("the rows of an arrow: the style text and the ports"):
    val g              = parse(text)
    def arrow(from: NodeId) = g.arrows.values.find(_.source == from).get.id
    val ofEdge         = ValueSource.Statement(DefaultTarget.Edge, None)
    assertEquals(sources(g, arrow(a))("style"), Set(ofEdge))
    assertEquals(sources(g, arrow(a))("tailport"), Set(ofEdge))
    assertEquals(sources(g, arrow(b))("style"), Set(ValueSource.Own(overStatement = true)))
    assertEquals(sources(g, arrow(b))("tailport"), Set(ValueSource.Own(overStatement = true)))

  test("a fill color of a statement that the node does not use is not a value and not an own choice"):
    val g = parse("digraph { node [fillcolor=blue]; a }")
    assertEquals(sources(g, a)("fillcolor"), Set.empty[ValueSource])

  test("a node whose own style has no fill makes an own choice over the fill of the statement"):
    val g = parse("digraph { node [style=filled]; a [style=bold]; b }")
    assertEquals(sources(g, a)("fillcolor"), Set(ValueSource.Own(overStatement = true)))
    assertEquals(sources(g, b)("fillcolor"), Set.empty[ValueSource])

  test("a selection has the sources of all its elements"):
    val g = parse(text)
    assertEquals(sources(g, a, b)("color"), Set(node(None), ValueSource.Own(overStatement = true)))
    assertEquals(sources(g, a, c)("color"), Set(node(None), node(Some("x"))))

  test("a group has only own values"):
    val g = parse("""digraph { node [color=red]; subgraph cluster_x { color=red; a } }""")
    assertEquals(sources(g, GroupId("x"))("color"), Set(ValueSource.Own(overStatement = false)))

  test("the note names the statement"):
    val g = parse(text)
    def note(ids: ElementId*)(key: String) = g.rowSources(ElementIds(ids.toSet)).notes.get(AttributeId(key)).map(_.text)
    assertEquals(note(a)("color"), Some("From the node defaults of the diagram."))
    assertEquals(g.rowSources(ElementIds(Set(a))).notes.get(AttributeId("color")).map(_.place), Some("Diagram"))
    assertEquals(g.rowSources(ElementIds(Set(c))).notes.get(AttributeId("color")).map(_.place), Some("Group X"))
    assertEquals(note(c)("color"), Some("From the node defaults of the group Group X."))
    assertEquals(note(a, c)("color"), Some("From different node defaults."))
    assertEquals(note(b)("color"), None)
    assertEquals(note(a, b)("color"), None, "a selection with an own value has a reset button and no note")
    assertEquals(note(g.arrows.values.find(_.source == a).get.id)("style"), Some("From the arrow defaults of the diagram."))

  test("the sources of the values as the writer prints them, for gx attrs"):
    val g       = parse(text)
    val printed = g.copy(elements = g.elements.combineStyleAttributes)
    def written(id: ElementId) = g.inheritedOf(id, printed.getAttributesById(id)).map((k, s) => k.value -> s.scope.map(_.value))
    assertEquals(written(a), Map("color" -> None, "shape" -> None))
    assertEquals(written(b), Map("shape" -> None))
    assertEquals(written(c), Map("color" -> Some("x"), "style" -> Some("x"), "shape" -> None))
    assertEquals(written(d), Map("color" -> Some("x")))

  // A `solid` border can be the only part of a style that keeps the style of the statement away. A reset of the Border row
  // then keeps `solid`, because an element with no part gets the whole style of the statement.
  property("a row has an own value only when its reset changes the graph"):
    forAllNoShrink(DefaultResetSpec.genText): source =>
      val g = parse(source.text)
      for
        id  <- g.nodes.keys.toVector ++ g.arrows.keys
        key <- rows
      do
        val found   = sources(g, id)(key.value)
        val changes = g.updateAttributes(ElementIds.from(id), AttributeUpdates.remove(Set(key))) != g
        val isSolid = key.value == BorderStyle.attrId.value && g.getAttributesById(id).get(key).exists(_.toString == "solid")
        if changes || !isSolid then assertEquals(found.exists(_.isOwn), changes, s"$id $key $found\n${source.text}")
        if g.ownRowValues(id).contains(key) then assert(found.nonEmpty, s"$id $key has a value and no source")
end ValueSourceSpec

private object ValueSourceSpec:
  val rows: Vector[AttributeId] =
    Vector("color", "shape", "penwidth", "fillcolor", "arrowhead", "tailport", "headport").map(AttributeId(_)) ++
      Vector(BorderStyle.attrId, CornerStyle.attrId)
