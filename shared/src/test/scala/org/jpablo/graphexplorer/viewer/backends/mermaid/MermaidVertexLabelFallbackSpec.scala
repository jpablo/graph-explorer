package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite

class MermaidVertexLabelFallbackSpec extends FunSuite:

  test("extractVertexLabelsFromText should parse node labels and ignore subgraph title"):
    val source =
      """flowchart LR
        |subgraph G1 [Service Layer]
        |  A[CodeMirror]
        |  B[Parser]
        |end
        |A -->|parses| B
        |""".stripMargin

    val labels = MermaidVertexLabelFallback.extractVertexLabelsFromText(source)

    assertEquals(labels.get("A"), Some("CodeMirror"))
    assertEquals(labels.get("B"), Some("Parser"))
    assertEquals(labels.get("G1"), None)

  // `A[CodeMirror]` and then `C --> A[A]`: the last label wins, and it is the id.
  test("withSourceVertexLabels should keep a parser label that is equal to the id"):
    val source =
      """flowchart LR
        |A[CodeMirror]
        |B["<T>"]
        |C --> A[A]
        |C --> B[B]
        |""".stripMargin

    val parserVertices = Map(
      "A" -> MermaidVertex(id = "A", text = "A"),
      "B" -> MermaidVertex(id = "B", text = "B")
    )

    val merged = MermaidVertexLabelFallback.withSourceVertexLabels(source, parserVertices)

    assertEquals(merged("A").text, "A")
    assertEquals(merged("B").text, "B")

  test("withSourceVertexLabels should keep a blank parser label when the source label has visible text"):
    val source =
      """flowchart LR
        |A[CodeMirror]
        |B["<b>Parser</b>"]
        |C[[ ]]
        |""".stripMargin

    val parserVertices = Map(
      "A" -> MermaidVertex(id = "A", text = ""),
      "B" -> MermaidVertex(id = "B", text = " "),
      "C" -> MermaidVertex(id = "C", text = ""),
      "D" -> MermaidVertex(id = "D", text = "")
    )

    assertEquals(MermaidVertexLabelFallback.withSourceVertexLabels(source, parserVertices), parserVertices)

  test("withSourceVertexLabels should give a blank parser label the source label that contains only markup"):
    val labels = List("<T>", "<foo> <bar>", "<!-- note -->", "<!-- a > b -->", "<T><!-- note --></T>")
    for label <- labels; blank <- List("", " ") do
      val merged = MermaidVertexLabelFallback.withSourceVertexLabels(
        s"flowchart LR\nA[\"$label\"]\n",
        Map("A" -> MermaidVertex(id = "A", text = blank, classes = List("pink")))
      )
      assertEquals(merged, Map("A" -> MermaidVertex(id = "A", text = label, classes = List("pink"))))

  test("withSourceVertexLabels should keep parser label when already present"):
    val source =
      """flowchart LR
        |A[CodeMirror]
        |""".stripMargin

    val parserVertices = Map(
      "A" -> MermaidVertex(id = "A", text = "ParserLabel")
    )

    val merged = MermaidVertexLabelFallback.withSourceVertexLabels(source, parserVertices)

    assertEquals(merged("A").text, "ParserLabel")

  test("withSourceVertexLabels should resolve source label by either parser key or vertex.id"):
    val source =
      """flowchart LR
        |A["<T>"]
        |B["<foo>"]
        |A --> B
        |""".stripMargin

    val parserVertices = Map(
      "flowchart-A-0" -> MermaidVertex(id = "A", text = ""),
      "B"             -> MermaidVertex(id = "flowchart-B-0", text = "")
    )

    val merged = MermaidVertexLabelFallback.withSourceVertexLabels(source, parserVertices)

    assertEquals(merged("flowchart-A-0").text, "<T>")
    assertEquals(merged("B").text, "<foo>")

  test("extractVertexLabelsFromText should not match fragments inside quoted labels or edge labels"):
    // Reproduces the bug where regex matched inside quoted node labels and edge labels,
    // creating phantom vertices like `n`, `Future`, and `nEventBus`.
    val source =
      """flowchart TB
        |  STATE["state: Var[GraphState]\n{ text, viewerGraph,\nformat, lastOrigin }"]:::core
        |  BUS["textChangeBus:\nEventBus[(String, Format, Origin)]"]:::async
        |  FMS["flatMapSwitch\nbackendFor(format).textToGraph(text)"]:::async
        |  FMS -->|"Future[ViewerGraph]\n→ EventStream.fromFuture"| STATE
        |  STATE --> BUS
        |""".stripMargin

    val labels = MermaidVertexLabelFallback.extractVertexLabelsFromText(source)

    // Should extract the real node IDs
    assert(labels.contains("STATE"), "STATE should be extracted")
    assert(labels.contains("BUS"), "BUS should be extracted")
    assert(labels.contains("FMS"), "FMS should be extracted")

    // Should NOT extract phantom IDs from inside quoted labels or edge labels
    assert(!labels.contains("n"), "phantom 'n' from \\n{ inside STATE label should not be extracted")
    assert(!labels.contains("nEventBus"), "phantom 'nEventBus' from \\nEventBus[( inside BUS label should not be extracted")
    assert(!labels.contains("Future"), "phantom 'Future' from Future[ViewerGraph] inside edge label should not be extracted")
