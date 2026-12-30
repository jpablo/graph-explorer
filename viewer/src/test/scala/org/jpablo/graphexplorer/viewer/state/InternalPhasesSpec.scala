package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.{Observer, Signal}
import com.raquo.airstream.ownership.Owner
import com.raquo.airstream.state.{Val, Var}
import com.raquo.laminar.api.L.unsafeWindowOwner
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes.fromExpandedAttributes
import org.jpablo.graphexplorer.viewer.backends.{DefaultDiagramLanguages, DiagramFormat, DiagramLanguageInfo, DiagramLanguages, DiagramRenderInputs, Extractor, Printer, RenderOnlyDiagram, RenderState, Renderer}
import org.jpablo.graphexplorer.viewer.backends.graphviz.SvgWithPositions
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidThemeAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidInitDirective
import org.jpablo.graphexplorer.viewer.components.selection.{GraphvizSelectionStrategy, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, FillStyle, Label, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.AttrStatus.Single
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.util.Try

class InternalPhasesSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  given Owner = unsafeWindowOwner

  test("Sanity check"):
    withGraphvizAsync { graphviz =>
      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        assertEquals(phases.fullGraphV.now(), ViewerGraph.minimal)

        val visibleDot =
          """|digraph "G" {
             |  node [
             |    sides="5",
             |    shape="box"
             |  ];
             |  edge [
             |    dir="both",
             |    arrowhead="vee",
             |    arrowtail="none"
             |  ];
             |}""".stripMargin
        assertNoDiff(phases.visibleText.observe.now(),visibleDot)
      }
    }

  test("Sanity check with initial source"):
    withGraphvizAsync { graphviz =>
      // Simple DOT input for testing
      val simpleDot =
        """digraph "G" {
          |  graph [rankdir="LR"];
          |  "a" [label="a"];
          |  "b" [label="b"];
          |  "a" -> "b" [label="f"];
          |}""".stripMargin

      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), initialSource = Some(simpleDot), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        val expected =
          """|digraph "G" {
             |  graph [rankdir="LR"];
             |  node [
             |    sides="5",
             |    shape="box"
             |  ];
             |  edge [
             |    dir="both",
             |    arrowhead="vee",
             |    arrowtail="none"
             |  ];
             |  "a" [
             |    id="node:a",
             |    label="a"
             |  ];
             |  "b" [
             |    id="node:b",
             |    label="b"
             |  ];
             |  "a" -> "b" [
             |    id="arrow:a->b/0",
             |    label="f"
             |  ];
             |}""".stripMargin

        assertNoDiff(phases.visibleText.observe.now(),expected)
      }
    }

  test("Complex node attributes should be preserved"):
    withGraphvizAsync { graphviz =>
      // Simple DOT input for testing
      val simpleDot =
        """digraph "G" {
          |  "complexNode" [label="Complex Label", shape="ellipse", fontsize="12", width="1.5", height="0.8"];
          |}""".stripMargin

      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), initialSource = Some(simpleDot), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        val expected =
          """|digraph "G" {
             |  node [
             |    sides="5",
             |    shape="box"
             |  ];
             |  edge [
             |    dir="both",
             |    arrowhead="vee",
             |    arrowtail="none"
             |  ];
             |  "complexNode" [
             |    id="node:complexNode",
             |    label="Complex Label",
             |    height="0.8",
             |    width="1.5",
             |    shape="ellipse",
             |    fontsize="12"
             |  ];
             |}""".stripMargin

        assertNoDiff(phases.visibleText.observe.now(),expected)
      }
    }

  test("Two groups should be handled correctly"):
    withGraphvizAsync { graphviz =>
      // Simple DOT input for testing
      val simpleDot =
        """digraph "G" {
          |    subgraph G1 {
          |        graph [
          |            label="",
          |            cluster="true",
          |        ];
          |        "a" [label="a"];
          |    }
          |    subgraph G2 {
          |        graph [
          |            label="",
          |            cluster="true",
          |        ];
          |        "b" [label="b"];
          |    }
          |    "a" -> "b";
          |}""".stripMargin

      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), initialSource = Some(simpleDot), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        // In cgraph the root also gets `label=""`. Thus each group only inherits its empty label, and the text gives
        // the label one time, in the root (decision M.15, question 3).
        val expected =
          """|digraph "G" {
             |  graph [label=""];
             |  node [
             |    sides="5",
             |    shape="box"
             |  ];
             |  edge [
             |    dir="both",
             |    arrowhead="vee",
             |    arrowtail="none"
             |  ];
             |  subgraph "cluster_G1" {
             |    graph [
             |      id="group:G1",
             |      cluster="true"
             |    ];
             |    "a" [
             |      id="node:a",
             |      label="a"
             |    ];
             |  }
             |  subgraph "cluster_G2" {
             |    graph [
             |      id="group:G2",
             |      cluster="true"
             |    ];
             |    "b" [
             |      id="node:b",
             |      label="b"
             |    ];
             |  }
             |  "a" -> "b" [id="arrow:a->b/0"];
             |}
             |""".stripMargin
        assertNoDiff(phases.visibleText.observe.now(),expected)
      }
    }

  test("Nested groups should be handled correctly"):
    withGraphvizAsync { graphviz =>
      // Simple DOT input for testing
      val simpleDot =
        """digraph "G" {
          |    subgraph G1 {
          |        graph [
          |            label="group 1",
          |            cluster="true",
          |        ];
          |        subgraph G2 {
          |            graph [
          |                label="group 2",
          |                cluster="true",
          |            ];
          |            "c" [label="c"];
          |        }
          |        subgraph G3 {
          |            graph [
          |                label="group 3",
          |                cluster="true",
          |            ];
          |            "b" [
          |                label="b"
          |            ];
          |        }
          |    }
          |    "a" [
          |        label="a",
          |    ];
          |    "a" -> "b";
          |    "b" -> "c";
          |}""".stripMargin

      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), initialSource = Some(simpleDot), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        val expected =
          """|digraph "G" {
             |    graph [label=""];
             |    node [
             |        sides="5",
             |        shape="box"
             |    ];
             |    edge [
             |        dir="both",
             |        arrowhead="vee",
             |        arrowtail="none"
             |    ];
             |    subgraph "cluster_G1" {
             |        graph [
             |            id="group:G1",
             |            label="group 1",
             |            cluster="true"
             |        ];
             |        subgraph "cluster_G2" {
             |            graph [
             |                id="group:G2",
             |                label="group 2",
             |                cluster="true"
             |            ];
             |            "c" [
             |                id="node:c",
             |                label="c"
             |            ];
             |        }
             |        subgraph "cluster_G3" {
             |            graph [
             |                id="group:G3",
             |                label="group 3",
             |                cluster="true"
             |            ];
             |            "b" [
             |                id="node:b",
             |                label="b"
             |            ];
             |        }
             |        "b" -> "c" [
             |            id="arrow:b->c/0"
             |        ];
             |    }
             |    "a" [
             |        id="node:a",
             |        label="a"
             |    ];
             |    "a" -> "b" [
             |        id="arrow:a->b/1"
             |    ];
             |}
             |""".stripMargin

        assertNoDiff(phases.visibleText.observe.now(),expected)
      }
    }

  test("Default styles should be handled correctly"):
    given Owner = unsafeWindowOwner

    withGraphvizAsync { graphviz =>
      val simpleDot =
        """|digraph G {
           |    // 1. Establish a NEW global default for all nodes.
           |    // By default, every node should now be filled and rounded.
           |    node [style="filled,rounded", shape=box, fillcolor=lightblue];
           |
           |    // 2. Node 'n1' has its 'style' attribute MISSING.
           |    // It will INHERIT the new default we just set.
           |    n1 [label="n1: Inherits Default"];
           |
           |    // 3. Node 'n2' has 'style=""'.
           |    // This is an ACTIVE RESET command. It will IGNORE the 'filled,rounded'
           |    // default and revert to a node's most primitive form.
           |    n2 [label="n2: Resets to Primitive", style=""];
           |
           |    // 4. Node 'n3' has 'style="solid"'.
           |    // This is often thought of as "the default style". Let's see.
           |    // This explicitly sets the style, overriding the 'filled,rounded' default.
           |    n3 [label="n3: Explicitly 'solid'", style="solid"];
           |
           |    n1 -> n2 -> n3;
           |}
           |""".stripMargin

      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), initialSource = Some(simpleDot), hiddenNodes = Val(ElementIds()), pace = identity)

      afterMicrotasks {
        val simpleGraph = graphviz.textToSimpleGraph(simpleDot).get

        // Sanity check: default styles should be applied correctly (flattened)
        assertEquals(simpleGraph.nodes(0).style, Some("filled,rounded"))
        assertEquals(simpleGraph.nodes(1).style, None) // Reset to primitive
        assertEquals(simpleGraph.nodes(2).style, Some("solid"))

        val fullGraph = phases.fullGraphV.now()

        assertEquals(fullGraph.nodes.size, 3, "Should have 3 nodes in the full graph")
        // No Style attribute should be present in the full graph,
        for node <- fullGraph.nodes.values do
          assertEquals(node.attributes.get(Style), None)

        // style should be expanded into sub-attributes and defaults reconstructed
        val attributes1 = fullGraph.nodes(NodeId("n1")).attributes

        assertEquals(attributes1.get(FillStyle).map(_.isTrue), Some(true))
        assertEquals(attributes1.get(CornerStyle).map(_.toString), Some("rounded"))
        assertEquals(
          fromExpandedAttributes(attributes1),
          StyleSubAttributes(fill = Single(true), corner = Single(CornerStyle.rounded))
        )

        val attributes2 = fullGraph.nodes(NodeId("n2")).attributes
        assertEquals(fromExpandedAttributes(attributes2), StyleSubAttributes.missing)

        val attributes3 = fullGraph.nodes(NodeId("n3")).attributes
        assertEquals(attributes3.get(BorderStyle).map(_.toString), Some("solid"))
        assertEquals(attributes3.get(FillStyle), None)
        assertEquals(attributes3.get(CornerStyle), None)
        assertEquals(
          fromExpandedAttributes(attributes3),
          StyleSubAttributes(border = Single(BorderStyle.solid))
        )

        val expected =
          """|digraph "G" {
             |  node [
             |    sides="5",
             |    shape="box"
             |  ];
             |  edge [
             |    dir="both",
             |    arrowhead="vee",
             |    arrowtail="none"
             |  ];
             |  "n1" [
             |    id="node:n1",
             |    label="n1: Inherits Default",
             |    shape="box",
             |    fillcolor="lightblue",
             |    style="filled,rounded"
             |  ];
             |  "n2" [
             |    id="node:n2",
             |    label="n2: Resets to Primitive",
             |    shape="box"
             |  ];
             |  "n3" [
             |    id="node:n3",
             |    label="n3: Explicitly 'solid'",
             |    shape="box",
             |    style="solid"
             |  ];
             |  "n1" -> "n2" [id="arrow:n1->n2/0"];
             |  "n2" -> "n3" [id="arrow:n2->n3/1"];
             |}""".stripMargin

        assertNoDiff(phases.visibleText.observe.now(),expected)
      }
    }

  test("Updating the source text should update the graph"):
    withGraphvizAsync { graphviz =>
      val phases = new InternalPhases(DefaultDiagramLanguages(graphviz), hiddenNodes = Val(ElementIds()), pace = identity)

      val newSource =
        """|digraph "G" {
           |    "a" [label="A", other="value"];
           |}""".stripMargin

      phases.sourceText.set(newSource)

      afterMicrotasks {
        val graph = phases.fullGraphV.now()

        // Check that we have exactly one node with id "a"
        assertEquals(graph.nodes.size, 1, "Should have exactly one node")
        assert(graph.nodes.contains(org.jpablo.graphexplorer.viewer.models.NodeId("a")), "Should contain node 'a'")

        // Check the node attributes
        val nodeA = graph.nodes(org.jpablo.graphexplorer.viewer.models.NodeId("a"))
        assertEquals(nodeA.id.value, "a", "Node should have id 'a'")

        // Check attributes that should be preserved from the DOT parsing
        assertEquals(
          nodeA.attributes.get(Label.attrId).map(_.value),
          Some("A"),
          "Node should have label 'A'"
        )

        // Check that the node has the standard attributes added by the rendering process
        assertEquals(graph.groups.size, 0, "Should have no groups")
        assert(graph.arrows.isEmpty, "Should have no arrows")
        assert(graph.memberships.isEmpty, "Should have no memberships")
      }
    }

  test("Updating the graph should trigger an update to the source text"):
    withGraphvizAsync { graphviz =>
      val viewerState = ViewerState(ViewTarget.diagram("test"), graphviz, _ => ())

      // Initial state check - text is set synchronously
      assertEquals(viewerState.sourceText.now(), DiagramSnapshot.minimalGraphText)

      afterMicrotasks {
        val fullGraph = viewerState.fullGraphNow()
        assertEquals(fullGraph, ViewerGraph.minimal)

        // Update the graph by adding a node
        viewerState.addNodeWithSmartConnection()

        // Verify that the source text was updated to reflect the new node
        val updatedGraph = viewerState.fullGraphNow()

        // The node count in the graph should match what we expect
        assertEquals(updatedGraph.nodes.size, 1, "Graph should have exactly one node")

        val graphId = updatedGraph.id
        val nodeId  = updatedGraph.nodeIds.head

        val expectedSource =
          s"""digraph "$graphId" {
             |  "$nodeId" [label=""];
             |}""".stripMargin

        assertEquals(viewerState.sourceText.now(), expectedSource, "Source text should be updated to reflect the new node")
      }
    }

  test("Reactive text <-> graph sync works with a fake backend (no real Graphviz/Mermaid)"):
    // The engine now depends only on the DiagramLanguages abstraction, so we can drive it with an
    // in-memory backend and no async WASM/JS initialization.
    val phases = new InternalPhases(FakeDiagramLanguages, hiddenNodes = Val(ElementIds()), pace = identity)

    afterMicrotasks {
      // Initial text was parsed through the fake backend, producing its canned graph.
      assertEquals(phases.fullGraphV.now(), ViewerGraph.minimal)

      // Editing the graph serializes back to text through the fake backend.
      phases.fullGraphV.set(ViewerGraph.basic(NodeId("x") -> NodeId("y")))
      assert(
        phases.sourceText.now().startsWith("FAKE:"),
        s"expected fake serialization, got: ${phases.sourceText.now()}"
      )
    }

  test("Switching format on an EMPTY diagram swaps in the new format's empty source"):
    val notice = Var(Option.empty[EditorNotice])
    val phases = new InternalPhases(
      TwoFormatFakeLanguages,
      initialSource = Some("digraph G {\n}"),
      hiddenNodes = Val(ElementIds()),
      editorNotice = notice,
      pace = identity
    )

    afterMicrotasks {
      assertEquals(phases.formatSelection.now(), DiagramFormat.DOT)
      phases.formatSelection.set(DiagramFormat.Mermaid)
    }.flatMap { _ =>
      afterMicrotasks {
        // The old DOT template was NOT re-parsed as Mermaid; the new backend's own
        // empty source replaced it, and no syntax error was manufactured.
        assertEquals(phases.sourceText.now(), "FAKEMMD:empty")
        assertEquals(notice.now(), None)
      }
    }

  test("Switching format on a NON-empty diagram keeps the text (reinterpret, don't rewrite)"):
    val phases = new InternalPhases(
      TwoFormatFakeLanguages,
      initialSource = Some("digraph G { n1 }"),
      hiddenNodes = Val(ElementIds()),
      pace = identity
    )

    afterMicrotasks {
      phases.formatSelection.set(DiagramFormat.Mermaid)
    }.flatMap { _ =>
      afterMicrotasks {
        assertEquals(phases.sourceText.now(), "digraph G { n1 }")
      }
    }

  test("Parse failures are classified: render-only kinds are Info, real failures are Error"):
    val notice = Var(Option.empty[EditorNotice])
    val phases =
      new InternalPhases(ClassifyingFakeLanguages, hiddenNodes = Val(ElementIds()), editorNotice = notice, pace = identity)

    afterMicrotasks {
      // The initial text parses fine: no notice.
      assertEquals(notice.now(), None)
      phases.sourceText.set("renderonly: a sequence diagram")
    }.flatMap { _ =>
      afterMicrotasks {
        assertEquals(notice.now().map(_.level), Some(EditorNotice.Level.Info))
        assert(notice.now().exists(_.message.contains("render-only")))
        // Info still means OUT OF SYNC: a canvas edit must not serialize over the document.
        phases.fullGraphV.set(ViewerGraph.basic(NodeId("x") -> NodeId("y")))
        assertEquals(phases.sourceText.now(), "renderonly: a sequence diagram")
        phases.sourceText.set("broken: not parseable")
      }
    }.flatMap { _ =>
      afterMicrotasks {
        assertEquals(notice.now().map(_.level), Some(EditorNotice.Level.Error))
        assert(notice.now().exists(_.message.contains("syntax error")))
      }
    }

  test("A graph edit that would drop content from the source is refused, with one offer to reformat for each edit"):
    // The fake backend prints `FAKE:<n>`, so an edit that applies is easy to see.
    val commented = "// a note\ndigraph G {}"
    val plain     = "digraph G {}"
    var messages  = List.empty[String]
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      refusedEdits = Observer(message => messages = messages :+ message),
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    // A read of `fullGraphV` is current only while its signal has a subscriber.
    val fullGraph = phases.fullGraph.observe

    afterMicrotasks {
      assert(!phases.graphEditApplies, "precondition: the comment blocks graph edits")
      phases.fullGraphV.set(edited)
      assertEquals(phases.sourceText.now(), commented, "the refused edit replaced the text")
      assertEquals(fullGraph.now(), ViewerGraph.minimal, "the refused edit changed the graph")
      assertEquals(offers.size, 1, s"one refused edit, one offer: ${offers.map(_.message)}")
      assert(offers.head.message.contains("comments"), s"the offer does not name the comments: ${offers.map(_.message)}")
      assertEquals(messages, Nil, "the refusal went to refusedEdits, and not to reformatOffers")

      phases.fullGraphV.update(_ => edited)
      assertEquals(offers.size, 2, s"a second refused edit sends a second offer: ${offers.map(_.message)}")

      // The scan reads the current text: without the comment, the canvas edits again.
      phases.sourceText.set(plain)
    }.flatMap { _ =>
      afterMicrotasks {
        assert(phases.graphEditApplies, "the text has nothing to drop now")
        phases.fullGraphV.set(edited)
        assertEquals(fullGraph.now(), edited, "the edit did not apply")
        assert(phases.sourceText.now().startsWith("FAKE:"), s"the edit did not print the graph: ${phases.sourceText.now()}")
        assertEquals(offers.size, 2, s"an edit that applies sends no offer: ${offers.map(_.message)}")
        assertEquals(messages, Nil, "an edit that applies sends no message")
      }
    }

  test("Apply and reformat applies the refused edit only while the state is the state of the refusal"):
    val commented = "// a note\ndigraph G {}"
    var messages  = List.empty[String]
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      refusedEdits = Observer(message => messages = messages :+ message),
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    // A read of `fullGraphV` is current only while its signal has a subscriber.
    val fullGraph = phases.fullGraph.observe

    afterMicrotasks {
      phases.fullGraphV.set(edited)
      assertEquals(offers.size, 1, s"precondition: the refused edit sends an offer: ${offers.map(_.message)}")
      offers.head.accept()
      val printed = phases.sourceText.now()
      assert(printed.startsWith("FAKE:"), s"Apply and reformat did not print the refused graph: $printed")
      assertEquals(fullGraph.now(), edited, "Apply and reformat did not apply the refused graph")
      assert(phases.graphInSyncNow, "after Apply and reformat, the text is not the print of the graph")
      assertEquals(messages, Nil, "Apply and reformat sent a message")

      // The state changed after the refusal, so a second accept is stale.
      offers.head.accept()
      assertEquals(phases.sourceText.now(), printed, "the stale offer changed the text")
      assertEquals(messages, List(InternalPhases.staleReformat), "the stale offer did not tell why")
      assertEquals(offers.size, 1, s"Apply and reformat sent a new offer: ${offers.map(_.message)}")
    }

  test("Apply and reformat after a lock is refused with the lock message"):
    val commented = "// a note\ndigraph G {}"
    var locked    = false
    var messages  = List.empty[String]
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      sourceLocked = () => locked,
      refusedEdits = Observer(message => messages = messages :+ message),
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))

    afterMicrotasks {
      phases.fullGraphV.set(edited)
      assertEquals(offers.size, 1, s"precondition: the refused edit sends an offer: ${offers.map(_.message)}")
      locked = true
      offers.head.accept()
      assertEquals(phases.sourceText.now(), commented, "Apply and reformat changed a locked source")
      assertEquals(messages, List(InternalPhases.lockedCanvasEdit))

      // A locked source gets no offer.
      phases.fullGraphV.set(edited)
      assertEquals(offers.size, 1, s"a locked source got an offer: ${offers.map(_.message)}")
      assertEquals(messages, List(InternalPhases.lockedCanvasEdit, InternalPhases.lockedCanvasEdit))
    }

  // ------------------------------------------ withFollowUp

  test("withFollowUp runs the follow-up now when the edit applies"):
    var messages = List.empty[String]
    var offers   = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some("digraph G {}"),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      refusedEdits = Observer(message => messages = messages :+ message),
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    // A read of `fullGraphV` is current only while its signal has a subscriber.
    val fullGraph = phases.fullGraph.observe

    afterMicrotasks {
      var runs    = 0
      val applies = phases.graphEditApplies
      assert(applies, "precondition: the text has nothing to drop")
      phases.fullGraphV.update(_ => phases.withFollowUp(edited, applies)(runs += 1))
      assertEquals(runs, 1, "the follow-up of an edit that applies did not run once")
      assertEquals(fullGraph.now(), edited, "the edit did not apply")
      assertEquals(offers.size, 0, s"an edit that applies sends no offer: ${offers.map(_.message)}")
      assertEquals(messages, Nil, "an edit that applies sends no message")
    }

  test("withFollowUp: after a refusal for a loss of content, the follow-up runs only on Apply and reformat, after the edit"):
    val commented = "// a note\ndigraph G {}"
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    // A read of `fullGraphV` is current only while its signal has a subscriber.
    val fullGraph = phases.fullGraph.observe

    afterMicrotasks {
      // The graph and the text that the follow-up sees at each run.
      var seen    = List.empty[(ViewerGraph, String)]
      val applies = phases.graphEditApplies
      assert(!applies, "precondition: the comment blocks graph edits")
      def record(): Unit = seen = seen :+ ((fullGraph.now(), phases.sourceText.now()))
      phases.fullGraphV.update(_ => phases.withFollowUp(edited, applies)(record()))
      assertEquals(seen, Nil, "the follow-up of a refused edit ran before Apply and reformat")
      assertEquals(offers.size, 1, s"precondition: the refused edit sends an offer: ${offers.map(_.message)}")

      offers.head.accept()
      assertEquals(seen.size, 1, s"Apply and reformat did not run the follow-up once: $seen")
      assertEquals(seen.head._1, edited, "the follow-up ran before the edit applied")
      assert(seen.head._2.startsWith("FAKE:"), s"the follow-up ran before the print of the graph: ${seen.head._2}")
    }

  test("withFollowUp: the follow-up does not run on a locked or a stale Apply and reformat"):
    val commented = "// a note\ndigraph G {}"
    var locked    = false
    var messages  = List.empty[String]
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      sourceLocked = () => locked,
      refusedEdits = Observer(message => messages = messages :+ message),
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    var runs   = 0

    afterMicrotasks {
      phases.fullGraphV.update(_ => phases.withFollowUp(edited, phases.graphEditApplies)(runs += 1))
      assertEquals(offers.size, 1, s"precondition: the refused edit sends an offer: ${offers.map(_.message)}")

      locked = true
      offers.head.accept()
      assertEquals(messages, List(InternalPhases.lockedCanvasEdit), "precondition: the lock refused the accept")
      assertEquals(runs, 0, "the follow-up ran on a locked Apply and reformat")

      // A change of the source makes the offer stale.
      locked = false
      phases.sourceText.set("// another note\ndigraph G {}")
    }.flatMap { _ =>
      afterMicrotasks {
        offers.head.accept()
        assertEquals(
          messages,
          List(InternalPhases.lockedCanvasEdit, InternalPhases.staleReformat),
          "precondition: the accept is stale"
        )
        assertEquals(runs, 0, "the follow-up ran on a stale Apply and reformat")
      }
    }

  test("withFollowUp: a follow-up for a graph that the distinct Var skipped does not run for a later, different edit"):
    val commented = "// a note\ndigraph G {}"
    var offers    = List.empty[ReformatOffer]
    val phases = new InternalPhases(
      FakeDiagramLanguages,
      initialSource = Some(commented),
      hiddenNodes = Val(ElementIds()),
      pace = identity,
      reformatOffers = Observer(offer => offers = offers :+ offer)
    )
    val edited = ViewerGraph.basic(NodeId("x") -> NodeId("y"))
    // A read of `fullGraphV` is current only while its signal has a subscriber.
    val fullGraph = phases.fullGraph.observe

    afterMicrotasks {
      var skippedRuns = 0
      // The graph does not change, so `fullGraphV` does not call its setter, and the follow-up stays stored.
      phases.fullGraphV.update(g => phases.withFollowUp(g, phases.graphEditApplies)(skippedRuns += 1))
      assertEquals(offers.size, 0, s"precondition: an edit with no change sends no offer: ${offers.map(_.message)}")

      // A later edit, with no follow-up of its own.
      phases.fullGraphV.set(edited)
      assertEquals(offers.size, 1, s"precondition: the refused edit sends an offer: ${offers.map(_.message)}")
      offers.head.accept()
      assertEquals(fullGraph.now(), edited, "precondition: Apply and reformat applied the later edit")
      assertEquals(skippedRuns, 0, "the follow-up of the skipped edit ran for the later edit")
    }

  test("On a Mermaid file, a second change of the theme applies: the init directive of the first change is kept"):
    // Bug: on the desktop (a file), the Diagram panel set the theme to Dark, and the source got an init directive.
    // A second change, to Forest, was refused: "it would remove the configuration directives". The printer writes
    // the init directive back, so the guard must not count it as lost.
    def check(condition: Boolean, clue: => String): Unit =
      // In the Playwright runner a failure can arrive with an empty message. The console does reach the log.
      if !condition then println(s"[InternalPhasesSpec] $clue")
      assert(condition, clue)
    def withTheme(graph: ViewerGraph, theme: String): ViewerGraph =
      val attrs = graph.elements.graphAttributes
      graph.copy(elements = graph.elements.copy(graphAttributes = attrs.copy(values = attrs.values.updated(MermaidThemeAttr, AttrValue(theme)))))
    def themeOf(text: String): Option[String] = MermaidInitDirective.themeOf(text)
    withGraphvizAsync { graphviz =>
      var messages = List.empty[String]
      val phases = new InternalPhases(
        DefaultDiagramLanguages(graphviz),
        initialSource = Some("flowchart LR\n  api[API] --> db[DB]\n"),
        hiddenNodes = Val(ElementIds()),
        pace = identity,
        refusedEdits = Observer(message => messages = messages :+ message),
        reformatOffers = Observer(offer => messages = messages :+ offer.message)
      )
      // A read of `fullGraphV` is current only while its signal has a subscriber.
      val fullGraph = phases.fullGraph.observe
      def parsed = fullGraph.now().nodeIds.contains(NodeId("api"))

      Waits
        .settle(parsed, timeoutMs = 10000)
        .flatMap { _ =>
          check(parsed, s"precondition: the Mermaid parse did not end: ${fullGraph.now().nodeIds}")
          check(phases.graphEditApplies, "precondition: a plain flowchart has nothing to drop")
          phases.fullGraphV.update(withTheme(_, "dark"))
          check(themeOf(phases.sourceText.now()).contains("dark"), s"the first change did not apply:\n${phases.sourceText.now()}\n$messages")
          Waits.settle(fullGraph.now().elements.graphAttributes.get(MermaidThemeAttr).exists(_.toString == "dark"), timeoutMs = 10000)
        }
        .map { _ =>
          check(phases.graphEditApplies, s"the init directive of the first change blocks graph edits:\n${phases.sourceText.now()}")
          phases.fullGraphV.update(withTheme(_, "forest"))
          check(messages.isEmpty, s"the second change was refused: $messages")
          check(themeOf(phases.sourceText.now()).contains("forest"), s"the second change did not apply:\n${phases.sourceText.now()}")
        }
    }

  test("A graph edit whose text cannot be written is refused, and the state does not fail"):
    // Bug: the setter of `fullGraphV` printed the new graph with no guard. A
    // membership for a node that `nodes` does not have makes the DOT printer
    // throw. Then the root state Var was a Failure, and each later edit failed
    // with "Unable to update a failed Var" until a reload.
    def check(condition: Boolean, clue: => String): Unit =
      // In the Playwright runner a failure can arrive with an empty message. The console does reach the log.
      if !condition then println(s"[InternalPhasesSpec] $clue")
      assert(condition, clue)
    withGraphvizAsync { graphviz =>
      val languages = DefaultDiagramLanguages(graphviz)
      var messages  = List.empty[String]
      val phases = new InternalPhases(
        languages,
        initialSource = Some("digraph G { subgraph cluster_x { a } }"),
        hiddenNodes = Val(ElementIds()),
        pace = identity,
        refusedEdits = Observer(message => messages = messages :+ message)
      )
      // A read of `fullGraphV` is current only while its signal has a subscriber.
      val fullGraph = phases.fullGraph.observe

      afterMicrotasks {
        val before     = fullGraph.now()
        val textBefore = phases.sourceText.now()
        check(before.groupIds.contains(GroupId("x")), s"precondition: the graph has the group x: ${before.groupIds}")
        check(phases.graphEditApplies, "precondition: a graph edit applies")
        // The graph of the old bug: the node `ghost` is a member of x, but it is not in `nodes`.
        val broken = before.moveToGroup(GroupId("x"), Seq(NodeId("ghost")))
        check(
          Try(languages.printer(DiagramFormat.DOT).graphToText(broken, omitInternal = true)).isFailure,
          "precondition: the DOT printer throws for the broken graph"
        )

        phases.fullGraphV.update(_ => broken)

        val state = phases.fullGraphV.tryNow()
        check(state.isSuccess, s"the root state is failed: ${state.failed.map(_.getMessage)}")
        check(phases.sourceText.tryNow().toOption.contains(textBefore), s"the refused edit changed the text: ${phases.sourceText.tryNow()}")
        check(fullGraph.tryNow().toOption.contains(before), "the refused edit changed the graph")
        check(messages.size == 1, s"one refused edit must send one message: $messages")

        // A later normal edit still applies.
        phases.fullGraphV.update(_.addNodeWithId(NodeId("later")))
        val text = phases.sourceText.tryNow()
        check(text.toOption.exists(_.contains("\"later\"")), s"a later edit did not apply: $text")
        check(messages.size == 1, s"an edit that applies sends no message: $messages")
      }
    }

  test("Apply and reformat of a graph that the printer cannot write is refused, and the state does not fail"):
    // The same safety net as the setter of `fullGraphV`: the reprint of Apply and
    // reformat must not put the root state Var into a Failure.
    def check(condition: Boolean, clue: => String): Unit =
      // In the Playwright runner a failure can arrive with an empty message. The console does reach the log.
      if !condition then println(s"[InternalPhasesSpec] $clue")
      assert(condition, clue)
    withGraphvizAsync { graphviz =>
      var messages = List.empty[String]
      var offers   = List.empty[ReformatOffer]
      val phases = new InternalPhases(
        DefaultDiagramLanguages(graphviz),
        initialSource = Some("// a note\ndigraph G { subgraph cluster_x { a } }"),
        hiddenNodes = Val(ElementIds()),
        pace = identity,
        refusedEdits = Observer(message => messages = messages :+ message),
        reformatOffers = Observer(offer => offers = offers :+ offer)
      )
      // A read of `fullGraphV` is current only while its signal has a subscriber.
      val fullGraph = phases.fullGraph.observe

      afterMicrotasks {
        val before     = fullGraph.now()
        val textBefore = phases.sourceText.now()
        check(before.groupIds.contains(GroupId("x")), s"precondition: the graph has the group x: ${before.groupIds}")
        // The node `ghost` is a member of x, but it is not in `nodes`: the DOT printer throws.
        var followUps = 0
        val applies   = phases.graphEditApplies
        phases.fullGraphV.update(_ => phases.withFollowUp(before.moveToGroup(GroupId("x"), Seq(NodeId("ghost"))), applies)(followUps += 1))
        check(offers.size == 1, s"precondition: the comment gives an offer to reformat: ${offers.map(_.message)}")

        offers.head.accept()
        check(followUps == 0, s"the follow-up ran, but the edit did not apply: $followUps")

        val state = phases.fullGraphV.tryNow()
        check(state.isSuccess, s"the root state is failed: ${state.failed.map(_.getMessage)}")
        check(phases.sourceText.tryNow().toOption.contains(textBefore), s"the refused reprint changed the text: ${phases.sourceText.tryNow()}")
        check(fullGraph.tryNow().toOption.contains(before), "the refused reprint changed the graph")
        check(messages == List(InternalPhases.unprintableEdit), s"the refused reprint did not tell why: $messages")
      }
    }

