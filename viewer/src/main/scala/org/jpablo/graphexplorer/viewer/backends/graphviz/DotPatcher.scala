package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.patch.{DotPatches, Fallback, Planned}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, Patcher}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.util.Try

/** The patcher of a DOT source: the planner of design D2 (`DotPatches`), which `gx set` also uses.
  *
  * The planner parses the patched text and compares it with the edited graph (law L1). Here the parse is the parse of
  * the viewer (`DotExtractor.parseNow`). Thus the patched text agrees with the edit in the parse that the viewer uses
  * for the next edit of the text.
  */
final class DotPatcher(parse: String => Try[ViewerGraph]) extends Patcher:

  override def format: DiagramFormat = DiagramFormat.DOT

  override def patch(text: String, before: ViewerGraph, after: ViewerGraph): Either[Fallback, Planned] =
    DotPatches.plan(text, before, after, check)

  private def check(text: String): Either[String, ViewerGraph] =
    parse(text).toEither.left.map(e => Option(e.getMessage).getOrElse(e.toString))
