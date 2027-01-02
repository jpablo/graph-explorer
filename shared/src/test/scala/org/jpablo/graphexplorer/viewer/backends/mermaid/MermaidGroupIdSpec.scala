package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidStateGraph.{LayoutEdge, LayoutNode}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** The Mermaid writer keeps a subgraph and a composite state with each id.
  *
  * The writer took a group with the id `G` for the root graph, and did not print it. Thus a canvas edit, or a change
  * with `gx`, removed a subgraph with the id `G` from the source, with its title. The root graph is not a group.
  *
  * The law: no group id is special. The text for the id `G` is the text for the id `H`, with `G` in the place of `H`.
  */
class MermaidGroupIdSpec extends FunSuite:

  private def parse(text: String): ViewerGraph =
    MermaidFlowchartParser.parse(text).fold(e => fail(s"setup: the app parser rejects the source: $e\n$text"), toViewerGraph)

  private def renamed(text: String): String = text.replaceAll("\\bH\\b", "G")

  /** Flowcharts with a subgraph that has the id `id`. */
  private def flowcharts(id: String): Vector[(String, String)] = Vector(
    "a subgraph with a title"             -> s"flowchart LR\n  subgraph $id [\"R&D\"]\n    C\n  end\n  A --> C\n",
    "a subgraph with no title"            -> s"flowchart LR\n  subgraph $id\n    C\n  end\n  A --> C\n",
    "a subgraph with a direction"         -> s"flowchart LR\n  subgraph $id [Team]\n    direction TB\n    C --> D\n  end\n",
    "a subgraph in a subgraph"            -> s"flowchart LR\n  subgraph one [One]\n    subgraph $id [Team]\n      C\n    end\n    D\n  end\n  A --> C\n",
    "a subgraph that holds a subgraph"    -> s"flowchart LR\n  subgraph $id [Team]\n    subgraph one [One]\n      C\n    end\n    D\n  end\n  A --> C\n",
    "an arrow to the subgraph"            -> s"flowchart LR\n  subgraph $id [Team]\n    C\n  end\n  A --> $id\n",
    "a style and a class of the subgraph" -> s"flowchart LR\n  classDef hot fill:#f00\n  subgraph $id [Team]\n    C\n  end\n  A --> C\n  style $id fill:#eef\n  class $id hot\n",
    "a link of the subgraph"              -> s"flowchart LR\n  subgraph $id [Team]\n    C\n  end\n  A --> C\n  click $id href \"https://example.com\" \"The team\" _blank\n",
    "a comment before the subgraph"       -> s"flowchart LR\n  %% the team\n  subgraph $id [Team]\n    C\n  end\n  A --> C\n"
  )

  for ((name, g), (_, h)) <- flowcharts("G").zip(flowcharts("H")) do
    test(s"flowchart: the id G prints as each other id: $name"):
      assertNoDiff(viewerGraphToMermaidText(parse(g)), renamed(viewerGraphToMermaidText(parse(h))))

    test(s"flowchart: the print reads back to the same groups: $name"):
      val before = parse(g)
      val after  = parse(viewerGraphToMermaidText(before))
      assertEquals(after.groups.keySet, before.groups.keySet)
      assertEquals(after.memberships, before.memberships)

  test("flowchart: the drawn ids name the subgraph G"):
    val (_, source) = flowcharts("G").head
    assertEquals(mermaidDrawnIds(parse(source)).groups, Map("G" -> GroupId("G")))

  /** The layout data of Mermaid for `state "Team" as <id> { C --> D }`, in the composite state `One` when `nested`. */
  private def composite(id: String, nested: Boolean): ViewerGraph =
    val outer = Option.when(nested)("One")
    stateDiagramToViewerGraph(
      MermaidStateGraph.fromLayout(
        nodes =
          outer.map(o => LayoutNode(o, o, shape = "roundedWithTitle", isGroup = true, domId = Some(s"state-$o-9"))).toSeq ++ Seq(
            LayoutNode(id, "Team", shape = "roundedWithTitle", isGroup = true, parentId = outer, domId = Some(s"state-$id-1")),
            LayoutNode("C", "C", parentId = Some(id), domId = Some("state-C-0")),
            LayoutNode("D", "D", parentId = Some(id), domId = Some("state-D-0")),
            LayoutNode("A", "A", domId = Some("state-A-2"))
          ),
        edges = Seq(LayoutEdge("edge0", "C", "D"), LayoutEdge("edge1", "A", id))
      )
    )

  test("state diagram: a composite state G keeps its title, its states and its transitions"):
    assertNoDiff(
      viewerGraphToMermaidText(composite("G", nested = false)),
      """stateDiagram-v2
        |  state "Team" as G {
        |    C --> D
        |  }
        |  A --> G
        |""".stripMargin
    )

  for nested <- List(false, true) do
    test(s"state diagram: the id G prints as each other id${if nested then ", in a composite state" else ""}"):
      assertNoDiff(viewerGraphToMermaidText(composite("G", nested)), renamed(viewerGraphToMermaidText(composite("H", nested))))