/** Two-format fake registry: proves format-SWITCHING behavior without real backends.
  * Parses are text-driven (a source mentioning `n1` has content, anything else is empty);
  * serialization is tagged per format, so a test can see WHICH backend produced the text.
  */
object TwoFormatFakeLanguages extends DiagramLanguages:
  private def graphFor(text: String): ViewerGraph =
    if text.contains("n1") then ViewerGraph.basic(NodeId("n1") -> NodeId("n2"))
    else ViewerGraph.minimalWithDirected

  private class Parts(override val format: DiagramFormat, tag: String) extends Extractor, Printer, Renderer:
    override def info: DiagramLanguageInfo = DiagramLanguageInfo(tag, s"$tag source", "https://example.test", s"$tag docs")
    override def id: String    = tag.toLowerCase
    override def label: String = tag
    override def naturalPxPerUnit: Double = 1.0
    override def textToGraph(text: String): Future[ViewerGraph]    = Future.successful(graphFor(text))
    override def textToSvg(text: String): Future[SvgWithPositions] = Future.never
    override def graphToText(graph: ViewerGraph, omitInternal: Boolean): String =
      s"$tag:${if graph.nodeIds.isEmpty then "empty" else graph.nodeIds.size.toString}"
    override def extractTitle(text: String): Option[String]   = None
    override def diagramKind(text: String): Option[String]    = None
    override def selectionStrategy: SelectableElementStrategy = GraphvizSelectionStrategy
    override def render(inputs: DiagramRenderInputs): Signal[RenderState] = Signal.fromValue(RenderState.NoDrawing(None))

  private val dotParts     = Parts(DiagramFormat.DOT, "FAKEDOT")
  private val mermaidParts = Parts(DiagramFormat.Mermaid, "FAKEMMD")

  private def parts(format: DiagramFormat): Parts = format match
    case DiagramFormat.Mermaid => mermaidParts
    case _                     => dotParts

  override def extractors: List[Extractor]                 = List(dotParts, mermaidParts)
  override def renderers: List[Renderer]                   = List(dotParts, mermaidParts)
  override def extractor(format: DiagramFormat): Extractor = parts(format)
  override def printer(format: DiagramFormat): Printer     = parts(format)
  override def renderer(format: DiagramFormat): Renderer   = parts(format)

