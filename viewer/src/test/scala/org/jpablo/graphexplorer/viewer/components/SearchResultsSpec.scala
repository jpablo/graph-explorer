package org.jpablo.graphexplorer.viewer.components

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.SearchResults.{rank, words}
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.library.{KnownFolders, ShownFile}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import upickle.default.read
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** What the command window shows for a search term ([[SearchResults]]). */
class SearchResultsSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message.
  private def same[A](obtained: A, expected: A, clue: String)(using CanEqual[A, A]): Unit =
    if obtained != expected then throw AssertionError(s"[SearchResultsSpec] $clue: obtained $obtained, expected $expected")

  private def rankOf(term: String, text: String, more: String = "") = rank(words(term), text, more)

  test("the start of the text is the best match, then the start of a word, then a part of a word, then the other text"):
    same(rankOf("sel", "Select all"), Some(0), "the start of the text")
    same(rankOf("all", "Select all"), Some(1), "the start of a word")
    same(rankOf("elec", "Select all"), Some(2), "a part of a word")
    same(rankOf("select", "Duplicate", "Selection"), Some(3), "the other text")
    same(rankOf("zoom", "Select all", "Selection"), None, "no match")

  test("the words of a search can be in any order, and each one must match"):
    same(rankOf("all sel", "Select all"), Some(1), "the other order")
    same(rankOf("select zoom", "Select all"), None, "one word with no match")
    same(rankOf("  SELECT   all ", "Select all"), Some(0), "more spaces and capital letters")

  test("a word can start after a sign that is not a letter"):
    same(rankOf("list", "java.util.List"), Some(1), "after a point")
    same(rankOf("été", "L'été"), Some(1), "a letter with an accent")

  private def graphOf(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => throw AssertionError(s"could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  private def noCommands = List.empty[(String, List[Command[Any]])]

  private def found(graph: ViewerGraph, term: String, diagrams: => List[SearchableDiagram] = Nil) =
    SearchResults.of(term, noCommands, ElementIndex(graph), ElementIds(Set.empty), diagrams)

  private def labels(group: ResultGroup): List[String] = group.results.map:
    case SearchResult.OfCommand(command, _) => command.shortLabel
    case SearchResult.OfElement(element, _) => element.label
    case SearchResult.OfDiagram(diagram)    => diagram.name

  test("the elements are at most seven, and the group knows the number of all matches"):
    val graph = graphOf((1 to 12).map(n => s"node$n;").mkString("digraph { ", " ", " }"))
    val group = found(graph, "node").head
    same(group.title, "Elements", "the title")
    same((group.results.size, group.total), (SearchResults.shownElements, 12), "the size and the total")

  test("the search reads the id of an element with a different label"):
    val graph = graphOf("digraph { srv [label=\"Order service\"]; b }")
    same(found(graph, "srv").flatMap(labels), List("Order service"), "the results")

  test("the window reads the diagrams only for a term"):
    val graph = graphOf("digraph { a }")
    var reads = 0
    def diagrams =
      reads += 1
      List(SearchableDiagram(DiagramId("d1"), "Orders"), SearchableDiagram(DiagramId("d2"), "Stock orders"))
    same(found(graph, "  ", diagrams), Nil, "no term")
    same(reads, 0, "the number of reads with no term")
    same(found(graph, "ord", diagrams).flatMap(labels), List("Orders", "Stock orders"), "the diagrams")

  test("the search reads the folder and the file name of a diagram, after its name"):
    val folders = KnownFolders(Some("/home/me/diagrams"), Some("/home/me"))
    def diagram(name: String, path: String) =
      SearchableDiagram(DiagramId(path), name, Some(ShownFile.of(path, folders)))
    val diagrams = List(
      diagram("Order flow", "/home/me/diagrams/demo/orders.dot"),
      diagram("Order flow", "/home/me/work/orders-v2.dot"),
      diagram("Demo of a queue", "/home/me/diagrams/queue.dot")
    )
    def paths(term: String) =
      found(graphOf("digraph { a }"), term, diagrams).flatMap(_.results).collect { case SearchResult.OfDiagram(d) => d.file.map(_.text) }.flatten
    same(paths("demo/orders"), List("demo/orders.dot"), "a folder and a part of the file name")
    same(paths("orders-v2.dot"), List("~/work/orders-v2.dot"), "the file name")
    same(paths("demo"), List("queue.dot", "demo/orders.dot"), "a name is a better match than a path")
    same(paths("home"), Nil, "the full path, which the row does not show")
