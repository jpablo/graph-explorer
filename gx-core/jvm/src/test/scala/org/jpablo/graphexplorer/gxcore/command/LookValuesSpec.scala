package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.{ElementRules, Notation}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** The panels show the look of a notation as the canvas draws it (ADR 0006).
  *
  * A row of a panel shows the own value of an element, or else the value of `Notation.lookValues`, or else the default of
  * the attribute.
  *
  * The laws, for an element and an attribute `k` of a row:
  *   - With no own value, the look value of `k` is the value of `k` in `Notation.drawn`.
  *   - With an own value, the look value of `k` is the look value of `k` after a reset of the row.
  *
  * Before the correction, the look values ignored the source. A node with `kind=trait` and `style=dashed` has no fill and
  * no rounded corners, but its rows showed the color and the corners of a trait.
  */
class LookValuesSpec extends ScalaCheckSuite:
  import LookValuesSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  /** The look value of `key` that the panels read for the one element `id`. */
  private def look(graph: ViewerGraph, id: ElementId, key: AttributeId): Option[String] =
    Notation.lookValues(graph, ElementIds(Set(id))).single(key)

  private def rows(id: ElementId) = AttributesOps.elementAttributesUpdates(ElementIds(Set(id)))

  private def hasOwnValue(graph: ViewerGraph, id: ElementId, key: AttributeId): Boolean =
    rows(id).get(graph).statuses.contains(key)

  /** The value of `key` that the canvas draws for the element `id`.
    *
    *   - The Style row of an arrow reads the whole style.
    *   - A group can have a `fillcolor` that fills only a nested group. The canvas does not draw it for the group.
    */
  private def drawn(graph: ViewerGraph, id: ElementId, key: AttributeId): Option[String] =
    val view  = Notation.drawn(graph)
    val attrs = view.getAttributesById(id)
    id match
      case _: ArrowId if key.value == Style.attrId.value =>
        StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings
      case member: GroupMemberId if key.value == FillColor.attrId.value =>
        view.elements.ownFillColor(member).map(_.toString)
      case _ => attrs.get(key).map(_.toString)

  private def reset(graph: ViewerGraph, id: ElementId, key: AttributeId): ViewerGraph =
    val lens = rows(id)
    lens.update(graph, lens.get(graph) + (key -> AttrStatus.Missing))

  private def elements(graph: ViewerGraph): Vector[ElementId] =
    (graph.nodeIds.toVector: Vector[ElementId]) ++ graph.arrows.keys ++ graph.groups.keys

  /** The graph after a panel write of `value` to the row `key` of `id`. */
  private def written(graph: ViewerGraph, id: ElementId, key: AttributeId, value: String): ViewerGraph =
    val lens = rows(id)
    lens.update(graph, lens.get(graph) + (key -> AttrStatus.Single(AttrValue(value))))

  /** Checks the two laws for each element of `graph`. The text `source` tells how to make the graph. */
  private def checkLaws(graph: ViewerGraph, source: String)(using munit.Location): Unit =
    for id <- elements(graph); key <- rowKeys(id) do
      if hasOwnValue(graph, id, key) then
        assertEquals(look(graph, id, key), look(reset(graph, id, key), id, key), s"${key.value} of $id, before and after a reset:\n$source")
      else
        assertEquals(look(graph, id, key), drawn(graph, id, key), s"${key.value} of $id, the look value and the drawing:\n$source")

  // ------------------------------------------------- examples

  private val a: ElementId = NodeId("a")

  /** The look values of the Fill row and of the Corner row of the node `a`. */
  private def fillAndCorner(attrs: String): (Option[String], Option[String]) =
    val graph = parse(s"""digraph G { notation="type-hierarchy"; a [kind=trait$attrs] }""")
    (look(graph, a, FillColor.attrId), look(graph, a, CornerStyle.attrId))

  test("a node with no style of its own shows the fill and the corners of its kind"):
    assertEquals(fillAndCorner(""), (Some(Sky), Some("rounded")))

  test("a node with its own style and no fill shows no fill and no corners of its kind"):
    assertEquals(fillAndCorner(", style=dashed"), (None, None))

  test("an unused fill color of the source does not bring the fill of the kind back"):
    assertEquals(fillAndCorner(", style=dashed, fillcolor=red"), (None, None))

  test("a node with its own filled style shows the fill of its kind, and not the corners"):
    assertEquals(fillAndCorner(", style=filled"), (Some(Sky), None))

  test("a node with no line has no fill of its kind"):
    assertEquals(fillAndCorner(", color=none"), (None, Some("rounded")))

  test("an own fill color keeps the fill of the kind for a reset"):
    assertEquals(fillAndCorner(", fillcolor=red"), (Some(Sky), Some("rounded")))
    assertEquals(fillAndCorner(", style=filled, fillcolor=red"), (Some(Sky), None))

  test("a group with its own style shows no corners of its kind"):
    def corner(attrs: String): Option[String] =
      val graph = parse(s"""digraph G { notation="type-hierarchy"; subgraph cluster_p { kind=package$attrs; m } }""")
      look(graph, graph.groups.keys.head, CornerStyle.attrId)
    assertEquals(corner(""), Some("rounded"))
    assertEquals(corner("; style=dashed"), None)

  test("a group does not show a fill color that only a nested group can use"):
    val graph = parse("""digraph G { notation="type-hierarchy"; subgraph cluster_p { kind=package; style=dashed; fillcolor=red; m } }""")
    assertEquals(look(graph, graph.groups.keys.head, FillColor.attrId), None)

  // A reset gives the value of the `node` statement (ADR 0007). Thus the row does not show the look of the kind for it.
  test("a value of a node statement wins over the look of the kind, before and after a reset"):
    def fillAndCorner(attrs: String) =
      val graph = parse(
        s"""digraph G { notation="type-hierarchy"; node [style=filled, fillcolor=yellow]; a [kind=trait$attrs] }"""
      )
      (look(graph, a, FillColor.attrId), look(graph, a, CornerStyle.attrId))
    assertEquals(fillAndCorner(""), (None, None))
    assertEquals(fillAndCorner(", fillcolor=red"), (None, None))
    assertEquals(fillAndCorner(", style=\"filled,rounded\""), (None, None))

  // The row shows no own fill color, because the drawing does not use it. Thus it shows the fill of the drawing.
  test("an unused fill color of the source does not bring the fill of the kind back, also when a node statement fills"):
    val graph =
      parse("""digraph G { notation="type-hierarchy"; node [style=filled]; a [kind=trait, style=dashed, fillcolor=red] }""")
    assertEquals(look(graph, a, FillColor.attrId), None)

  // The own `rounded` replaces the whole `filled` of the statement. After the reset, the node has a solid border as its own
  // style (`DefaultResetSpec`), and a style in the source removes the corners of the kind.
  test("the corner row shows no look of the kind when the reset leaves a node with an own solid border"):
    val graph = parse("""digraph G { notation="type-hierarchy"; node [style=filled]; a [kind=trait, style=rounded] }""")
    assertEquals(look(graph, a, CornerStyle.attrId), None)

  test("the Style row of an arrow shows no style of the kind when an edge statement gives a style"):
    val graph =
      parse("""digraph G { notation="type-hierarchy"; edge [style=dotted]; a -> b [kind="self-type", style=bold] }""")
    assertEquals(look(graph, graph.arrows.keys.head, Style.attrId), None)

  test("the Style row of an arrow keeps the style of the kind for a reset"):
    val graph = parse("""digraph G { notation="type-hierarchy"; a -> b [kind="self-type", style=bold] }""")
    assertEquals(look(graph, graph.arrows.keys.head, Style.attrId), Some("dashed"))

  test("two nodes with different fills have different look values"):
    val graph = parse("""digraph G { notation="type-hierarchy"; a [kind=trait, style=dashed]; b [kind=trait] }""")
    val both  = Notation.lookValues(graph, ElementIds(Set(a, NodeId("b")))).values.statuses
    assertEquals(both.get(FillColor.attrId), Some(AttrStatus.Multiple))

  // ------------------------------------------------- the laws

  property("the look values agree with the drawing and with a reset, for each kind of each notation"):
    forAllNoShrink(genSource)(source => checkLaws(parse(source), source))

  // An edit can give a graph that no load gives, for example a fill part with the value `false`.
  property("the look values agree with the drawing and with a reset after two edits"):
    forAllNoShrink(genSource, Gen.listOfN(2, genWrite)): (source, writes) =>
      val edited = writes.foldLeft(parse(source)):
        case (graph, (index, key, value)) =>
          // The source has the elements of each type, so a filter by type never gives an empty list.
          val targets = elements(graph).filter(id => rowKeys(id).exists(_.value == key.value))
          written(graph, targets(index % targets.size), key, value)
      checkLaws(edited, s"$source\nafter the writes $writes")

