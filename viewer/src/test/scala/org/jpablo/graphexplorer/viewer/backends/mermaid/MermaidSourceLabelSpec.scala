package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.Attributes

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*
import scala.scalajs.js

/** A canvas edit of a Mermaid flowchart keeps the label text of the user.
  *
  * Mermaid cleans each label before it gives it to the app: `List<String>` becomes `List`, and `a < b` becomes
  * `a &lt; b`. A canvas edit prints the whole text from the graph. Thus the graph must hold the label of the source, and
  * not the cleaned label. Mermaid cleans the label again when it draws the printed text, so the drawing stays the same.
  */
class MermaidSourceLabelSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidSourceLabelSpec"

  override val munitTimeout: Duration = 2.minutes

  private def source(statements: String*): String =
    ("flowchart LR" +: statements.map("  " + _)).mkString("", "\n", "\n")

  private def read(text: String): Future[ViewerGraph] = readWithMermaid(text).map(_.get)

  /** The text that a canvas edit writes: the app prints the whole text from the graph. */
  private def textAfterEdit(graph: ViewerGraph): String = MermaidPrinter.graphToText(graph, omitInternal = false)

  /** The HTML of each label that real Mermaid draws. A text that Mermaid does not draw fails the test. */
  private def drawnLabels(text: String): Future[Vector[String]] =
    drawWithMermaid(text).map: drawing =>
      val labels = drawing.get.querySelectorAll(".nodeLabel, .edgeLabel")
      (0 until labels.length).map(i => labels(i).asInstanceOf[js.Dynamic].innerHTML.toString).toVector.sorted

  /** The label of an element in the graph, in the form of the Mermaid text. */
  private def labelOf(attributes: Attributes): Option[String] =
    attributes.values.get(Label.attrId).map(label => MermaidLabelText.fromStored(label.toString))

  private def nodeLabels(graph: ViewerGraph): Map[String, String] =
    graph.nodes.toVector.map((id, node) => id.value -> labelOf(node.attributes).getOrElse(id.value)).toMap

  // ---- each label stays in each position ----------------------------------------------------------------------------

  private val labels = List(
    "List<String>",
    "<T>",
    "Map<K, V> x",
    "Vec<T>::new()",
    "a < b",
    "a < b & c",
    "x <= y",
    "a <script",
    "<b>R&D</b>",
    "<B>x</B>",
    "<b>x",
    "<font color='red'>x</font>",
    "<span style='color:red'>x</span>",
    "<a href='https://e.org' target='_blank'>x</a>",
    "<i class='fa fa-x'></i> y",
    "<custom-tag>x</custom-tag>",
    "<script>x</script>y",
    "<script>x</script>",
    "<!-- note -->x",
    "#lt;T#gt; <U>",
    "&lt;T&gt; <U>",
    "&quot;x&quot;<T>",
    // These labels have no text that Mermaid removes. They must not change.
    "a > b",
    "R&D",
    "#lt;T#gt;",
    "&lt;T&gt;",
    "x<br/>y"
  )

  private val positions: List[(String, String => String)] = List(
    "a node at the start of a line" -> (label => source(s"A[\"$label\"]")),
    "a node after an arrow"         -> (label => source(s"B --> A[\"$label\"]")),
    "a link label in pipes"         -> (label => source(s"B -->|\"$label\"| C")),
    "a link label in the arrow"     -> (label => source(s"B -- \"$label\" --> C")),
    "a subgraph title"              -> (label => source(s"subgraph one [\"$label\"]", "  C", "end"))
  )

  /** The reasons why `label` does not survive a canvas edit in `text`. */
  private def faults(label: String, text: String): Future[List[String]] =
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnLabels(text)
      after  <- drawnLabels(edited)
    yield
      List(
        Option.when(!edited.contains(label))(s"${literal(label)}: the text after an edit is ${literal(edited)}"),
        Option.when(before != after)(s"${literal(label)}: Mermaid draws $before before the edit, and $after after the edit")
      ).flatten

  for (position, textOf) <- positions do
    test(s"a canvas edit keeps the text and the drawing of $position"):
      oneByOne(labels)(label => faults(label, textOf(label))).map: results =>
        val all = results.flatten
        check(all.isEmpty, s"${all.size} faults in ${labels.size} labels:\n${all.mkString("\n")}")

  // The app writes each line break as `<br/>`. The other text of the label stays.
  test("a label with a line break keeps its other text, and the line break is <br/>"):
    val text = source("B --> A[\"List<String><br>x < y\"]")
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnLabels(text)
      after  <- drawnLabels(edited)
    yield
      check(edited.contains("List<String><br/>x < y"), s"the text after an edit:\n$edited")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit")

  // ---- the label of a node comes from its last declaration ----------------------------------------------------------

  private def nodesOf(statements: String*)(expected: (String, String)*)(using munit.Location): Unit =
    test(s"${statements.map(literal).mkString(", then ")} gives ${expected.toMap}"):
      val text = source(statements*)
      for
        graph  <- read(text)
        edited  = textAfterEdit(graph)
        again  <- read(edited)
        before <- drawnLabels(text)
        after  <- drawnLabels(edited)
      yield
        val found = nodeLabels(graph).filter((id, _) => expected.toMap.contains(id))
        check(found == expected.toMap, s"the graph has $found")
        check(nodeLabels(again) == nodeLabels(graph), s"after an edit, the graph has ${nodeLabels(again)}. The text:\n$edited")
        check(before == after, s"Mermaid draws $before before the edit, and $after after the edit")

  nodesOf("A[\"<X>\"]", "B --> A[\"v<T>\"]")("A" -> "v<T>")
  nodesOf("A[\"v<T>\"]", "B --> A[\"<X>\"]")("A" -> "<X>")
  nodesOf("A[\"v<T>\"]", "B --> A")("A" -> "v<T>")
  nodesOf("A[\"v<T>\"]", "B --> A[x]")("A" -> "x")
  nodesOf("A[\"v<T>\"]", "B --> A[A]")("A" -> "A")
  nodesOf("A[\"v<T>\"]", "A@{ shape: circle }")("A" -> "v<T>")
  nodesOf("A[\"v<T>\"]", "A@{ label: \"w<U>\" }")("A" -> "w<U>")
  nodesOf("A@{ label: \"w<U>\" }", "A[\"v<T>\"]")("A" -> "v<T>")
  nodesOf("P --> A[\"v<T>\"] & Q[\"q<U>\"] --> R[\"r<V>\"]; S[\"s<W>\"]")(
    "A" -> "v<T>",
    "Q" -> "q<U>",
    "R" -> "r<V>",
    "S" -> "s<W>"
  )
  nodesOf("A(\"a<T>\")", "B{\"b<T>\"}", "C((\"c<T>\"))", "D[(\"d<T>\")]", "E{{\"e<T>\"}}")(
    "A" -> "a<T>",
    "B" -> "b<T>",
    "C" -> "c<T>",
    "D" -> "d<T>",
    "E" -> "e<T>"
  )

  // The last label is empty, so the second read must not bring back the label `v<T>`. This test reads only the graph.
  // `MermaidEmptyLabelSpec` checks that a canvas edit keeps an empty label.
  test("an empty last label replaces a label that Mermaid cleans"):
    read(source("A[\"v<T>\"]", "B --> A[\" \"]")).map: graph =>
      check(nodeLabels(graph)("A").isEmpty, s"the graph has ${nodeLabels(graph)}")

  // ---- links and subgraphs ------------------------------------------------------------------------------------------

  test("each link between the same two nodes keeps its own label"):
    val text = source("A -- x<T> --> B", "A --> B", "A -->|\"y<U>\"| B", "B --> A")
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnLabels(text)
      after  <- drawnLabels(edited)
    yield
      val found = graph.arrows.values.toVector.map(arrow => labelOf(arrow.attributes).getOrElse(""))
      check(found == Vector("x<T>", "", "y<U>", ""), s"the links have the labels $found")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit. The text:\n$edited")

  test("each subgraph keeps its own title, also a subgraph in a subgraph"):
    val text = source(
      "subgraph one [\"o<T>\"]",
      "  subgraph two [\"t<U>\"]",
      "    A",
      "  end",
      "  B",
      "end",
      "subgraph three [plain]",
      "  C",
      "end"
    )
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnLabels(text)
      after  <- drawnLabels(edited)
    yield
      val found = graph.groups.toVector.flatMap((id, group) => labelOf(group.attributes).map(id.value -> _)).toMap
      for (id, title) <- List("one" -> "o<T>", "two" -> "t<U>", "three" -> "plain") do
        check(found.get(id).contains(title), s"the title of $id is not $title: $found")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit. The text:\n$edited")

  // ---- the tooltip of a `click` line ---------------------------------------------------------------------------------

  /** Mermaid removes all the text of these tooltips, and then it draws no tooltip. */
  private val tooltipsWithNoDrawing = List("<T>", "<script>x</script>")

  private val tooltips = tooltipsWithNoDrawing ++ List(
    "List<T>",
    "a < b",
    "x<br/>y",
    "x<br>y",
    "it's <T>",
    "<i class='fa fa-x'></i> y",
    // Mermaid changes `#lt;` into an internal code before it parses.
    "#lt;T#gt;",
    "#lt;T#gt; <U>",
    "#quot;x#quot; <T>",
    "a #58; b",
    // These tooltips have no text that Mermaid removes. They must not change.
    "<b>x</b>",
    "a &lt; b",
    "a > b",
    "R&D"
  )

  /** The tooltip of each drawn node. Mermaid writes a tooltip in the `title` of the node. */
  private def drawnTooltips(text: String): Future[Vector[String]] =
    drawWithMermaid(text).map: drawing =>
      val nodes = drawing.get.querySelectorAll("[title]")
      (0 until nodes.length).map(i => nodes(i).getAttribute("title")).toVector

  test("a canvas edit keeps the text and the drawing of a tooltip"):
    oneByOne(tooltips): tooltip =>
      val line = s"click A href \"https://e.org\" \"$tooltip\""
      val text = source("A --> B", line)
      for
        graph  <- read(text)
        edited  = textAfterEdit(graph)
        before <- drawnTooltips(text)
        after  <- drawnTooltips(edited)
      yield
        List(
          Option.when(!edited.contains(line))(s"${literal(tooltip)}: the text after an edit is ${literal(edited)}"),
          Option.when(before != after)(s"${literal(tooltip)}: Mermaid draws $before before the edit, and $after after the edit"),
          Option.when(before.isEmpty != tooltipsWithNoDrawing.contains(tooltip))(s"${literal(tooltip)}: Mermaid draws $before")
        ).flatten
    .map: results =>
      val all = results.flatten
      check(all.isEmpty, s"${all.size} faults in ${tooltips.size} tooltips:\n${all.mkString("\n")}")

  test("each node keeps its own tooltip"):
    val text = source("A[\"a<T>\"] --> B --> C", "click A href \"https://a.org\" \"x<T>\"", "click B href \"https://b.org\"", "click C href \"https://c.org\" \"y<U>\" _blank")
    read(text).map: graph =>
      val edited = textAfterEdit(graph)
      for line <- List("click A href \"https://a.org\" \"x<T>\"\n", "click B href \"https://b.org\"\n", "click C href \"https://c.org\" \"y<U>\" _blank\n") do
        check(edited.contains(line), s"the text after an edit does not have ${literal(line)}:\n$edited")

  // ---- the other facts of the diagram stay --------------------------------------------------------------------------

  // The source labels need a second parse. Mermaid keeps some facts, such as the title, in one global place.
  test("the title, the classes, the links and the directions stay in a text with a cleaned label"):
    def text(label: String) =
      s"""---
         |title: The title
         |---
         |flowchart LR
         |  accTitle: For a reader
         |  A["$label"]:::hot --> B
         |  subgraph one [Group]
         |    direction TB
         |    B
         |  end
         |  classDef hot fill:#f00
         |  click A href "https://e.org" "A tip"
         |""".stripMargin
    for
      plain   <- read(text("List"))
      cleaned <- read(text("List<String>"))
    yield same(
      textAfterEdit(cleaned),
      // The printer puts a label with a `<` in quotes.
      textAfterEdit(plain).replace("[List]", "[\"List<String>\"]"),
      "only the label changes"
    )

  // Mermaid keeps the database of the last parse. A text with no `<` comes after a text with a `<`.
  test("a read does not change the next read"):
    for
      _     <- read(source("A[\"x<T>\"]", "B[\"y<T>\"]"))
      after <- read(source("A[plain] --> C"))
    yield same(nodeLabels(after), Map("A" -> "plain", "C" -> "C"))
