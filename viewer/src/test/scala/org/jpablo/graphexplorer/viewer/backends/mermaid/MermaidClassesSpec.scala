package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.{MermaidClassAttr, ShapeClassPrefix, parseMermaidClassNames}
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.Attributes

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The graph of the app gives a node and a subgraph the classes of real Mermaid, in the same order.
  *
  * A canvas edit prints the whole text from the graph. Thus a class that real Mermaid does not give goes into the source
  * of the user, and a class that the graph does not have goes away. The order is important: the last class has priority
  * in the drawing.
  */
class MermaidClassesSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidClassesSpec"

  /** The classes of each node and of each subgraph that has a class, in the order of their priority. */
  private case class Classes(nodes: Map[String, Vector[String]], subgraphs: Map[String, Vector[String]]) derives CanEqual:
    def nonEmpty: Classes = Classes(nodes.filter(_._2.nonEmpty), subgraphs.filter(_._2.nonEmpty))

  private def source(statements: String*): String = ("flowchart LR" +: statements).mkString("", "\n", "\n")

  /** The classes that the parser of real Mermaid gives (`FlowDB`), with no code of the app in the path.
    *
    * A subgraph that a link, a `style` line or a `:::` names has a vertex too, and Mermaid draws the subgraph with the
    * classes of that vertex (`FlowDB.getData`). A `class` line gives its class to each of the two that exists at that
    * line. Thus a class that only the subgraph has comes before the vertex, and before the classes of the vertex.
    *
    * Two types of class are not here. The printer writes a `gx-shape-*` class for a DOT shape, and the graph has it as
    * the shape. Mermaid gives the class `clickable` to a vertex with a link and to its subgraph, and the source does not
    * have that class.
    */
  private def mermaidClasses(text: String): Future[Classes] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(text).toFuture.map: diagram =>
        val db = diagram.asInstanceOf[js.Dynamic].db
        def classesOf(element: js.Dynamic): Vector[String] =
          element.classes.asInstanceOf[js.Array[String]].toVector.filterNot(_.startsWith(ShapeClassPrefix))
        val jsVertices = db.getVertices().asInstanceOf[js.Map[String, js.Dynamic]].toMap
        def ofSource(id: String, classes: Vector[String]): Vector[String] =
          classes.filterNot(_ == "clickable" && jsVertices.get(id).exists(v => !js.isUndefined(v.link)))
        val vertices = jsVertices.map((id, v) => id -> ofSource(id, classesOf(v)))
        val subgraphs = db.getSubGraphs().asInstanceOf[js.Array[js.Dynamic]].toVector.map: s =>
          val id       = s.id.asInstanceOf[String]
          val ofVertex = vertices.getOrElse(id, Vector.empty)
          id -> (ofSource(id, classesOf(s)).filterNot(ofVertex.contains) ++ ofVertex)
        Classes(vertices -- subgraphs.map(_._1), subgraphs.toMap).nonEmpty

  /** The classes in the graph of the app. The graph has a node for a group that is the end of an arrow. That node is the
    * group, thus it is not in the result.
    */
  private def appClasses(graph: ViewerGraph): Classes =
    def classesOf(attributes: Attributes): Vector[String] =
      attributes.values.get(MermaidClassAttr).toVector.flatMap(v => parseMermaidClassNames(v.toString))
    val subgraphs = graph.groups.map((id, group) => id.value -> classesOf(group.attributes))
    val nodes     = graph.nodes.toVector.map((id, node) => id.value -> classesOf(node.attributes)).toMap
    Classes(nodes -- subgraphs.keys, subgraphs).nonEmpty

  /** The faults of the graph of the app for `text`, or `None`. Real Mermaid must give the same classes before and after a
    * canvas edit, and the graph must have the same classes.
    */
  private def faults(text: String): Future[Option[String]] =
    for
      mermaid <- mermaidClasses(text)
      graph   <- readWithMermaid(text).map(_.get)
      app      = appClasses(graph)
      printed  = MermaidPrinter.graphToText(graph, omitInternal = false)
      after   <- mermaidClasses(printed)
    yield Option.unless(app == mermaid && after == mermaid):
      s"real Mermaid gives $mermaid, the app gives $app, and after an edit real Mermaid gives $after. The text:\n$text\n" +
        s"The text after an edit:\n$printed"

  /** Real Mermaid, the graph of the app, and the text after a canvas edit have only the classes `nodes` and `subgraphs`. */
  private def classesOf(name: String, text: String)(
      nodes:     Map[String, Vector[String]] = Map.empty,
      subgraphs: Map[String, Vector[String]] = Map.empty
  )(using munit.Location): Unit =
    test(name):
      for
        mermaid <- mermaidClasses(text)
        fault   <- faults(text)
      yield
        same(mermaid, Classes(nodes, subgraphs), "setup: the classes of real Mermaid")
        check(fault.isEmpty, fault.getOrElse(""))

  // ------------------------------------------------------------------ a text that is not a `class` statement

  classesOf("a line of a label is not a `class` statement", source("A[\"first", "class B c", "last\"]", "B"))()
  classesOf("a line of an arrow label is not a `class` statement", source("A -->|\"first", "class B c", "last\"| B"))()
  classesOf("a line of a subgraph title is not a `class` statement", source("subgraph S [\"first", "class A c", "last\"]", "A", "end"))()
  classesOf("a line of an `accDescr` block is not a `class` statement", source("A", "accDescr {", "class A c", "}"))()
  classesOf("a line of the frontmatter is not a `class` statement", "---\ntitle: |\n  first\n  class A c\n---\n" + source("A"))()

  // ------------------------------------------------------------------ a `class` statement before its element

  // Mermaid ignores these statements. The graph does not have them either: with the class in the graph, an edit of a
  // different element changes the drawing of this one. Thus a canvas edit removes the statement from the source.
  classesOf("a `class` statement before its node", source("class A c", "A"))()
  classesOf("a `class` statement before the link of its node", source("class A,B c", "A --> B"))()
  classesOf("a `class` statement before its subgraph", source("class S c", "subgraph S", "A", "end"))()
  classesOf("a `class` statement in the body of its subgraph", source("subgraph S", "A", "class S c", "end"))()
  classesOf("a `class` statement between two declarations of its node", source("class A c", "A", "class A d", "A:::e"))(
    nodes = Map("A" -> Vector("d", "e"))
  )

  // ------------------------------------------------------------------ the forms of a `class` statement

  // The form `class A c,d` is not here. Mermaid reads one class with the name `c,d`. The app reads the two classes `c`
  // and `d`, because an old printer wrote this form for a node with two classes.

  classesOf("a list of ids", source("A --> B", "class A,B c"))(nodes = Map("A" -> Vector("c"), "B" -> Vector("c")))
  classesOf("two `class` statements on one line", source("A --> B", "class A c; class B d"))(
    nodes = Map("A" -> Vector("c"), "B" -> Vector("d"))
  )
  classesOf("a `class` statement after a `;`", source("A; class A c"))(nodes = Map("A" -> Vector("c")))
  classesOf("a class that comes again", source("A:::c", "class A d", "class A c"))(nodes = Map("A" -> Vector("c", "d", "c")))
  classesOf("a DOT shape and a class", source("A", "class A gx-shape-record", "class A c"))(nodes = Map("A" -> Vector("c")))

  // ------------------------------------------------------------------ a subgraph with a class

  classesOf("a subgraph", source("subgraph S", "A", "end", "class S c"))(subgraphs = Map("S" -> Vector("c")))
  classesOf("a subgraph with `:::`", source("subgraph S", "A", "end", "S:::c"))(subgraphs = Map("S" -> Vector("c")))
  // At the `class` line, `FlowDB` has a vertex `S`, and no subgraph `S`. Mermaid draws the subgraph with the class.
  classesOf("a subgraph that gets its class before its body", source("B --> S", "class S c", "subgraph S", "A", "end"))(
    subgraphs = Map("S" -> Vector("c"))
  )
  classesOf("a subgraph that gets its class from a link before its body", source("B --> S:::c", "subgraph S", "A", "end"))(
    subgraphs = Map("S" -> Vector("c"))
  )

  classesOf("a link gives no class", source("A", "click A href \"u\"", "B --> S", "click S href \"u\"", "subgraph S", "A", "end"))()

  // ------------------------------------------------------------------ all the combinations

  /** Each text has the same classes in real Mermaid, in the graph of the app, and after a canvas edit. The first
    * statement makes the nodes `A` and `B`, and the other statements are at the top level or in a subgraph.
    */
  private def checkLaw(combinations: Seq[Seq[String]]): Future[Unit] =
    val texts =
      for
        statements <- combinations
        // Two subgraphs with one id are not part of this law.
        if statements.count(_.startsWith("subgraph S")) <= 1
        text <- Seq(source("A --> B" +: statements*), source("A --> B" +: "subgraph W" +: statements :+ "end"*))
      yield text
    oneByOne(texts)(text => attempt(faults(text)).map(text -> _)).map: results =>
      val found = results.flatMap((text, result) => result.fold(e => Some(s"${firstLine(e)}\n$text"), identity))
      check(found.isEmpty, s"${found.size} of ${texts.size} texts have a fault. The first ones:\n${found.take(5).mkString("\n")}")

  test("each pair of statements gives the classes of real Mermaid"):
    val statements = Vector(
      "A", "C", "A[x]:::c", "A --> B", "A:::d --> B", "B --> S", "B --> S:::e", "S:::c", "class A c", "class A,B d",
      "class C c", "class S c", "class A,S d", "class A c; class B d", "class A gx-shape-record", "style A fill:#f00",
      "style C fill:#f00", "style S fill:#f00", "subgraph S\nA\nend", "subgraph S\nA:::e\nend", "subgraph S\nclass S c\nA\nend",
      "subgraph S\nsubgraph T\nB\nend\nclass T c\nend", "A[\"first\nclass B c\nlast\"]"
    )
    checkLaw(for first <- statements; second <- statements yield Seq(first, second))

  test("three statements that give a class, in each order, give the classes of real Mermaid"):
    val statements = Vector(
      "A[x]:::c", "A:::d --> B", "B --> S", "B --> S:::e", "S:::c", "class A c", "class A,S d", "class S c",
      "style S fill:#f00", "subgraph S\nA:::e\nend", "subgraph S\nclass S c\nA\nend"
    )
    checkLaw(for first <- statements; second <- statements; third <- statements yield Seq(first, second, third))