object LookValuesSpec:

  /** The fill color of a trait. */
  private val Sky = "#56B4E9"

  private val sharedKeys = Vector(Color.attrId, FillColor.attrId, FontColor.attrId, PenWidth.attrId, BorderStyle.attrId, CornerStyle.attrId)

  /** The attributes that the rows of the element `id` read, and that a look can give. */
  private def rowKeys(id: ElementId): Vector[AttributeId] =
    id match
      case _: NodeId  => sharedKeys :+ Shape.attrId
      case _: GroupId => sharedKeys
      case _: ArrowId => Vector(Color.attrId, FontColor.attrId, PenWidth.attrId, Style.attrId, ArrowHead.attrId, ArrowTail.attrId, Dir.attrId)

  private val styles = Vector("solid", "dashed", "dotted", "bold", "filled", "rounded", "filled,rounded", "filled,dashed", "rounded,dotted", "invis")

  private val genOwn: Gen[Vector[String]] =
    for
      style     <- Gen.option(Gen.oneOf(styles))
      fillcolor <- Gen.frequency(3 -> None, 2 -> Some("red"), 1 -> Some("none"))
      color     <- Gen.frequency(4 -> None, 1 -> Some("blue"), 1 -> Some("none"))
      penwidth  <- Gen.frequency(4 -> None, 1 -> Some("3"))
    yield Vector("style" -> style, "fillcolor" -> fillcolor, "color" -> color, "penwidth" -> penwidth)
      .collect { case (name, Some(value)) => s"$name=\"$value\"" }

  /** A write: the number of the target among the elements that have the row, the row, and the value. */
  private val genWrite: Gen[(Int, AttributeId, String)] =
    for
      index        <- Gen.choose(0, 11)
      (key, value) <- Gen.oneOf(
        FillColor.attrId   -> "none",
        FillColor.attrId   -> "blue",
        Color.attrId       -> "none",
        PenWidth.attrId    -> "4",
        BorderStyle.attrId -> "dashed",
        BorderStyle.attrId -> "solid",
        CornerStyle.attrId -> "rounded",
        CornerStyle.attrId -> "normal",
        Style.attrId       -> "solid",
        Style.attrId       -> "dotted"
      )
    yield (index, key, value)

  /** The role of an element in a notation (its kind and one modifier), and its own values. */
  private def genAttrs(rules: ElementRules): Gen[Vector[String]] =
    for
      kind     <- Gen.option(Gen.oneOf(rules.kinds.map(_.name)))
      modifier <- if rules.modifiers.isEmpty then Gen.const(None) else Gen.option(Gen.oneOf(rules.modifiers))
      own      <- genOwn
    yield kind.map(k => s"kind=\"$k\"").toVector ++ modifier.map(m => s"${m.attribute}=\"${m.value}\"") ++ own

  /** A default statement for `target`, or no statement. */
  private def genStatement(target: String): Gen[String] =
    Gen.frequency(2 -> Gen.const(Vector.empty[String]), 1 -> genOwn).map(own => if own.isEmpty then "" else s"$target [${own.mkString(", ")}]; ")

  private val genSource: Gen[String] =
    for
      notation <- Gen.oneOf(Notation.all)
      nodeA    <- genAttrs(notation.nodes)
      nodeB    <- genAttrs(notation.nodes)
      arrow    <- genAttrs(notation.arrows)
      outer    <- genAttrs(notation.groups)
      inner    <- genAttrs(notation.groups)
      nodes    <- genStatement("node")
      arrows   <- genStatement("edge")
    yield s"""digraph G { notation="${notation.id}"
             |  $nodes$arrows
             |  subgraph cluster_o { ${outer.mkString("; ")}
             |    subgraph cluster_i { ${inner.mkString("; ")}
             |      a [${nodeA.mkString(", ")}] }
             |  }
             |  b [${nodeB.mkString(", ")}]
             |  a -> b [${arrow.mkString(", ")}]
             |}""".stripMargin
