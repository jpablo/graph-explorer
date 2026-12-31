package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import upickle.default.read

/** The arrow Style row writes the raw `style` attribute. A choice there must replace the style that the source had,
  * in memory and after a save and a load.
  *
  * Before the fix, an arrow whose source had a style kept that style as style parts. The printer wrote the parts and
  * dropped the raw style, so a save lost the choice, and the canvas and the saved text did not agree.
  */
class ArrowStyleSaveSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def save(g: ViewerGraph): String = viewerGraphToText(g, omitInternal = true)

  private def reload(g: ViewerGraph): ViewerGraph = load(save(g))

  private def styleOf(g: ViewerGraph): Set[String] =
    val attrs = g.arrows.values.head.attributes
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet) ++
      attrs.get(Style.attrId).fold(Set.empty)(_.toString.split(",").map(_.trim).filter(_.nonEmpty).toSet)

  /** A write of only the new style, as `gx set` writes it. */
  private def pickDirect(g: ViewerGraph, style: String): ViewerGraph =
    g.updateAttributes(ElementIds(Set(g.arrows.keys.head)), AttributeUpdates(Map(Style.attrId -> AttrStatus.Single(AttrValue(style)))))

  /** A write as the panel makes it: the row reads all the attributes of the selection through the lens, sets one
    * value, and writes all of them back. So the old style parts come back with the new style.
    */
  private def pickInPanel(g: ViewerGraph, style: String): ViewerGraph =
    val lens    = AttributesOps.elementAttributesUpdates(ElementIds(Set(g.arrows.keys.head)))
    val current = lens.get(g)
    lens.update(g, AttributeUpdates(current.statuses + (Style.attrId -> AttrStatus.Single(AttrValue(style)))))

  private val ways = Seq("direct" -> pickDirect, "panel" -> pickInPanel)

  test("a style from the Style row replaces the style of the source, in the saved text and after a load"):
    for (way, pick) <- ways do
      val bold = pick(load("""digraph G { a -> b [style=dotted] }"""), "bold")
      val text = save(bold)
      assert(text.contains("bold"), s"$way: $text")
      assert(!text.contains("dotted"), s"$way: $text")
      assertEquals(styleOf(reload(bold)), Set("bold"), s"$way: $text")

  test("a style with no fill from the Style row keeps the fill color of an arrow, because Graphviz draws its ends with it"):
    for (way, pick) <- ways do
      val dashed = pick(load("""digraph G { a -> b [style=filled fillcolor=blue] }"""), "dashed")
      val text   = save(dashed) // the printer must not assert
      val loaded = reload(dashed)
      assertEquals(loaded.arrows.values.head.attributes.get(FillColor).map(_.toString), Some("blue"), s"$way: $text")
      assertEquals(styleOf(loaded), Set("dashed"), s"$way: $text")

  test("solid from the Style row removes a dotted style of the source"):
    for (way, pick) <- ways do
      val solid = pick(load("""digraph G { a -> b [style=dotted] }"""), "solid")
      val text  = save(solid)
      assert(!text.contains("dotted"), s"$way: $text")
      assert(!styleOf(reload(solid)).contains("dotted"), s"$way: $text")

  test("under a notation, a style from the Style row replaces the style of the source, also after a load"):
    for (way, pick) <- ways do
      val g    = load("""digraph G { notation="type-hierarchy"; B -> A [kind="instance" style="dashed"] }""")
      val bold = pick(g, "bold")
      assertEquals(styleOf(Notation.drawn(bold)), Set("bold"), s"$way: ${save(Notation.drawn(bold))}")
      assertEquals(styleOf(Notation.drawn(reload(bold))), Set("bold"), s"$way: ${save(bold)}")

  test("a change of an other attribute in the panel keeps the style of the source"):
    val g     = load("""digraph G { a -> b [style=dotted] }""")
    val lens  = AttributesOps.elementAttributesUpdates(ElementIds(Set(g.arrows.keys.head)))
    val red   = lens.update(g, AttributeUpdates(lens.get(g).statuses + (AttributeId("color") -> AttrStatus.Single(AttrValue("red")))))
    assertEquals(styleOf(reload(red)), Set("dotted"), save(red))
