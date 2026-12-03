package org.jpablo.graphexplorer.viewer.backends.plantuml

import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, Printer}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

/** The printer of the PlantUML language. It writes only the empty diagram.
  *
  * The app has no graph of a PlantUML source (M.17), so a canvas edit never prints a PlantUML source: the graph is
  * never in sync with the text. Two callers still ask for this printer. The view prints the visible graph in the
  * language of the source, and the source of an empty diagram changes to the empty source of a new language. For
  * both, the empty diagram is the correct text. A printer of the elements of a graph comes with the hub (M.16).
  */
object PlantUmlPrinter extends Printer:

  val emptyDiagram: String = "@startuml\n@enduml\n"

  override def format: DiagramFormat = DiagramFormat.PlantUML

  override def graphToText(graph: ViewerGraph, omitInternal: Boolean): String = emptyDiagram
