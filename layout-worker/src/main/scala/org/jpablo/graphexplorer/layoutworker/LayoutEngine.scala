package org.jpablo.graphexplorer.layoutworker

import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.graphviz.html.ImageDim

/** The layout of a DOT text by viz-js. The page has one viz-js instance for all its layouts. The worker has a new
  * instance for each layout (see [[LayoutWorkerMain]]).
  */
trait VizLayout:
  def renderFormats(dot: String, formats: Seq[String], images: ImageDim.Table): LayoutOutputs

/** The dispatch of a layout to its engine. The page (the inline form) and the worker use this one rule.
  *
  * The pure-Scala backend implements **only** the `dot` layout engine (byte-exact vs viz-js — see graphviz PORT.md;
  * `CorpusByteExactSpec`/`DifferentialSpec`/`ShapeCatalogSpec` are the guard), so it renders every `dot`/unset
  * graph. The other Graphviz engines (`neato`/`fdp`/`sfdp`/`twopi`/`circo`/`osage`/`patchwork`) are **not** ported
  * and are delegated to viz-js, which reads the `layout` attribute itself. The engine is decided from the graph
  * `layout` attribute ([[LayoutEngineChoice.of]]).
  *
  * The `dot` path has no viz-js fallback on purpose: a hard failure there is a port bug we want visible (it surfaces
  * to the `Try`-wrapped callers), not silently masked.
  */
object LayoutEngine:

  /** The layout of `request` by its engine. `viz` is read only for an engine other than `dot`. */
  def render(request: LayoutRequest, viz: => VizLayout): LayoutOutputs =
    request.engine match
      case LayoutEngineChoice.Dot =>
        val r = ScalaGraphviz.renderFormats(request.dot, request.formats, request.images)
        LayoutOutputs(r.status, r.output, r.errors.map(_.message).mkString("; "))
      case LayoutEngineChoice.Viz =>
        val r = viz.renderFormats(FixedWidthFonts.toViz(request.dot), request.formats, request.images)
        r.copy(output = r.output.map((format, text) => format -> FixedWidthFonts.fromViz(text)), errors = FixedWidthFonts.fromViz(r.errors))
