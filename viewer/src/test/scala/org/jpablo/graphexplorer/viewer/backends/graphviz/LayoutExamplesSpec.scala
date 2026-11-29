package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.FreeLayout
import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The gallery has one example for each entry of the Engine list ([[DotExamples.layoutExamples]]).
  *
  * Each example tells a person when to use an engine, so each example must name its entry, set its engine, and draw
  * well with it. The tests draw each example as the app draws it: the extractor reads the text, and the renderer draws
  * the visible graph.
  *
  * The checks throw AssertionError, not munit's `assert`: through the Scala.js test bridge and the sbt client, a munit
  * FailException arrives with no message.
  */
class LayoutExamplesSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  override def munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private def check(condition: Boolean, message: => String): Unit =
    if !condition then throw AssertionError(message)

  /** The label of each entry of the Engine list, in the order of the list, with its engine. Manual has no engine. */
  private val entries: Seq[(String, Option[Layout])] =
    ("Manual", None) +: Layout.valuesWithLabel.toSeq.map((label, engine) => (label, Some(engine)))

  private def examplesOf(label: String): Seq[(String, DotExamples.ExampleSource)] =
    DotExamples.layoutExamples.toSeq.filter((name, _) => name.startsWith(s"$label: "))

  private def textOf(path: String): String =
    BundledExampleSources.byPath.getOrElse(path, throw AssertionError(s"no bundled text for $path"))

  private val manual: (String, DotExamples.ExampleSource) = examplesOf("Manual").head

  private def layoutOf(example: DotExamples.ExampleSource): DiagramLayout =
    val path = example.layout.getOrElse(throw AssertionError(s"${example.path} has no layout file"))
    DiagramLayout.parse(textOf(path)).fold(message => throw AssertionError(s"$path: $message"), identity)

  /** Graphviz estimates the width of a character that is not ASCII (`·`, `→`, `H⁺`) as the width of a space. The
    * browser draws the real glyph, and the examples have room for it.
    */
  private def realWarnings(warnings: String): Seq[String] =
    warnings.split(";").map(_.trim).filter(_.nonEmpty).filterNot(_.contains("non-ASCII character")).toSeq

  /** The pairs of drawn nodes whose boxes overlap by more than one point on each axis. Nodes that only touch (the
    * rectangles of a treemap) do not count.
    */
  private def overlapping(drawn: SvgWithPositions): Seq[(String, String)] =
    val boxes = drawn.nodeSizes.toSeq.sortBy(_._1).flatMap: (id, size) =>
      drawn.nodePositions.get(id).map(p => (id, p.x - size._1 / 2, p.y - size._2 / 2, p.x + size._1 / 2, p.y + size._2 / 2))
    for
      (a, i) <- boxes.zipWithIndex
      b      <- boxes.drop(i + 1)
      if math.min(a._4, b._4) - math.max(a._2, b._2) > 1 && math.min(a._5, b._5) - math.max(a._3, b._3) > 1
    yield (a._1, b._1)

  test("each entry of the Engine list has one example, in the order of the list"):
    val found = entries.map((label, _) => label -> examplesOf(label).map(_._1))
    check(found.forall(_._2.size == 1), s"each entry needs exactly one example: $found")
    check(
      found.flatMap(_._2) == DotExamples.layoutExamples.keys.toList,
      s"the examples are not in the order of the Engine list: ${DotExamples.layoutExamples.keys.toList}"
    )

  test("each example sets the engine of its name, and only the Manual example has a layout file"):
    withGraphvizAsync: graphviz =>
      val extractor = DotExtractor(graphviz)
      Future
        .traverse(entries): (label, engine) =>
          val (name, example) = examplesOf(label).head
          extractor
            .textToGraph(textOf(example.path))
            .map: graph =>
              val layout = graph.elements.graphAttributes.get(Layout.attrId).map(_.toString)
              engine match
                case Some(e) =>
                  check(layout.contains(e.toString), s"$name: the layout attribute is $layout, not $e")
                  check(example.layout.isEmpty, s"$name: an example of an engine has no layout file")
                case None =>
                  check(layoutOf(example).isManual, s"$name: the layout file is not in the manual mode")
        .map(_ => ())

  test("the layout file of the Manual example pins each node, and each bend belongs to an arrow"):
    withGraphvizAsync: graphviz =>
      val (name, example) = manual
      val layout          = layoutOf(example)
      DotExtractor(graphviz)
        .textToGraph(textOf(example.path))
        .map: graph =>
          val ids = graph.nodeIds.map(_.value)
          check((ids -- layout.nodes.keySet).isEmpty, s"$name: no place for ${(ids -- layout.nodes.keySet).toSeq.sorted}")
          check((layout.nodes.keySet -- ids).isEmpty, s"$name: a place for no node: ${(layout.nodes.keySet -- ids).toSeq.sorted}")
          val keys    = FreeLayout.arrowKeys(graph).values.toSet
          val unknown = layout.arrows.keySet -- keys
          check(unknown.isEmpty, s"$name: bends for no arrow: ${unknown.toSeq.sorted}")

  test("the Manual example draws with no nodes that touch and no warning"):
    withGraphvizAsync: graphviz =>
      val (name, example) = manual
      val layout          = layoutOf(example)
      DotExtractor(graphviz)
        .textToGraph(textOf(example.path))
        .map: graph =>
          val drawn = GraphvizRenderer.drawGraph(graphviz, graph.toVisibleGraph(), layout, Map.empty).get
          check(drawn.touching.isEmpty, s"$name: nodes touch: ${drawn.touching}")
          check(drawn.placed.isEmpty, s"$name: the renderer placed nodes with no stored place: ${drawn.placed.keys}")
          check(realWarnings(drawn.warnings).isEmpty, s"$name: ${realWarnings(drawn.warnings).mkString("; ")}")

  test("each example of an engine draws with no overlapping nodes and no warning"):
    withGraphvizAsync: graphviz =>
      val extractor = DotExtractor(graphviz)
      val automatic = entries.collect { case (label, Some(_)) => examplesOf(label).head }
      Future
        .traverse(automatic): (name, example) =>
          extractor
            .textToGraph(textOf(example.path))
            .map: graph =>
              val drawn    = GraphvizRenderer.drawGraph(graphviz, graph.toVisibleGraph(), DiagramLayout.empty, Map.empty).get
              val overlaps = overlapping(drawn)
              val problems = realWarnings(drawn.warnings) ++
                (if overlaps.isEmpty then Nil
                 else Seq(s"${overlaps.size} pairs of nodes overlap, for example ${overlaps.take(3).mkString(", ")}"))
              problems.map(p => s"$name: $p")
        .map: problems =>
          val all = problems.flatten
          check(all.isEmpty, s"${all.size} problems:\n${all.mkString("\n")}")