/** Minimal in-memory registry used to prove [[InternalPhases]] needs no real backend. */
object FakeDiagramLanguages extends DiagramLanguages:
  private object FakeParts extends Extractor, Printer, Renderer:
    override def format: DiagramFormat                             = DiagramFormat.DOT
    override def info: DiagramLanguageInfo                         = DiagramLanguageInfo("Fake", "fake source", "https://example.test", "Fake docs")
    override def id: String                                        = "fake"
    override def label: String                                     = "Fake"
    override def naturalPxPerUnit: Double                          = 1.0
    override def textToGraph(text: String): Future[ViewerGraph]    = Future.successful(ViewerGraph.minimal)
    override def textToSvg(text: String): Future[SvgWithPositions] = Future.never
    override def graphToText(graph: ViewerGraph, omitInternal: Boolean): String = s"FAKE:${graph.nodeIds.size}"
    override def extractTitle(text: String): Option[String]        = None
    override def diagramKind(text: String): Option[String]         = None
    override def selectionStrategy: SelectableElementStrategy      = GraphvizSelectionStrategy
    override def render(inputs: DiagramRenderInputs): Signal[RenderState] = Signal.fromValue(RenderState.NoDrawing(None))

  override def extractors: List[Extractor]                 = List(FakeParts)
  override def renderers: List[Renderer]                   = List(FakeParts)
  override def extractor(format: DiagramFormat): Extractor = FakeParts
  override def printer(format: DiagramFormat): Printer     = FakeParts
  override def renderer(format: DiagramFormat): Renderer   = FakeParts

