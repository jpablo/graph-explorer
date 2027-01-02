package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.scalajs.js
import scala.scalajs.js.annotation.*

/** Scala.js facade for the Mermaid.js library.
  *
  * @see
  *   https://mermaid.js.org/config/usage.html
  */
@js.native
@JSImport("mermaid", JSImport.Default)
object MermaidJS extends js.Object:
  /** Initialize Mermaid with configuration options. */
  def initialize(config: js.Object): Unit = js.native

  /** Parse a diagram definition without rendering. */
  def parse(text: String): js.Promise[ParseResult] = js.native

  /** Render a diagram and return the SVG. */
  def render(id: String, text: String): js.Promise[RenderResult] = js.native

  /** The Mermaid API for advanced operations. */
  val mermaidAPI: MermaidAPI = js.native

/** The Mermaid API object. */
@js.native
trait MermaidAPI extends js.Object:
  /** Get a Diagram object from text, which provides access to the parsed structure. */
  def getDiagramFromText(text: String): js.Promise[Diagram] = js.native

/** Result of mermaid.parse() */
@js.native
trait ParseResult extends js.Object:
  val diagramType: String = js.native

/** Result of mermaid.render() */
@js.native
trait RenderResult extends js.Object:
  /** The rendered SVG string. */
  val svg: String = js.native

  /** Optional function to bind interactive elements after inserting SVG into DOM. */
  val bindFunctions: js.UndefOr[js.Function1[org.scalajs.dom.Element, Unit]] = js.native

/** A parsed Mermaid diagram. */
@js.native
trait Diagram extends js.Object:
  /** The parser object containing the parsed data. */
  val parser: js.UndefOr[DiagramParser] = js.native

  /** The type of diagram (e.g., "flowchart"). */
  val `type`: String = js.native

  /** The text that Mermaid parsed. It has no frontmatter, no directive and no comment, and it has the internal entity
    * codes of Mermaid (see `MermaidSourceScan.decodeEntityCodes`).
    */
  val text: String = js.native

  /** Diagram database containing parsed elements. */
  val db: js.UndefOr[DiagramYY] = js.native

/** The diagram parser object. */
@js.native
trait DiagramParser extends js.Object:
  /** The yy object containing parsed vertices, edges, etc. */
  val yy: js.UndefOr[DiagramYY] = js.native

  /** The generated parser that [[parse]] calls. Mermaid 11 puts the database of the diagram into its `yy`. */
  val parser: js.UndefOr[GeneratedParser] = js.native

  /** Parse `text` into the database that `parser.yy` holds. A text that is not correct gives an exception. */
  def parse(text: String): Unit = js.native

/** The parser that Jison makes from the grammar of a diagram. */
@js.native
trait GeneratedParser extends js.Object:
  /** The database that the next parse fills. */
  var yy: DiagramYY = js.native

/** The yy object with methods to access parsed diagram elements.
  *
  * Note: This is an internal Mermaid API and may change between versions.
  */
@js.native
trait DiagramYY extends js.Object:
  /** Get all vertices (nodes) in the diagram. */
  def getVertices(): js.Dictionary[MermaidVertexJS] = js.native

  /** Get all edges (links) in the diagram. */
  def getEdges(): MermaidEdgesJS = js.native

  /** Get all subgraphs in the diagram. */
  def getSubGraphs(): js.Array[MermaidSubgraphJS] = js.native

  /** Get the current direction (TB, BT, LR, RL). */
  def getDirection(): js.UndefOr[String] = js.native

  /** Get the diagram title from front matter. */
  def getDiagramTitle(): js.UndefOr[String] = js.native

  /** Get the accessible title (alternative method for title). */
  def getAccTitle(): js.UndefOr[String] = js.native

  /** Get all class definitions (classDef) in the diagram. */
  def getClasses(): js.Dictionary[MermaidClassDefJS] = js.native

  /** The tooltip of a `click` line of the vertex `id` (`FlowDB.getTooltip`). */
  def getTooltip(id: String): js.UndefOr[String] = js.native

  /** The label `text` with no markup that Mermaid does not permit (`FlowDB.sanitizeText`). */
  def sanitizeText(text: String): String = js.native

/** The database of a `stateDiagram-v2` diagram (Mermaid's StateDB).
  *
  * Note: This is an internal Mermaid API (checked against Mermaid 11.12). The
  * parse fills the layout data, which is what the renderer draws.
  */
