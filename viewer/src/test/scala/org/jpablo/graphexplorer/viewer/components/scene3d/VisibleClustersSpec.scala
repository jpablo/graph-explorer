package org.jpablo.graphexplorer.viewer.components.scene3d

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId
import upickle.default.read

/** The groups that the 3D view draws a hull for.
  *
  * The 3D view took a group with the id `G` for the root graph, and drew no hull for it. A DOT cluster `cluster_G` has
  * the group id `G`.
  */
class VisibleClustersSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "VisibleClustersSpec"

  private def graphOf(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  /** The clusters of `dot`, in the order of the group ids. */
  private def clusters(dot: String): Vector[Vector[String]] =
    val g = graphOf(dot)
    GraphScene3D.visibleClusters(g, g.nodes.keys.toVector).map(_.map(_.value))

  test("a group with the id G has a cluster, as each other group"):
    same(
      clusters("digraph web { subgraph cluster_G { a; b } subgraph cluster_H { c; d } e -> a }"),
      Vector(Vector("a", "b"), Vector("c", "d"))
    )

  test("a group with one visible node has no cluster"):
    val g = graphOf("digraph web { subgraph cluster_G { a; b } subgraph cluster_H { c } }")
    same(GraphScene3D.visibleClusters(g, g.nodes.keys.toVector), Vector(Vector(NodeId("a"), NodeId("b"))))
    same(GraphScene3D.visibleClusters(g, Vector(NodeId("a"), NodeId("c"))), Vector.empty)
