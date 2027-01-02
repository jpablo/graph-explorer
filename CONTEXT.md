# Graph Explorer

Graph Explorer shows, edits, and keeps DOT and Mermaid diagrams. The desktop app and the `gx` command line work on the same files and the same library.

## Diagrams and the library

**Diagram**:
One graph that Graph Explorer shows, from one data source through one extractor. Most diagrams are a DOT or Mermaid file. In the desktop app and in `gx`, that file is the only copy of the diagram's source. The name of a diagram is the title in its source, or else its file name.
_Avoid_: project, record, document, loose file, origin, library copy

**Library**:
The list of diagrams that Graph Explorer has metadata for. A diagram is in the library when it has metadata, and it leaves the library when its metadata is removed. The data source of the diagram does not change. In the web app, the library also keeps the source of each diagram, because a browser has no files.
_Avoid_: store, projects, import

## Data sources and boards

**Data source**:
The place that holds the raw content of a diagram: a file, a database, or a URL.
_Avoid_: origin, binding, source (alone)

**Location**:
The canonical URI of a data source. It holds no secret.
_Avoid_: path (for a data source that is not a file), connection string

**Extractor**:
The part that makes the graph of a diagram from the raw content of a data source. The DOT extractor and the Mermaid extractor can also write a graph back.
_Avoid_: parser, transformer, converter, importer

**Renderer**:
The part that draws the graph of a diagram: Graphviz, Mermaid, or the 3D scene. A person selects the renderer apart from the extractor.
_Avoid_: backend, engine, format

**Locked**:
The choice of a person that Graph Explorer must not write to a data source.
_Avoid_: read-only, pull mode

**Extracted diagram**:
A diagram whose source an extractor writes from a data source that Graph Explorer does not show, for example the type hierarchy that `gx extract` reads from the SemanticDB of a code base. The library locks it, and each run of the extractor writes the source again.
_Avoid_: generated diagram

**Board**:
A file that puts many items on one canvas. A board refers to its diagrams, and does not contain them.
_Avoid_: document, workspace, page, multi-diagram file

**Item**:
One thing on a board, with its place: a diagram, an image, or a note.
_Avoid_: element (an element is a part of a diagram), widget, block

## Elements of a diagram

**Element**:
A node, an arrow, or a group of a diagram.

**Node**:
One box or shape in a diagram.

**Arrow**:
A connection from one node to another node.
_Avoid_: edge, link

**Group**:
A set of nodes that a diagram draws in one box: a cluster in DOT, a subgraph in Mermaid.
_Avoid_: cluster, subgraph

## Notations

**Notation**:
A set of element kinds, each with one exact meaning and one look: architecture, type hierarchy, call graph, or string diagram. A diagram has zero or one notation.
_Avoid_: diagram kind, diagram type, style (alone)

**Kind**:
The role of one element in the notation of its diagram, for example a `trait` node or a `call` arrow.
_Avoid_: role, element type, stereotype

**Stack**:
A set of nodes that a notation draws as one node until a person opens it, for example the overrides of one method in a call graph. It is not in the source. A group that a person collapses is not a stack.
_Avoid_: bundle, cluster, collapsed nodes

**Columns**:
A drawing of a call graph that puts each function in the column of its number of calls to or from the focus. A person turns the columns on. The drawing does not show the detours.
_Avoid_: levels, ranks, lanes

**Detour**:
An arrow that is on no shortest way to or from the focus. A drawing with columns hides each detour, and it shows the detours of the selected functions.
_Avoid_: back edge, extra arrow, hidden element

**Gap**:
The part of an arrow that the drawing leaves out where another arrow goes over it. A group border can have a gap too. A person turns the gaps on.
_Avoid_: break, bridge, band, halo

**Fan**:
The arrows that leave one node, or that come to one node, with paths that spread and do not cross each other. A person turns the fans on.
_Avoid_: bundle, star, spread

## Where a change lives

**Source**:
The DOT or Mermaid text of a diagram. It holds the nodes, the arrows, the groups, and their attributes.
_Avoid_: document, text, document tier

**Metadata**:
What Graph Explorer keeps about a diagram outside its source: the tags, the notes, the hidden elements, the collapsed groups, the open stacks, and the choice of the columns. Any diagram can have metadata.
_Avoid_: record, record tier, diagram state

**Layout**:
The hand positions of the nodes of a diagram, and the bend points of its arrows, outside its source (ADR 0004). A diagram with a file keeps its layout in a file next to it, `<file name>.layout.json` (`arch.dot.layout.json`). A diagram with a layout is a free layout: each node with a position stays there, and each other node gets an automatic place.
_Avoid_: manual mode, positions file, pos attributes

**Bend point**:
A point of the layout that an arrow of a free layout goes through. An arrow with bend points is a smooth curve through them, in their order. An arrow with no bend point gets an automatic route.
_Avoid_: waypoint, control point, vertex

**Live view**:
What a desktop window shows now: one diagram, with its selection and its viewport. A live view is not saved, and it exists only while the window is open.
_Avoid_: session, session tier, view state

## Other meanings to keep apart

**Record node**:
A DOT node with the `record` shape, which divides the node into cells. It has no relation to the metadata of a diagram.
_Avoid_: record (alone)

**Mermaid diagram type**:
The keyword at the top of a Mermaid source, such as `flowchart` or `classDiagram`. It is not a notation.
_Avoid_: diagram kind