@js.native
trait StateDiagramDB extends js.Object:
  /** The layout data: each drawn state and transition. */
  def getData(): StateLayoutJS = js.native

  /** The `classDef` declarations. Mermaid 11 returns a JS `Map`. */
  def getClasses(): js.Dictionary[MermaidClassDefJS] = js.native

  /** The diagram title from front matter. */
  def getDiagramTitle(): js.UndefOr[String] = js.native

  /** The statements that the parser read, with the texts of the source (see `MermaidStateSource`). */
  val rootDoc: js.UndefOr[js.Array[StateStatementJS]] = js.native

  /** Add a transition between two states. The database cleans `title` before it stores it. */
  def addRelation(from: String, to: String, title: String): Unit = js.native

  /** The transitions that [[addRelation]] stored. */
  def getRelations(): js.Array[StateRelationJS] = js.native

/** A statement of a state diagram. A statement with no data for the graph, such as `hide empty description`, can be a
  * string. Each field is then undefined.
  */
@js.native
trait StateStatementJS extends js.Object:
  val stmt: js.UndefOr[String]                    = js.native // "state", "default", "relation", "dir", "classDef", ...
  val id: js.UndefOr[String]                      = js.native
  val description: js.UndefOr[js.Any]             = js.native // a string; an array of strings for `state "a" as s1 : b`
  val doc: js.UndefOr[js.Array[StateStatementJS]] = js.native // the statements in the block of a composite state or a region
  // The two ends of a transition ("relation")
  val state1: js.UndefOr[StateStatementJS]        = js.native
  val state2: js.UndefOr[StateStatementJS]        = js.native

/** A transition that `StateDB.addRelation` stored. */
@js.native
trait StateRelationJS extends js.Object:
  val relationTitle: js.UndefOr[String] = js.native // undefined for a transition with no text

@js.native
trait StateLayoutJS extends js.Object:
  val nodes: js.Array[StateNodeJS] = js.native
  val edges: js.Array[StateEdgeJS] = js.native

/** A node of the state layout data: a state, a composite state, a note, or a
  * concurrent region.
  */
@js.native
trait StateNodeJS extends js.Object:
  val id: String                               = js.native
  val label: js.UndefOr[js.Any]                = js.native // a string; an array only before the parse ends
  val description: js.UndefOr[js.Array[String]] = js.native // the descriptions after the first
  val shape: js.UndefOr[String]                = js.native
  val parentId: js.UndefOr[String]             = js.native
  val isGroup: js.UndefOr[Boolean]             = js.native
  val domId: js.UndefOr[String]                = js.native
  val cssClasses: js.UndefOr[String]           = js.native
  val cssStyles: js.UndefOr[js.Array[String]]  = js.native

/** An edge of the state layout data: a transition, or the line to a note. */
@js.native
trait StateEdgeJS extends js.Object:
  val id: String                  = js.native // edge<N>, in the order of the source
  val start: String               = js.native
  val end: String                 = js.native
  val label: js.UndefOr[String]   = js.native
  val classes: js.UndefOr[String] = js.native

/** A vertex (node) as returned by Mermaid's parser. */
@js.native
trait MermaidVertexJS extends js.Object:
  val id: String                           = js.native
  val text: String                         = js.native
  val labelType: js.UndefOr[String]        = js.native
  val domId: js.UndefOr[String]            = js.native
  val styles: js.UndefOr[js.Array[String]] = js.native
  val classes: js.UndefOr[js.Array[String]] = js.native
  val `type`: js.UndefOr[String]           = js.native // shape type
  // The image shape of Mermaid 11 (`id@{ img: "...", w: 60, h: 60 }`, `FlowDB.addVertex`)
  val img: js.UndefOr[String]              = js.native
  val assetWidth: js.UndefOr[Double]       = js.native
  val assetHeight: js.UndefOr[Double]      = js.native
  // The link of a `click id href "url"` line (`FlowDB.setLink`), and its window
  val link: js.UndefOr[String]             = js.native
  val linkTarget: js.UndefOr[String]       = js.native

/** An edge (link) as returned by Mermaid's parser. */
@js.native
trait MermaidEdgeJS extends js.Object:
  // The DOM id of the drawn path (Mermaid 11, `FlowDB.addSingleLink`): `L_<start>_<end>_<n>`, or the id
  // that the source gives to the edge (`A e1@--> B`).
  val id: js.UndefOr[String]        = js.native
  val start: String                 = js.native
  val end: String                   = js.native
  val `type`: js.UndefOr[String]    = js.native // arrow type (e.g., "arrow_point")
  val text: js.UndefOr[String]      = js.native
  val labelType: js.UndefOr[String] = js.native
  val stroke: js.UndefOr[String]    = js.native // "normal", "dotted", "thick", "invisible"
  // The length of the link (`--->` is 2), from 1 to 10.
  val length: js.UndefOr[Double]    = js.native
  val style: js.UndefOr[js.Array[String]] = js.native
  val interpolate: js.UndefOr[String]     = js.native

