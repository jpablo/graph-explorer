package org.jpablo.graphexplorer.gxcore.patch

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.command.DiagramText
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, ValueSource, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters.*

/** The edit of a `node [...]` or an `edge [...]` statement (ADR 0007, step 5). The letters I and A are the invariants and
  * the assumptions of the plan of the Inspector step.
  */
class DefaultEditsSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(300, "s")

  private val front = GroupId("front")

  private val source =
    """// Payments, written by hand.
      |digraph payments {
      |  rankdir=LR;
      |  node [shape=box, color="blue"]; // the look of a node
      |  edge [color=gray]
      |  api; db [color=blue, shape=cylinder];
      |  subgraph cluster_front {
      |    label="Front";
      |    // the two pages
      |    web; mobile [color=red];
      |  }
      |  node [color=green];
      |  tasks;
      |  web -> api; api -> db [color=red];
      |}
      |""".stripMargin

  private def graphOf(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(e), identity)

  private def entries(text: String, scope: Option[GroupId], target: DefaultTarget): Vector[DefaultEdits.Entry] =
    DefaultEdits.entries(text, graphOf(text), scope, target, DiagramText.parse).fold(f => fail(f.message), identity)

  private def rows(entry: DefaultEdits.Entry): AttributeUpdates =
    entry.graph.getAttributesUpdatesById(ElementIds(Set(entry.element)))

  private def value(entry: DefaultEdits.Entry, row: String): Option[String] =
    rows(entry).statuses.get(AttributeId(row)).flatMap(_.toOption).map(_.toString)

  /** The text after the write of `row`. None for the value is a reset. */
  private def write(text: String, place: DefaultPlace, row: String, next: Option[String]): Either[Fallback, String] =
    val entry  = entries(text, place.scope, place.target)(place.index)
    val status = next.fold[AttrValueWithStatus](AttrStatus.Missing)(v => AttrStatus.Single(AttrValue(v)))
    DefaultEdits.write(text, graphOf(text), place, rows(entry) + (AttributeId(row) -> status), DiagramText.parse).map(_.text)

  private def written(text: String, place: DefaultPlace, row: String, next: Option[String]): String =
    write(text, place, row, next).fold(f => fail(f.message), identity)

  private val rootNodes = DefaultPlace(None, DefaultTarget.Node)

  test("each statement of a scope has an entry, with the values of the earlier statements under it"):
    val found = entries(source, None, DefaultTarget.Node)
    assertEquals(found.map(e => (value(e, "shape"), value(e, "color"))), Vector((Some("box"), Some("blue")), (Some("box"), Some("green"))))
    assertEquals(found(1).sources.of(AttributeId("shape")), Set(ValueSource.Statement(DefaultTarget.Node, None)))
    assertEquals(found(1).sources.notes.get(AttributeId("shape")).map(_.place), Some("Diagram"))
    assertEquals(found(1).places, Map(AttributeId("shape") -> DefaultPlace(None, DefaultTarget.Node, 0)))
    assertEquals(found(1).sources.of(AttributeId("color")), Set(ValueSource.Own(overStatement = true)))
    assertEquals(found.flatMap(_.span).map(_.text(source)), Vector("""node [shape=box, color="blue"]""", "node [color=green]"))

  test("a group with no statement has an entry with the values of the diagram before the group"):
    val found = entries(source, Some(front), DefaultTarget.Node)
    assertEquals(found.map(e => (e.span, value(e, "color"), value(e, "shape"))), Vector((None, Some("blue"), Some("box"))))

  test("a source names the scope of the statement in the text, also for a part of the style"):
    val text  = """digraph { node [shape=box]; subgraph cluster_a { node [style="rounded,filled"]; subgraph cluster_b { node [color=red]; x; } } }"""
    val entry = entries(text, Some(GroupId("b")), DefaultTarget.Node).head
    def of(row: String) = entry.sources.of(AttributeId(row))
    assertEquals(of("shape"), Set(ValueSource.Statement(DefaultTarget.Node, None)))
    assertEquals(of("cornerstyle"), Set(ValueSource.Statement(DefaultTarget.Node, Some(GroupId("a")))))
    assertEquals(of("color"), Set(ValueSource.Own(overStatement = false)))

  test("a write changes one value and no other character (I1), and an own value of an element stays (I3)"):
    val after = written(source, rootNodes, "color", Some("purple"))
    assertEquals(after, source.replace("""color="blue"];""", """color="purple"];"""))
    val colors = graphOf(after).nodes.view.mapValues(_.attributes.get(AttributeId("color")).map(_.toString)).toMap
    assertEquals(colors(NodeId("db")), Some("blue"), "db has the old default as its own value")
    assertEquals(colors(NodeId("api")), Some("purple"))
    assertEquals(colors(NodeId("web")), Some("purple"))

  test("a write of the second statement changes only that statement"):
    assertEquals(
      written(source, rootNodes.copy(index = 1), "color", Some("orange")),
      source.replace("node [color=green]", "node [color=orange]")
    )

  test("a fill color also gives the style filled, as for a node"):
    val after = written(source, rootNodes, "fillcolor", Some("#dbeafe"))
    val api   = graphOf(after).nodes(NodeId("api")).attributes
    assertEquals(api.get(AttributeId("fillcolor")).map(_.toString), Some("#dbeafe"))
    assertEquals(api.get(AttributeId("fillstyle")).map(_.toString), Some("true"))

  test("a reset gives the value of the outer statement (I5), and the last value takes the statement with it"):
    val text  = source.replace("    label=\"Front\";\n", "    label=\"Front\";\n    node [color=orange];\n")
    val place = DefaultPlace(Some(front), DefaultTarget.Node)
    assertEquals(value(entries(text, Some(front), DefaultTarget.Node).head, "color"), Some("orange"))
    assertEquals(written(text, place, "color", None), source)

  test("a reset of the whole statement keeps the comment beside it"):
    val after = DefaultEdits.reset(source, graphOf(source), rootNodes, DiagramText.parse).fold(f => fail(f.message), _.text)
    assertEquals(after, source.replace("""node [shape=box, color="blue"]; // the look""", "// the look"))

  test("a new statement goes before the first element of its scope (I4), on a line of its own"):
    val place = DefaultPlace(Some(front), DefaultTarget.Node)
    assertEquals(
      written(source, place, "color", Some("orange")),
      source.replace("    label=\"Front\";\n", "    label=\"Front\";\n    node [color=orange]\n".replace("]\n", "];\n"))
    )

  test("a new statement reaches each element for each form of the scope (I4)"):
    val forms = List(
      "digraph {}",
      "digraph { a }",
      "digraph { a -> b }",
      "digraph {\n  a -> b\n}\n",
      "digraph { /* one\n two */ a -> b\n}\n",
      "digraph {\n  // the start\n  a -> b;\n  subgraph s { c -> d }\n}\n",
      "graph {\r\n  layout=neato\r\n  a -- b\r\n}\r\n",
      "digraph { rankdir=LR a -> b }",
      "digraph { rankdir=LR; label=\"x\" // the title\n a -> b }"
    )
    for
      text   <- forms
      target <- List(DefaultTarget.Node, DefaultTarget.Edge)
    do
      val after = written(text, DefaultPlace(None, target), "color", Some("red"))
      val graph = graphOf(after)
      val colors = target match
        case DefaultTarget.Node => graph.nodes.values.map(_.attributes.get(AttributeId("color")).map(_.toString)).toSet
        case DefaultTarget.Edge => graph.arrows.values.map(_.attributes.get(AttributeId("color")).map(_.toString)).toSet
      assert(colors.subsetOf(Set(Some("red"))), s"$target in $text gives $after with $colors")
      assertEquals(graph.nodes.keys.toVector, graphOf(text).nodes.keys.toVector, after)
      assertEquals(after.count(_ == '\r'), if text.contains('\r') then after.count(_ == '\n') else 0, after)

  test("an edit of a statement on more than one line keeps its form and its comments (I1)"):
    val text =
      """digraph {
        |  node [
        |    shape = box   // the shape
        |    color = blue
        |  ]
        |  a; b;
        |}
        |""".stripMargin
    assertEquals(written(text, rootNodes, "color", Some("red")), text.replace("color = blue", "color = red"))
    assertEquals(written(text, rootNodes, "color", None), text.replace("    color = blue\n", ""))

  test("a refusal names its reason: a comment in the part to remove, and a place that the text does not have"):
    val text = "digraph {\n  node [color=blue /* the look */];\n  a;\n}\n"
    assertEquals(write(text, rootNodes, "color", None).left.map(_.code), Left("overlap"))
    val old = DefaultEdits.reset(source, graphOf(source), rootNodes.copy(index = 5), DiagramText.parse)
    assertEquals(old.left.map(_.code), Left("unmapped"))

  test("the place of an element in the text"):
    val graph = graphOf(source)
    def at(id: Option[ElementId]) = SourcePlaces.of(source, graph, id).map(_.text(source))
    assertEquals(at(None), Some("digraph payments {"))
    assertEquals(at(Some(NodeId("db"))), Some("db [color=blue, shape=cylinder]"))
    assertEquals(at(Some(NodeId("web"))), Some("web"))
    assertEquals(at(Some(front)), Some("subgraph cluster_front {"))
    val arrow = graph.arrows.values.find(_.target == NodeId("db")).get.id
    assertEquals(at(Some(arrow)), Some("api -> db [color=red]"))
    assertEquals(SourcePlaces.of(source, graph, Some(NodeId("none"))), None)

  test("the model gives the index of the statement of a value, and the number of elements that a statement reaches (A2)"):
    val graph = graphOf(source)
    assertEquals(graph.defaultIndexOf(NodeId("api"), AttributeId("color")), Some(0))
    assertEquals(graph.defaultIndexOf(NodeId("tasks"), AttributeId("color")), Some(1))
    assertEquals(graph.defaultIndexOf(NodeId("tasks"), AttributeId("shape")), Some(0))
    assertEquals(List(0, 1, 2).map(graph.countReached(None, DefaultTarget.Node, _)), List(5, 1, 0))
    assertEquals(graph.countReached(None, DefaultTarget.Edge, 0), 2)

  // ------------------------------------------------------------- the corpus

  private lazy val corpus: Vector[(String, String, ViewerGraph)] =
    val here = Paths.get("").toAbsolutePath.resolve("graphviz/corpus")
    val path = if Files.isDirectory(here) then here else Paths.get("").toAbsolutePath.getParent.getParent.resolve("graphviz/corpus")
    Files.list(path).iterator().asScala.toVector.filter(_.toString.endsWith(".dot")).sortBy(_.toString).flatMap: p =>
      val text = Files.readString(p)
      DiagramText.parse(text).toOption.filter(_.elements.sourceDefaults.statements.nonEmpty).map(g => (p.getFileName.toString, text, g))

  /** The values without those that an element keeps in a different form: a `fillcolor` with no fill, the ports of an arrow,
    * and the keys of the app.
    */
  private def comparable(a: Attributes): Map[String, String] =
    a.values.iterator.map((k, v) => k.value -> v.toString).toMap
      .filterNot((k, v) => k.startsWith("_") || Set("fillcolor", "tailport", "headport", "label", "key", "name")(k) || v.isEmpty)

  test("the sample of a statement has the base of each element whose last statement it is (A1, A2)"):
    var compared = 0
    for (file, text, graph) <- corpus do
      val elements = graph.elements
      val all      = elements.sourceDefaults.statements.toVector
      val ids      = elements.nodes.keysIterator ++ elements.arrows.keysIterator
      ids.toVector.groupBy(id => elements.reaching(id)).foreach: (reach, of) =>
        reach.lastOption.foreach: last =>
          val statement = elements.sourceDefaults.statements(last)
          val place     = all.filter((_, s) => s.scope == statement.scope && s.target == statement.target).indexWhere(_._1 == last)
          DefaultEdits.entries(text, graph, statement.scope, statement.target, DiagramText.parse) match
            // A rank subgraph is not a group of the model, thus it has no scope there.
            case Right(found) if found.isDefinedAt(place) && found(place).span.isDefined =>
              val sample = found(place).graph.getAttributesById(found(place).element)
              assertEquals(comparable(sample), comparable(elements.baseOf(of.head)), s"$file: the statement $place of ${statement.scope}")
              compared += 1
            case other => println(s"$file: no entry for the statement $place of ${statement.scope}: ${other.left.map(_.message).left.getOrElse("")}")
    println(s"compared $compared statements in ${corpus.size} files")
    // The corpus of 2027-01-01 gives 141. A lower number means that the test does not find the statements.
    assert(compared >= 141, s"only $compared statements")
