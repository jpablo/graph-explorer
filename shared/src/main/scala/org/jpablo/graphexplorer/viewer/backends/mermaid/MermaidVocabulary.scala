package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidShapeAttr
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{ArrowHead, ArrowTail, CornerStyle, Dir, DotAttributeEnum, EdgeStyle, Shape, Style}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttrValueWithStatus, AttributeId, AttributeUpdates}

/** The node shapes of a Mermaid 11.12 flowchart, and the closest DOT form of each one.
  *
  * This table is the one home of the shape rules. The reader (`ToViewerGraph`), the printer (`FromViewerGraph`), the
  * JVM parser (`MermaidFlowchartParser`) and the settings rules (`MermaidReads`) read it. Thus they cannot drift.
  *
  * Mermaid keeps the name of a shape in `vertex.type`. A bracket form gives one name (`[/ /]` gives `lean_right`). The
  * shape data `id@{ shape: name }` keeps the name that the text has, and a shape has many names (`doc` and `document`).
  * The printer must write the same name back, because the name is the fact that Mermaid reads.
  *
  * The graph keeps a shape in two parts:
  *   - The DOT form (`shape`, and `style=rounded` on a box). A Graphviz engine draws it, and the canvas edits it.
  *   - The Mermaid name, in `MermaidShapeAttr`, only when the DOT form cannot give the name back. Example: `doc` has
  *     the DOT form `note`, and the DOT form `note` has no Mermaid name. The printer writes the Mermaid name only while
  *     the DOT form of the node is still the DOT form of that name. A canvas edit of the shape thus wins.
  */
