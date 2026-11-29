package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.AttributeId
import upickle.default.read

/** A root graph attribute of the source must get to the renderer.
  *
  * The app reads the source as dot_json, then as a [[SimpleGraph]], then as a viewer graph, and it prints the viewer
  * graph again as the DOT text that the renderer draws. `SimpleGraph` has a typed field for each attribute below, so
  * the attribute is not in `extraAttrs`. The reader of the root graph copies only some typed fields. Thus each
  * attribute below was lost before the render, and the setting had no effect. Examples: the root `labeljust` (Title →
  * Align), and `K` of sfdp.
  */
class RootAttributesKeptSpec extends FunSuite:

  /** Each attribute with a typed field in `SimpleGraph` that the root reader did not copy, and a valid value. */
  private val attributes: List[(String, String)] = List(
    "K"                  -> "2",
    "beautify"           -> "true",
    "Damping"            -> "0.5",
    "defaultdist"        -> "3",
    "epsilon"            -> "0.01",
    "esep"               -> "4",
    "diredgeconstraints" -> "true",
    "TBbalance"          -> "min",
    "label_scheme"       -> "1",
    "dpi"                -> "96",
    "landscape"          -> "true",
    "dim"                -> "3",
    "dimen"              -> "3",
    "fontnames"          -> "svg",
    "fontpath"           -> "/tmp",
    "layers"             -> "a:b",
    "layerlistsep"       -> ",",
    "layerselect"        -> "a",
    "layersep"           -> ":",
    "labeljust"          -> "l",
    "nojustify"          -> "true",
    "notranslate"        -> "true",
    "target"             -> "_blank",
    "tooltip"            -> "tip",
    "truecolor"          -> "true",
    "URL"                -> "https://example.com"
  )

  private def viewerGraphOf(name: String, value: String) =
    val source = s"""digraph G { $name="$value"; label="T"; a -> b }"""
    val json   = ScalaGraphviz.structureJson(source).fold(e => fail(s"could not read $source: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  for (name, value) <- attributes do
    test(s"the root attribute $name gets to the viewer graph"):
      val attrs = viewerGraphOf(name, value).elements.graphAttributes
      assertEquals(attrs.get(AttributeId(name)).map(_.toString.stripPrefix("\"").stripSuffix("\"")), Some(value))

    test(s"the root attribute $name gets to the DOT text of the renderer"):
      val text = viewerGraphToText(viewerGraphOf(name, value), omitInternal = true)
      assert(text.contains(s"$name="), s"the text has no $name:\n$text")

end RootAttributesKeptSpec
