package org.jpablo.graphexplorer.viewer.components.selection

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, Renderer}
import org.jpablo.graphexplorer.viewer.backends.graphviz.{BundledExampleSources, DotExamples, Graphviz, GraphvizRenderer}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidRenderer
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The index of the selectable elements of one svg. */
class ElementIndexSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  override def munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private def check(condition: Boolean, clue: => String): Unit = if !condition then throw AssertionError(clue)

  private val dot     = "digraph G { subgraph cluster_x { a; b } a -> b; a -> b; b -> b; b -> c }"
  private val mermaid = "flowchart LR\n  subgraph x\n    a --> b\n  end\n  a --> b\n  b --> b\n  b --> c"

  private def withSvg(renderer: Renderer, source: String)(body: dom.svg.SVG => Unit): Future[Unit] =
    renderer.textToSvg(source).map: rendered =>
      val svg = rendered.svg.ref
      dom.document.body.appendChild(svg)
      try body(svg)
      finally svg.remove()

  private def renderers: Future[List[(Renderer, String)]] =
    TestHelpers.sharedGraphviz.map(g => List(GraphvizRenderer(g) -> layoutText(g, dot), MermaidRenderer() -> mermaid))

  /** The text that the app gives to Graphviz: it gives each element an id of its own, so that a search can find it. */
  private def layoutText(graphviz: Graphviz, dot: String): String =
    ViewerGraph.viewerGraphToText(simplegraph.toViewerGraph(graphviz.textToSimpleGraph(dot).get), omitInternal = false)

  private def forEachLanguage(body: (Renderer, dom.svg.SVG) => Unit): Future[Unit] =
    renderers.flatMap(_.foldLeft(Future.unit)((done, next) =>
      done.flatMap(_ => withSvg(next._1, next._2)(body(next._1, _)))
    ))

  test("the index gives all the elements of several ids, in the order of the document"):
    forEachLanguage: (renderer, svg) =>
      val elements = SelectableElement.findAll(svg, renderer.selectionStrategy)
      val index    = ElementIndex(elements)
      val ids      = elements.map(_.elementId).toSet
      check(ids.size == 8, s"precondition: the svg has three nodes, a group and four arrows: $ids")
      check(index.find(ElementIds(ids)).map(_.ref).corresponds(elements.map(_.ref))(_ eq _), s"all of $ids")
      for some <- ids.subsets(2) do
        val expected = elements.filter(e => some.contains(e.elementId)).map(_.ref)
        check(index.find(ElementIds(some)).map(_.ref).corresponds(expected)(_ eq _), s"$some")
      check(index.find(ElementIds()).isEmpty, "no id")
      check(index.find(ElementIds.from(NodeId("not in the drawing"))).isEmpty, "an id that the svg does not have")

  /** The problems of the index of one svg: it must find what a search of the svg finds. */
  private def compareWithSearch(name: String, renderer: Renderer, svg: dom.svg.SVG): List[String] =
    val elements = SelectableElement.findAll(svg, renderer.selectionStrategy)
    val index    = ElementIndex(elements)
    elements.map(_.elementId).distinct.toList.flatMap: id =>
      val searched = SelectableElement.query(svg, ElementIds(Set(id)), renderer.selectionStrategy).map(_.ref)
      val found    = index.find(ElementIds(Set(id))).map(_.ref)
      Option.when(!found.corresponds(searched)(_ eq _)):
        s"$name: the index gives ${found.size} elements for $id, and a search gives ${searched.size}"

  test("for each element of each bundled example, the index finds what a search of the svg finds"):
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val runs = DotExamples.examples.toList.flatMap: (name, example) =>
        val source = BundledExampleSources.byPath(example.path)
        example.format match
          case DiagramFormat.DOT      => Some((name, GraphvizRenderer(graphviz), layoutText(graphviz, source)))
          case DiagramFormat.Mermaid  => Some((name, MermaidRenderer(), source))
          case DiagramFormat.PlantUML => None
      // One example after the other: Mermaid renders one diagram at a time.
      runs
        .foldLeft(Future.successful(List.empty[String])): (done, run) =>
          val (name, renderer, source) = run
          for
            before   <- done
            problems <- renderer.textToSvg(source).map: rendered =>
                          val svg = rendered.svg.ref
                          dom.document.body.appendChild(svg)
                          try compareWithSearch(name, renderer, svg)
                          finally svg.remove()
          yield before ++ problems
        .map(problems => check(problems.isEmpty, s"${problems.size} problems:\n${problems.take(40).mkString("\n")}"))

  test("an exit ghost of a layout transition is not in the index"):
    forEachLanguage: (renderer, svg) =>
      val node  = svg.querySelector("g.node")
      val ghost = node.cloneNode(true).asInstanceOf[dom.Element]
      // `LayoutTransition.start` makes a ghost in this way.
      ghost.removeAttribute("id")
      ghost.classList.add(SelectableElement.exitGhostClass)
      node.parentNode.appendChild(ghost)
      val index = ElementIndex(SelectableElement.findAll(svg, renderer.selectionStrategy))
      check(index.all.forall(e => !(e.ref eq ghost)), "the index has the ghost")
      val id = index.all.find(_.ref eq node).map(_.elementId).getOrElse(throw AssertionError("the index lost the node"))
      check(index.find(ElementIds(Set(id))).map(_.ref).corresponds(List(node))(_ eq _), s"the elements of $id")

end ElementIndexSpec