object MermaidShapes:

  /** A DOT form of a node: the DOT shape, and the rounded corners. Rounded corners count only on a box, because only
    * the box has a Mermaid form with round corners. Use [[formOf]] to make a form.
    */
  final case class DotForm private[MermaidShapes] (shape: String, rounded: Boolean) derives CanEqual

  /** The DOT form of a node with the DOT shape `shape`. The DOT names of a box (`rect`, `rectangle`) become `box`.
    * Graphviz reads a shape name with its case (`Mcircle` is a shape, and `mcircle` is a box), thus the form keeps the
    * case.
    */
  def formOf(shape: String, rounded: Boolean = false): DotForm =
    val s = shape.trim match
      case "rect" | "rectangle" => "box"
      case other                => other
    DotForm(s, rounded && s == "box")

  /** One figure that Mermaid draws: all the names that Mermaid gives it, and its closest DOT form.
    *
    * The first name is the bracket name or the short name. The DOT shape has the spelling of `Shape` (`Mcircle`).
    *
    * @param short   the short name of the Mermaid documentation, when it is not the first name. The shape palette shows
    *                it.
    * @param offered false when the shape palette does not offer the figure (see [[palette]])
    */
  private final case class Figure(
      names:    List[String],
      dotShape: String,
      rounded:  Boolean = false,
      short:    Option[String] = None,
      offered:  Boolean = true
  ):
    def dot: DotForm = formOf(dotShape, rounded)
    def name: String = short.getOrElse(names.head)

  /** The figures of Mermaid 11.12 (`shapesDefs` and the lowercase undocumented shapes of `generateShapeMap`), and the
    * bracket names of the flowchart grammar. An internal name with `_` or an upper-case letter is not in the list
    * unless a bracket form gives it, because the shape data rejects it.
    */
  private val figures: List[Figure] = List(
    // The bracket form `[ ]` (the name `square`) and the shape data `rect` draw the same figure (real Mermaid 11.12,
    // `MermaidShapePreviewSpec`). The round brackets and `rounded` draw the same figure too.
    Figure(List("square", "rect", "proc", "process", "rectangle"), "box", short = Some("rect")),
    Figure(List("round", "rounded", "event"), "box", rounded = true, short = Some("rounded")),
    // Mermaid 11.12 reads `(- -)` as the shape `ellipse`, and then it fails: "No such shape: ellipse".
    Figure(List("ellipse"), "ellipse", offered = false),
    // The shapes of `shapesDefs`. A bracket name comes first when the figure has one.
    Figure(List("stadium", "terminal", "pill"), "ellipse"),
    Figure(List("subroutine", "fr-rect", "subprocess", "subproc", "framed-rectangle"), "folder", short = Some("fr-rect")),
    Figure(List("cylinder", "cyl", "db", "database"), "cylinder", short = Some("cyl")),
    Figure(List("circle", "circ"), "circle"),
    Figure(List("bang"), "star"),
    Figure(List("cloud"), "ellipse"),
    Figure(List("diamond", "diam", "decision", "question"), "diamond", short = Some("diam")),
    Figure(List("hexagon", "hex", "prepare"), "hexagon", short = Some("hex")),
    Figure(List("lean_right", "lean-r", "lean-right", "in-out"), "parallelogram", short = Some("lean-r")),
    // Graphviz has no parallelogram that leans to the left.
    Figure(List("lean_left", "lean-l", "lean-left", "out-in"), "parallelogram", short = Some("lean-l")),
    Figure(List("trapezoid", "trap-b", "priority", "trapezoid-bottom"), "trapezium", short = Some("trap-b")),
    Figure(List("inv_trapezoid", "trap-t", "manual", "trapezoid-top", "inv-trapezoid"), "invtrapezium", short = Some("trap-t")),
    Figure(List("doublecircle", "dbl-circ", "double-circle"), "doublecircle", short = Some("dbl-circ")),
    Figure(List("text"), "plaintext"),
    Figure(List("notch-rect", "card", "notched-rectangle"), "note"),
    Figure(List("lin-rect", "lined-rectangle", "lined-process", "lin-proc", "shaded-process"), "box"),
    Figure(List("sm-circ", "start", "small-circle"), "point"),
    Figure(List("fr-circ", "stop", "framed-circle"), "doublecircle"),
    Figure(List("fork", "join"), "box"),
    Figure(List("hourglass", "collate"), "box"),
    Figure(List("brace", "comment", "brace-l"), "plaintext"),
    Figure(List("brace-r"), "plaintext"),
    Figure(List("braces"), "plaintext"),
    Figure(List("bolt", "com-link", "lightning-bolt"), "box"),
    Figure(List("doc", "document"), "note"),
    Figure(List("delay", "half-rounded-rectangle"), "box", rounded = true),
    Figure(List("h-cyl", "das", "horizontal-cylinder"), "cylinder"),
    Figure(List("lin-cyl", "disk", "lined-cylinder"), "cylinder"),
    Figure(List("curv-trap", "curved-trapezoid", "display"), "box"),
    Figure(List("div-rect", "div-proc", "divided-rectangle", "divided-process"), "box"),
    Figure(List("tri", "extract", "triangle"), "triangle"),
    Figure(List("win-pane", "internal-storage", "window-pane"), "box"),
    Figure(List("f-circ", "junction", "filled-circle"), "point"),
    Figure(List("notch-pent", "loop-limit", "notched-pentagon"), "house"),
    Figure(List("flip-tri", "manual-file", "flipped-triangle"), "invtriangle"),
    Figure(List("sl-rect", "manual-input", "sloped-rectangle"), "box"),
    Figure(List("docs", "documents", "st-doc", "stacked-document"), "note"),
    Figure(List("st-rect", "procs", "processes", "stacked-rectangle"), "box3d"),
    Figure(List("bow-rect", "stored-data", "bow-tie-rectangle"), "cylinder"),
    Figure(List("cross-circ", "summary", "crossed-circle"), "Mcircle"),
    Figure(List("tag-doc", "tagged-document"), "note"),
    Figure(List("tag-rect", "tagged-rectangle", "tag-proc", "tagged-process"), "note"),
    Figure(List("flag", "paper-tape"), "box"),
    Figure(List("odd"), "cds"),
    Figure(List("lin-doc", "lined-document"), "note"),
    // The lowercase undocumented shapes of `generateShapeMap`. The shape data accepts them, but the palette does not
    // offer them: Mermaid 11.12 draws `state` with NaN sizes, `icon` with no node, `choice` with no label, and
    // `anchor` with no figure. `note` is a figure of the state diagrams.
    Figure(List("state"), "box", rounded = true, offered = false),
    Figure(List("choice"), "diamond", offered = false),
    Figure(List("note"), "note", offered = false),
    Figure(List("icon"), "box", offered = false),
    Figure(List("anchor"), "point", offered = false)
  )

  /** The bracket forms of the flowchart grammar, and the name that each one gives to `vertex.type`, as
    * (open, close, name). A parser tries them in this order: a longer open bracket comes before a shorter one.
    */
  val brackets: List[(String, String, String)] = List(
    ("(((", ")))", "doublecircle"),
    ("((", "))", "circle"),
    ("(-", "-)", "ellipse"),
    ("([", "])", "stadium"),
    ("[[", "]]", "subroutine"),
    ("[(", ")]", "cylinder"),
    ("{{", "}}", "hexagon"),
    ("[/", "/]", "lean_right"),
    ("[/", "\\]", "trapezoid"),
    ("[\\", "\\]", "lean_left"),
    ("[\\", "/]", "inv_trapezoid"),
    ("{", "}", "diamond"),
    (">", "]", "odd"),
    ("[", "]", "square"),
    ("(", ")", "round")
  )

  private val bracketByName: Map[String, (String, String)] =
    brackets.map((open, close, name) => name -> (open, close)).toMap

  private val formByName: Map[String, DotForm] =
    figures.flatMap(f => f.names.map(_ -> f.dot)).toMap

  /** Every name of a shape that Mermaid 11.12 reads: the bracket names and the names of the shape data. */
  val names: Vector[String] = figures.flatMap(_.names).distinct.toVector

  /** The Mermaid name that the printer writes for a node with the DOT form `form` and no Mermaid name of its own.
    * Only an exact match is here. Mermaid draws each other DOT shape as a box (see `gx-shape-` in `MermaidAttrKeys`).
    */
  private val nameByForm: Map[DotForm, String] = Map(
    formOf("box")                  -> "square",
    formOf("box", rounded = true)  -> "round",
    formOf("folder")               -> "subroutine",
    formOf("diamond")              -> "diamond",
    formOf("circle")               -> "circle",
    formOf("ellipse")              -> "stadium",
    formOf("stadium")              -> "stadium",
    formOf("cylinder")             -> "cylinder",
    formOf("hexagon")              -> "hexagon",
    formOf("parallelogram")        -> "lean_right",
    formOf("trapezium")            -> "trapezoid",
    formOf("trapezoid")            -> "trapezoid",
    formOf("invtrapezium")         -> "inv_trapezoid",
    formOf("doublecircle")         -> "doublecircle",
    formOf("triangle")             -> "tri",
    formOf("invtriangle")          -> "flip-tri",
    formOf("plaintext")            -> "text",
    formOf("point")                -> "f-circ"
  )

  /** The DOT shapes that have an exact Mermaid name. */
  val dotShapesWithName: Set[String] = nameByForm.keySet.map(_.shape)

  /** The closest DOT form of the Mermaid shape `name`, if Mermaid knows the name. */
  def dotForm(name: String): Option[DotForm] = formByName.get(name)

  /** The bracket form of `name`, as (open, close), if the grammar has one. */
  def bracketsOf(name: String): Option[(String, String)] = bracketByName.get(name)

  /** True when `name` can be the shape of the shape data: a known name with no `_` and no upper-case letter. */
  def isShapeDataName(name: String): Boolean =
    formByName.contains(name) && !name.contains('_') && name == name.toLowerCase

  /** The Mermaid name of the DOT form `form`, when Mermaid has an exact shape for it. */
  def nameOf(form: DotForm): Option[String] = nameByForm.get(form)

  /** True when the graph must keep the Mermaid name `name`, because its DOT form does not give the name back. */
  def needsName(name: String): Boolean =
    dotForm(name).exists(form => !nameOf(form).contains(name))

  /** The Mermaid name that the printer writes for a node: the kept name `kept` while the DOT form of the node is
    * still its DOT form, or else the exact name of the DOT form.
    */
  def printedName(kept: Option[String], form: DotForm): Option[String] =
    kept.filter(name => dotForm(name).contains(form) && writable(name)).orElse(nameOf(form))

  // ---------------------------------------------------------------- the shape palette

  /** One entry of the shape palette of a Mermaid flowchart: one figure that Mermaid draws.
    *
    * @param name    the short name of the Mermaid documentation (`doc`, `lean-r`). The palette shows it.
    * @param aliases each name of the figure
    * @param form    the closest DOT form of the figure
    */
  final case class PaletteShape(name: String, aliases: List[String], form: DotForm) derives CanEqual:
    /** The name that a pick writes: the name that the DOT form gives back, when it is a name of the figure (then the
      * printer writes the brackets, for example `[( )]`), else the short name.
      */
    def written: String = nameOf(form).filter(aliases.contains).getOrElse(name)

  /** The shape palette of a Mermaid flowchart: one entry for each figure that Mermaid 11.12 draws, in the order of the
    * table. Two names that draw the same figure are one entry. The browser oracle (`MermaidShapePreviewSpec`) checks
    * with real Mermaid that each entry draws its own figure.
    */
  val palette: List[PaletteShape] =
    figures.filter(_.offered).map(f => PaletteShape(f.name, f.names, f.dot))

  /** The palette entry of the figure with the name `name` (any name of the figure). */
  def paletteShape(name: String): Option[PaletteShape] = palette.find(_.aliases.contains(name))

  /** The palette entry that a node shows: the figure of the name that the printer writes for the node. None when
    * Mermaid has no figure for the DOT form (Mermaid then draws a box, see `gx-shape-` in `MermaidAttrKeys`).
    *
    * @param shape   the DOT shape of the node, if it has one. A node with no shape is a box.
    * @param rounded the node has `style=rounded`
    * @param kept    the kept Mermaid name of the node
    */
  def shownShape(shape: Option[String], rounded: Boolean, kept: Option[String]): Option[PaletteShape] =
    printedName(kept, formOf(shape.getOrElse("box"), rounded)).flatMap(paletteShape)

  /** The updates of a pick of the palette entry `name` on a selection with the updates `current`.
    *
    * The pick writes the DOT form of the figure (the DOT shape, and the rounded corners of a box) and the Mermaid
    * name when the DOT form does not give it back. Thus a Graphviz engine draws the closest form, and the printer
    * writes the figure. A pick of a box with square corners removes `style=rounded`.
    */
  def pick(current: AttributeUpdates, name: String): AttributeUpdates =
    paletteShape(name).fold(current): p =>
      val single = (v: String) => AttrStatus.Single(AttrValue(v)): AttrValueWithStatus
      val kept   = if needsName(p.written) then single(p.written) else AttrStatus.Missing
      val shaped = current + (Shape.attrId -> single(p.form.shape)) + (MermaidShapeAttr -> kept)
      val corner = current.statuses.get(CornerStyle.attrId)
      if p.form.rounded then shaped + (CornerStyle.attrId -> single("rounded"))
      else if p.form.shape == "box" && corner.exists(c => c == AttrStatus.Multiple || c.exists(_.toString == "rounded")) then
        shaped + (CornerStyle.attrId -> AttrStatus.Missing)
      else shaped

  /** The value of the Mermaid Shape row for a selection with the updates `u`: the name of the palette entry that the
    * nodes show. A selection of different shapes gives `Multiple`. A DOT shape with no Mermaid figure (for example
    * `record`, which Mermaid draws as a box) gives the DOT shape: the row shows the value as text.
    */
  def rowValue(u: AttributeUpdates): AttrValueWithStatus =
    val parts = List(Shape.attrId, CornerStyle.attrId, MermaidShapeAttr).map(id => u.statuses.getOrElse(id, AttrStatus.Missing))
    if parts.contains(AttrStatus.Multiple) then AttrStatus.Multiple
    else
      val List(shape, corner, kept) = parts.map(_.toOption.map(_.toString)): @unchecked
      shownShape(shape, corner.contains("rounded"), kept) match
        case Some(p) => AttrStatus.Single(AttrValue(p.name))
        case None    => shape.fold(AttrStatus.Missing: AttrValueWithStatus)(s => AttrStatus.Single(AttrValue(s)))

  /** The updates after the Mermaid Shape row writes `v`: a pick of a palette entry ([[pick]]), or the reset of the
    * shape. A reset gives the default box: the DOT shape, the kept name and the rounded corners go away.
    */
  def rowWrite(u: AttributeUpdates, v: AttrValueWithStatus): AttributeUpdates = v match
    case AttrStatus.Single(name) => pick(u, name.toString)
    case AttrStatus.Missing      => pick(u, "rect") + (Shape.attrId -> AttrStatus.Missing)
    case AttrStatus.Multiple     => u

  /** The updates of a canvas row after it writes the attribute `written`. A row writes all the attributes of the
    * element, thus only the row knows which one the person changed. A write of the DOT shape removes the kept Mermaid
    * name: the person chose a new shape, also when its DOT form is the same (`lin-rect` and `box` are both a box).
    */
  def afterRowWrite(updates: AttributeUpdates, written: AttributeId): AttributeUpdates =
    if written.value == Shape.attrId.value then updates + (MermaidShapeAttr -> AttrStatus.Missing) else updates

  /** The updates of a write that names only the attributes that change (for example `gx set shape=box`). A write of
    * the DOT shape that says nothing about the Mermaid name removes the kept name.
    */
  def forWrite(updates: AttributeUpdates): AttributeUpdates =
    if updates.statuses.contains(Shape.attrId) && !updates.statuses.contains(MermaidShapeAttr) then
      afterRowWrite(updates, Shape.attrId)
    else updates

  /** True when the printer can write `name`: with brackets, or in the shape data. */
  private def writable(name: String): Boolean = bracketByName.contains(name) || isShapeDataName(name)

