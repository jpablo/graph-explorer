package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidStateDescriptionsAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Attributes, GroupId, NodeId}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*
import scala.scalajs.js

/** A canvas edit of a state diagram keeps the text of the user.
  *
  * `StateDB` cleans each text before it stores the states and the transitions that the app reads: `List<String>` becomes
  * `List`, and `a < b` becomes `a &lt; b`. A canvas edit prints the whole text from the graph. Thus the graph must hold
  * the text of the source. Mermaid cleans the text again when it draws, so the drawing stays the same.
  */
class StateDiagramSourceTextSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "StateDiagramSourceTextSpec"

  override val munitTimeout: Duration = 2.minutes

  private def source(statements: String*): String =
    ("stateDiagram-v2" +: statements.map("  " + _)).mkString("", "\n", "\n")

  private def read(text: String): Future[ViewerGraph] = readWithMermaid(text).map(_.get)

  /** The text that a canvas edit writes: the app prints the whole text from the graph. */
  private def textAfterEdit(graph: ViewerGraph): String = MermaidPrinter.graphToText(graph, omitInternal = false)

  /** The HTML of each text that real Mermaid draws. A diagram that Mermaid does not draw fails the test. */
  private def drawnTexts(text: String): Future[Vector[String]] =
    drawWithMermaid(text).map: drawing =>
      val texts = drawing.get.querySelectorAll("foreignObject, text")
      (0 until texts.length).map(i => texts(i).asInstanceOf[js.Dynamic].innerHTML.toString).toVector.sorted

  private def labelOf(attributes: Attributes): Option[String] =
    attributes.values.get(Label.attrId).map(label => MermaidLabelText.fromStored(label.toString))

  private def stateLabel(graph: ViewerGraph, id: String): Option[String] = labelOf(graph.nodes(NodeId(id)).attributes)

  private def compositeLabel(graph: ViewerGraph, id: String): Option[String] = labelOf(graph.groups(GroupId(id)).attributes)

  private def descriptions(graph: ViewerGraph, id: String): Vector[String] =
    graph.nodes(NodeId(id)).attributes.values.get(MermaidStateDescriptionsAttr).toVector.flatMap(_.toString.split("\n"))

  /** The label of each transition with the ends `from` and `to`, in the order of the source. */
  private def transitionLabels(graph: ViewerGraph, from: String, to: String): Vector[String] =
    graph.arrows.values.toVector
      .filter(arrow => arrow.source == NodeId(from) && arrow.target == NodeId(to))
      .sortBy(_.seq)
      .map(arrow => labelOf(arrow.attributes).getOrElse(""))

  private def count(text: String, part: String): Int =
    Iterator.iterate(text.indexOf(part))(at => text.indexOf(part, at + part.length)).takeWhile(_ >= 0).size

  // ---- each text stays in each position ------------------------------------------------------------------------------

  private val labels = List(
    "List<String>",
    "<T>",
    "Map<K, V> x",
    "a < b",
    "a < b & c",
    "x <= y",
    "a <script",
    "<b>R&D</b>",
    "<B>x</B>",
    "<b>x",
    "<font color='red'>x</font>",
    "<i class='fa fa-x'></i> y",
    "<custom-tag>x</custom-tag>",
    "<script>x</script>y",
    "<script>x</script>",
    "<!-- note -->x",
    "a \\n <T>",
    // Mermaid changes `#lt;` into an internal code before it parses.
    "#lt;T#gt;",
    "#lt;T#gt; <U>",
    // These texts have nothing that Mermaid removes. They must not change.
    "a > b",
    "R&D",
    "x<br/>y"
  )

  /** A text after a `:` ends at the next `:` or `;`. Thus these labels can only be in quotes. */
  private val labelsInQuotes = labels ++ List(
    "Vec<T>::new()",
    "<span style='color:red'>x</span>",
    "<a href='https://e.org' target='_blank'>x</a>",
    "&lt;T&gt;",
    "&lt;T&gt; <U>"
  )

  private val positions: List[(String, List[String], String => String)] = List(
    ("a state in quotes", labelsInQuotes, label => source(s"state \"$label\" as s1", "s1 --> s2")),
    ("a state after a colon", labels, label => source(s"s1 : $label", "s1 --> s2")),
    ("an extra description", labels, label => source("s1 : first", s"s1 : $label", "s1 --> s2")),
    ("a transition", labels, label => source(s"s1 --> s2 : $label")),
    ("a composite state", labelsInQuotes, label => source(s"state \"$label\" as c {", "  a --> b", "}")),
    (
      "the states and the transitions in a composite state",
      labels,
      label => source("state c {", s"  a : $label", s"  [*] --> a : $label", s"  a --> b : $label", "}")
    )
  )

  /** The reasons why `label` does not survive a canvas edit in `text`. */
  private def faults(label: String, text: String): Future[List[String]] =
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnTexts(text)
      after  <- drawnTexts(edited)
    yield
      List(
        Option.when(count(edited, label) != count(text, label))(
          s"${literal(label)}: the text after an edit is ${literal(edited)}"
        ),
        Option.when(before != after)(s"${literal(label)}: Mermaid draws $before before the edit, and $after after the edit")
      ).flatten

  for (position, texts, textOf) <- positions do
    test(s"a canvas edit keeps the text and the drawing of $position"):
      oneByOne(texts)(label => faults(label, textOf(label))).map: results =>
        val all = results.flatten
        check(all.isEmpty, s"${all.size} faults in ${texts.size} labels:\n${all.mkString("\n")}")

  // The app writes each line break as `<br/>`. The other text of the label stays.
  test("a text with a line break keeps its other text, and the line break is <br/>"):
    val text = source("s1 --> s2 : List<String><br>x < y")
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnTexts(text)
      after  <- drawnTexts(edited)
    yield
      check(edited.contains("List<String><br/>x < y"), s"the text after an edit:\n$edited")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit")

  // ---- each text belongs to its own state or transition ---------------------------------------------------------------

  /** The graph of `text`, after a check that an edit changes neither the graph texts nor the drawing. */
  private def stableGraph(text: String): Future[ViewerGraph] =
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      again  <- read(edited)
      before <- drawnTexts(text)
      after  <- drawnTexts(edited)
    yield
      def texts(g: ViewerGraph) =
        (
          g.nodes.toVector.map((id, node) => (id.value, labelOf(node.attributes), descriptions(g, id.value))).sortBy(_._1),
          g.groups.toVector.map((id, group) => (id.value, labelOf(group.attributes))).sortBy(_._1),
          g.arrows.toVector.map((id, arrow) => (id.value, labelOf(arrow.attributes))).sortBy(_._1)
        )
      check(texts(graph) == texts(again), s"the graph has ${texts(graph)}, and ${texts(again)} after an edit. The text:\n$edited")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit. The text:\n$edited")
      graph

  test("the first description is the label, and the order of the other descriptions stays"):
    stableGraph(source("s1 : a<A>", "s1 --> s2", "s1 : b<B>", "state \"c<C>\" as s1", "s1 : plain")).map: graph =>
      same(stateLabel(graph, "s1"), Some("a<A>"), "the label")
      same(descriptions(graph, "s1"), Vector("b<B>", "c<C>", "plain"), "the descriptions")

  test("a label in quotes with a text after the id gives two descriptions"):
    read(source("state \"a<A>\" as s1 : b<B>", "s1 : c<C>")).map: graph =>
      same(stateLabel(graph, "s1"), Some("a<A>"), "the label")
      same(descriptions(graph, "s1").map(_.trim), Vector("b<B>", "c<C>"), "the descriptions")

  test("a composite state keeps the label that comes before its block"):
    stableGraph(source("c : x<T>", "state c {", "  a : y<U>", "  state \"z<V>\" as d {", "    b : w<W>", "  }", "}")).map: graph =>
      same(compositeLabel(graph, "c"), Some("x<T>"), "the label of c")
      same(compositeLabel(graph, "d"), Some("z<V>"), "the label of d")
      same(stateLabel(graph, "a"), Some("y<U>"), "the label of a")
      same(stateLabel(graph, "b"), Some("w<W>"), "the label of b")

  test("each transition between the same two states keeps its own label"):
    stableGraph(source("a --> b : x<T>", "a --> b", "b --> a : back<B>", "a --> b : y<U>", "a --> a : self<S>")).map: graph =>
      same(transitionLabels(graph, "a", "b"), Vector("x<T>", "", "y<U>"), "the transitions a --> b")
      same(transitionLabels(graph, "b", "a"), Vector("back<B>"), "the transition b --> a")
      same(transitionLabels(graph, "a", "a"), Vector("self<S>"), "the transition a --> a")

  // `[*]` gets an id from Mermaid. A note is an edge in the layout of Mermaid, and the graph has no notes.
  test("a start state, an end state, a fork and a note do not move the label of a transition"):
    read(
      source(
        "state f <<fork>>",
        "[*] --> f : one<1>",
        "note right of a : a note <N>",
        "f --> a : two<2>",
        "note left of a",
        "  more <M>",
        "end note",
        "a --> [*] : three<3>",
        "a : label<A>"
      )
    ).map: graph =>
      same(transitionLabels(graph, "root_start", "f"), Vector("one<1>"), "the transition to the fork")
      same(transitionLabels(graph, "f", "a"), Vector("two<2>"), "the transition from the fork")
      same(transitionLabels(graph, "a", "root_end"), Vector("three<3>"), "the transition to the end")
      same(stateLabel(graph, "a"), Some("label<A>"), "the label of a")

  // Mermaid makes a copy of the statements of each region, and the last region has a random id.
  test("each concurrent region keeps its texts"):
    read(
      source("state c {", "  [*] --> a : one<1>", "  a : x<A>", "  --", "  [*] --> b : two<2>", "  b : y<B>", "  --", "  d : z<D>", "  d --> e : three<3>", "}")
    ).map: graph =>
      same(transitionLabels(graph, "c_start", "a"), Vector("one<1>"), "the transition in region 1")
      same(transitionLabels(graph, "c_start", "b"), Vector("two<2>"), "the transition in region 2")
      same(transitionLabels(graph, "d", "e"), Vector("three<3>"), "the transition in region 3")
      same(List("a", "b", "d").map(stateLabel(graph, _)), List(Some("x<A>"), Some("y<B>"), Some("z<D>")), "the labels")

  // A state with no text shows its id, and Mermaid cleans the id too. The printer makes a correct id, and the label keeps the text.
  test("a state id that looks like a tag keeps its text"):
    val text = source("List<String> --> B", "B --> Map<K>", "Map<K> : desc<T>")
    for
      graph  <- read(text)
      edited  = textAfterEdit(graph)
      before <- drawnTexts(text)
      after  <- drawnTexts(edited)
    yield
      for part <- List("state \"List<String>\" as List_String_", "state \"Map<K>\" as Map_K_", "Map_K_ : desc<T>") do
        check(edited.contains(part), s"the text after an edit does not have $part:\n$edited")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit")

  // Mermaid makes this id empty. Then the first description takes the place of the id.
  test("a state id that is only a tag gives its place to the first description"):
    val text = source("<T> --> B : x<Y>", "<T> : desc<U>", "<T> : more<V>")
    for
      graph  <- read(text)
      before <- drawnTexts(text)
      after  <- drawnTexts(textAfterEdit(graph))
    yield
      same(stateLabel(graph, "<T>"), Some("desc<U>"), "the label")
      same(descriptions(graph, "<T>"), Vector("more<V>"), "the other description")
      same(transitionLabels(graph, "<T>", "B"), Vector("x<Y>"), "the transition")
      check(before == after, s"Mermaid draws $before before the edit, and $after after the edit")

  // ---- the other facts of the diagram stay ----------------------------------------------------------------------------

  // Mermaid keeps the title in one global place, and a new `StateDB` clears that place.
  test("the title, the direction, the classes and the styles stay in a text with a cleaned label"):
    def text(label: String) =
      s"""---
         |title: The title <T>
         |---
         |stateDiagram-v2
         |  accTitle: For a reader
         |  direction LR
         |  state "$label" as a
         |  a --> b : $label
         |  classDef hot fill:#f00
         |  class a hot
         |  style b fill:#0f0
         |""".stripMargin
    for
      plain   <- read(text("List"))
      cleaned <- read(text("List<String>"))
    yield
      check(textAfterEdit(plain).contains("title: \"The title <T>\""), s"precondition: the title is in\n${textAfterEdit(plain)}")
      same(textAfterEdit(cleaned), textAfterEdit(plain).replace("List", "List<String>"), "only the labels change")

  test("a read does not change the next read"):
    for
      _     <- read(source("a : x<T>", "a --> b : y<T>"))
      after <- read(source("a : plain", "a --> c : text"))
    yield
      same(stateLabel(after, "a"), Some("plain"), "the label of a")
      same(transitionLabels(after, "a", "c"), Vector("text"), "the transition")
      same(after.nodeIds.map(_.value).toSet, Set("a", "c"), "the states")