/** Fake registry whose parse outcome is driven by the text, to exercise notice classification. */
object ClassifyingFakeLanguages extends DiagramLanguages:
  private object Parts extends Extractor, Printer, Renderer:
    override def format: DiagramFormat     = DiagramFormat.DOT
    override def info: DiagramLanguageInfo = DiagramLanguageInfo("Fake", "fake source", "https://example.test", "Fake docs")
    override def id: String    = "fake"
    override def label: String = "Fake"
    override def naturalPxPerUnit: Double = 1.0
    override def textToGraph(text: String): Future[ViewerGraph] =
      if text.startsWith("renderonly") then
        Future.failed(RenderOnlyDiagram("sequence", "“sequence” diagrams are render-only"))
      else if text.startsWith("broken") then Future.failed(new Exception("syntax error"))
      else Future.successful(ViewerGraph.minimal)
    override def textToSvg(text: String): Future[SvgWithPositions]               = Future.never
    override def graphToText(graph: ViewerGraph, omitInternal: Boolean): String  = s"FAKE:${graph.nodeIds.size}"
    override def extractTitle(text: String): Option[String]                      = None
    override def diagramKind(text: String): Option[String]                       = None
    override def selectionStrategy: SelectableElementStrategy                    = GraphvizSelectionStrategy
    override def render(inputs: DiagramRenderInputs): Signal[RenderState] = Signal.fromValue(RenderState.NoDrawing(None))

  override def extractors: List[Extractor]                 = List(Parts)
  override def renderers: List[Renderer]                   = List(Parts)
  override def extractor(format: DiagramFormat): Extractor = Parts
  override def printer(format: DiagramFormat): Printer     = Parts
  override def renderer(format: DiagramFormat): Renderer   = Parts