end MermaidShapes

/** The Shape row of a Mermaid flowchart that Mermaid draws: the palette of the Mermaid figures (ADR 0005). The value of
  * an option is the short name of a figure ([[MermaidShapes.palette]]). The node keeps a figure as its DOT form and
  * its kept Mermaid name (see [[MermaidShapes.pick]]), thus the row reads and writes these attributes, not
  * `mermaid_shape` alone.
  */
object MermaidShape extends DotAttributeEnum[String]:
  override def attrId: AttributeId = MermaidShapeAttr
  val label   = "Shape"
  val default = "rect"
  def values: Array[String] = MermaidShapes.palette.map(_.name).toArray

/** The links of a Mermaid 11.12 flowchart, and their DOT form.
  *
  * Mermaid reads three facts from a link: the type (the ends), the stroke and the length. The DOT attributes of an
  * arrow can hold all three, thus the graph keeps no Mermaid attribute for a link:
  *
  * | Mermaid                         | DOT                                       |
  * |---------------------------------|-------------------------------------------|
  * | the end `>`, `o`, `x`, none     | `arrowhead` `normal`, `dot`, `tee`, `none` |
  * | both ends (`<-->`, `o--o`)      | the same `arrowtail`                      |
  * | the stroke `thick`, `dotted`, `invisible` | `style` `bold`, `dashed`, `invis` |
  * | the length (`--->` is 2)        | `minlen`                                  |
  *
  * Graphviz has no cross. `tee` is the closest arrowhead.
  */