/** Mermaid flowchart edges collection.
  *
  * Mermaid stores per-edge entries in an array and default link style/interpolate as additional properties on that
  * array object.
  */
@js.native
trait MermaidEdgesJS extends js.Array[MermaidEdgeJS]:
  val defaultStyle: js.UndefOr[js.Array[String]] = js.native
  val defaultInterpolate: js.UndefOr[String]     = js.native

/** A class definition (classDef) as returned by Mermaid's parser. */
@js.native
trait MermaidClassDefJS extends js.Object:
  val id: String                              = js.native
  val styles: js.UndefOr[js.Array[String]]    = js.native
  val textStyles: js.UndefOr[js.Array[String]] = js.native

/** A subgraph as returned by Mermaid's parser. */
@js.native
trait MermaidSubgraphJS extends js.Object:
  val id: String                          = js.native
  val title: js.UndefOr[String]           = js.native
  val nodes: js.UndefOr[js.Array[String]] = js.native
  val classes: js.UndefOr[js.Array[String]] = js.native
  /** The direction of the `direction` line in the subgraph. Undefined when it has none. */
  val dir: js.UndefOr[String]             = js.native

/** Configuration options for Mermaid.initialize() */
object MermaidConfig:
  /** @param suppressErrorRendering
    *   the ONLY switch that stops a failed render from injecting a "Syntax error
    *   in text" bomb diagram into the page. Mermaid's `render` (mermaid.core.mjs)
    *   reads it in both its catch blocks:
    *   {{{
    *   } catch (error) {
    *     if (config.suppressErrorRendering) { removeTempElements(); throw error; }
    *     diag = await Diagram.fromText("error");   // the bomb
    *   }
    *   }}}
    *   so leaving it off costs twice over — the bomb is drawn AND
    *   `removeTempElements()` is skipped, orphaning the temp div mermaid appended
    *   to `<body>` (we pass no container). One leaked bomb per keystroke.
    *
    *   Do NOT confuse it with `suppressErrors`, which is an option of `run()` and
    *   `parse()` and is silently ignored by `initialize()` — we passed that one for
    *   a long time and it did nothing at all.
    */
  def apply(
      startOnLoad: Boolean = false,
      securityLevel: String = "loose",
      theme: String = "default",
      suppressErrorRendering: Boolean = false,
      flowchart: js.UndefOr[FlowchartConfig] = js.undefined,
      maxTextSize: js.UndefOr[Int] = js.undefined
  ): js.Object =
    val obj = js.Dynamic.literal(
      startOnLoad = startOnLoad,
      securityLevel = securityLevel,
      theme = theme,
      suppressErrorRendering = suppressErrorRendering
    )
    flowchart.foreach(fc => obj.updateDynamic("flowchart")(fc))
    maxTextSize.foreach(n => obj.updateDynamic("maxTextSize")(n))
    obj.asInstanceOf[js.Object]

/** Flowchart-specific configuration. */
@js.native
trait FlowchartConfig extends js.Object:
  val htmlLabels: js.UndefOr[Boolean]   = js.native
  val curve: js.UndefOr[String]         = js.native
  val nodeSpacing: js.UndefOr[Int]      = js.native
  val rankSpacing: js.UndefOr[Int]      = js.native
  val useMaxWidth: js.UndefOr[Boolean]  = js.native

object FlowchartConfig:
  def apply(
      htmlLabels: js.UndefOr[Boolean] = js.undefined,
      curve: js.UndefOr[String] = js.undefined,
      nodeSpacing: js.UndefOr[Int] = js.undefined,
      rankSpacing: js.UndefOr[Int] = js.undefined,
      useMaxWidth: js.UndefOr[Boolean] = js.undefined
  ): FlowchartConfig =
    val obj = js.Dynamic.literal()
    htmlLabels.foreach(obj.updateDynamic("htmlLabels")(_))
    curve.foreach(obj.updateDynamic("curve")(_))
    nodeSpacing.foreach(obj.updateDynamic("nodeSpacing")(_))
    rankSpacing.foreach(obj.updateDynamic("rankSpacing")(_))
    useMaxWidth.foreach(obj.updateDynamic("useMaxWidth")(_))
    obj.asInstanceOf[FlowchartConfig]
