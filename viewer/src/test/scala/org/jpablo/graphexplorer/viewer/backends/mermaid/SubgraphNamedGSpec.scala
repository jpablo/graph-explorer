package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.components.selection.{ClusterElement, SelectableElement}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A canvas edit keeps a subgraph with the id `G`, and real Mermaid draws it as before.
  *
  * The printer took a group with the id `G` for the root graph, and did not print it. Thus a canvas edit removed the
  * subgraph and its title from the source. MermaidGroupIdSpec (shared) has the law of the text.
  */
class SubgraphNamedGSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "SubgraphNamedGSpec"

  private val sources = Vector(
    "a title"            -> "flowchart LR\n  subgraph G [\"R&D\"]\n    C\n  end\n  A --> C\n",
    "no title"           -> "flowchart LR\n  subgraph G\n    C\n  end\n  A --> C\n",
    "in a subgraph"      -> "flowchart LR\n  subgraph one [One]\n    subgraph G [Team]\n      C\n    end\n    D\n  end\n  A --> C\n",
    "holds a subgraph"   -> "flowchart LR\n  subgraph G [Team]\n    subgraph one [One]\n      C\n    end\n    D\n  end\n  A --> C\n",
    "a style of its own" -> "flowchart LR\n  subgraph G [Team]\n    C\n  end\n  A --> C\n  style G fill:#eef\n",
    "an arrow to it"     -> "flowchart LR\n  subgraph G [Team]\n    C\n  end\n  A --> G\n"
  )

  /** The titles of the drawn subgraphs, and the text of the box of each one. */
  private def drawnGroups(text: String): Future[Map[String, String]] =
    val renderer = MermaidRenderer()
    renderer.textToSvg(text).map: rendered =>
      SelectableElement.findAll(rendered.svg.ref, renderer.selectionStrategy).collect { case c: ClusterElement =>
        c.elementId.value -> Option(c.ref.querySelector(".cluster-label")).fold("")(_.textContent.trim)
      }.toMap

  private def shownGroups(g: ViewerGraph): (Set[GroupId], Map[GroupId, String], Map[GroupMemberId, GroupId]) =
    (g.groupIds.toSet, g.groups.map((id, group) => id -> group.label.toString).toMap, g.memberships)

  for (name, source) <- sources do
    test(s"a canvas edit keeps the subgraph G, and Mermaid draws it as before: $name"):
      for
        before  <- MermaidExtractor().textToGraph(source)
        _        = check(before.groups.contains(GroupId("G")), s"setup: the groups are ${before.groupIds}")
        // The canvas edit: a new label for the node C.
        edited   = before.updateAttributes(ElementIds(Set(NodeId("C"))), AttributeUpdates(Map(Label.attrId -> AttrStatus.Single(AttrValue("Core")))))
        printed  = MermaidPrinter.graphToText(edited, omitInternal = true)
        after   <- readWithMermaid(printed)
        was     <- drawnGroups(source)
        is      <- drawnGroups(printed)
      yield
        val read = after.fold(e => throw AssertionError(s"real Mermaid rejects the text: ${firstLine(e)}\n$printed"), identity)
        check(shownGroups(read) == shownGroups(before), s"${shownGroups(read)}\n  expected: ${shownGroups(before)}\n$printed")
        check(was.contains("G"), s"setup: Mermaid draws the subgraphs $was")
        check(is == was, s"Mermaid draws the subgraphs $is\n  expected: $was\n$printed")