object MermaidLinks:

  /** The mark at one end of a link. */
  enum End derives CanEqual:
    case NoEnd, Point, Circle, Cross

  /** The stroke of a link. The name is the name of Mermaid (`edge.stroke`). */
  enum Stroke derives CanEqual:
    case normal, thick, dotted, invisible

  /** One link, as Mermaid reads it.
    *
    * @param end    the mark at the end. `NoEnd` is the type `arrow_open`.
    * @param double true when the start has the same mark (`<-->`, `o--o`, `x--x`)
    * @param length the length, from 1. `--->` has the length 2. Mermaid reads at most 10.
    */
  final case class Link(end: End, double: Boolean, stroke: Stroke, length: Int) derives CanEqual:

    /** The type of the link, as Mermaid names it (`edge.type`). */
    def typeName: String =
      val single = end match
        case End.NoEnd  => "arrow_open"
        case End.Point  => "arrow_point"
        case End.Circle => "arrow_circle"
        case End.Cross  => "arrow_cross"
      if double && end != End.NoEnd then s"double_$single" else single

    /** The link token of the text, for example `-->`, `o-.-o`, `====` or `~~~`. An invisible link has no ends. */
    def token: String =
      val n = 1 max length min MaxLength
      def endChar(e: End) = e match
        case End.Point  => ">"
        case End.Circle => "o"
        case End.Cross  => "x"
        case End.NoEnd  => ""
      def startChar = end match
        case End.Point => "<"
        case other     => endChar(other)
      val start = if double && end != End.NoEnd then startChar else ""
      stroke match
        case Stroke.invisible => "~" * (n + 2)
        case Stroke.normal    => if end == End.NoEnd then "-" * (n + 2) else start + "-" * (n + 1) + endChar(end)
        case Stroke.thick     => if end == End.NoEnd then "=" * (n + 2) else start + "=" * (n + 1) + endChar(end)
        case Stroke.dotted    => start + "-" + "." * n + "-" + endChar(end)

  /** The longest link that Mermaid reads. Mermaid reads a longer link as this length. */
  val MaxLength = 10

  /** The link of the Mermaid facts of an edge (`edge.type`, `edge.stroke`, `edge.length`). An unknown value is the
    * default: an arrow, the normal stroke, the length 1.
    */
  def fromFacts(typeName: Option[String], stroke: Option[String], length: Option[Int]): Link =
    val t      = typeName.getOrElse("arrow_point")
    val double = t.startsWith("double_")
    val end = t.stripPrefix("double_") match
      case "arrow_open"   => End.NoEnd
      case "arrow_circle" => End.Circle
      case "arrow_cross"  => End.Cross
      case _              => End.Point
    val s = stroke.flatMap(v => Stroke.values.find(_.toString == v)).getOrElse(Stroke.normal)
    Link(end, double, s, length.getOrElse(1) max 1 min MaxLength)

  /** The link of a link token of the text, as `FlowDB.destructEndLink` of Mermaid 11.12 reads it. `None` when the
    * token is not a link token.
    */
  def decode(token: String): Option[Link] =
    val str = token.trim
    Option.when(Token.matches(str)):
      var line = str.dropRight(1)
      val (end, double) = str.last match
        case 'x' => (End.Cross, str.startsWith("x"))
        case '>' => (End.Point, str.startsWith("<"))
        case 'o' => (End.Circle, str.startsWith("o"))
        case _   => (End.NoEnd, false)
      if double then line = line.drop(1)
      val dots = line.count(_ == '.')
      val stroke =
        if dots > 0 then Stroke.dotted
        else if line.startsWith("~") then Stroke.invisible
        else if line.startsWith("=") then Stroke.thick
        else Stroke.normal
      val length = if dots > 0 then dots else line.length - 1
      Link(end, double, stroke, length max 1 min MaxLength)

  /** The link tokens of the lexer of Mermaid 11.12 (`LINK` of `flow.jison`). */
  val TokenPattern: String = """[xo<]?--+[-xo>]|[xo<]?==+[=xo>]|[xo<]?-?\.+-[xo>]?|~~~+"""
  private val Token = TokenPattern.r

  // ---------------------------------------------------------------- the DOT form

  /** The DOT attribute that holds the length of a link. The app has no `DotAttribute` for it. */
  val MinLenAttr: AttributeId = AttributeId("minlen")

  /** The DOT attributes of an arrow that give the facts of its link: the ends (`arrowhead`, `arrowtail` and `dir`, see
    * `effectiveEdgeMarkers`), the stroke (`style`) and the length (`minlen`). The settings rules (`MermaidReads`) read
    * this list.
    */
  val dotAttributes: Set[AttributeId] =
    Set(ArrowHead.attrId, ArrowTail.attrId, Dir.attrId, Style.attrId, MinLenAttr)

  /** The DOT arrow type of an end, or `None` for the default arrow (`normal`). */
  def dotArrow(end: End): Option[String] = end match
    case End.NoEnd  => Some("none")
    case End.Point  => None
    case End.Circle => Some("dot")
    case End.Cross  => Some("tee")

  /** The end that Mermaid draws for the DOT arrow type `arrow`. Each other DOT arrow is an arrow point. */
  def endOf(arrow: String): End = arrow.trim match
    case "none"         => End.NoEnd
    case "dot" | "odot" => End.Circle
    case "tee"          => End.Cross
    case _              => End.Point

  /** The DOT value of the end `end` that the reader (`ToViewerGraph`) gives to the head of an arrow: no value (the
    * default `vee` of the app) for an arrow point.
    */
  def headValue(end: End): String = dotArrow(end).getOrElse(ArrowHead.default.toString)

  /** The DOT value of the end `end` that the reader gives to the tail of an arrow: `normal` for an arrow point (a
    * link with two ends), and no value (the default `none`) for no end.
    */
  def tailValue(end: End): String = end match
    case End.NoEnd => ArrowTail.default.toString
    case other     => dotArrow(other).getOrElse("normal")

  /** The DOT style of a stroke, or `None` for the normal stroke. */
  def dotStyle(stroke: Stroke): Option[String] = stroke match
    case Stroke.normal    => None
    case Stroke.thick     => Some("bold")
    case Stroke.dotted    => Some("dashed")
    case Stroke.invisible => Some("invis")

  /** The DOT style of the stroke `stroke` that the reader gives to an arrow: no value (the default `solid`) for the
    * normal stroke.
    */
  def strokeValue(stroke: Stroke): String = dotStyle(stroke).getOrElse(EdgeStyle.default.toString)

  /** The stroke of the DOT style `style` (a list such as `dashed,bold`). An invisible arrow wins, then a bold one.
    * Mermaid has one dotted stroke, thus `dashed` and `dotted` are both `dotted`.
    */
  def strokeOf(style: String): Stroke =
    val parts = style.split(',').map(_.trim).toSet
    if parts.contains("invis") then Stroke.invisible
    else if parts.contains("bold") then Stroke.thick
    else if parts.contains("dashed") || parts.contains("dotted") then Stroke.dotted
    else Stroke.normal

  /** The length of the DOT `minlen` value. A value that is not a whole number gives 1. */
  def lengthOf(minlen: String): Int =
    minlen.trim.toDoubleOption.map(v => math.round(v).toInt).getOrElse(1) max 1 min MaxLength

end MermaidLinks
