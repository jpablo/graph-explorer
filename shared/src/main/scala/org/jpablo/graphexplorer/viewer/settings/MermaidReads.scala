package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidBackground, MermaidFontFamily, MermaidFontSize, MermaidLinks, MermaidShape, MermaidShapes, MermaidTheme}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The attributes that the Mermaid printer writes and that Mermaid draws (ADR 0005).
  *
  * The lists follow `FromViewerGraph`: the shape table (`MermaidShapes`, with the round brackets of a rounded box), the
  * style line of a node (`nodeStyleDirectiveCss`), the `click` line of a URL and the direction of the flowchart. An
  * arrow has its label, the `linkStyle` line (`edgeStyleDirectiveCss`) and the link token (`MermaidLinks`). A group has
  * its title and the style line of the subgraph (`groupStyleDirectiveCss`).
  *
  * The printer also writes the `click` line for the URL of a group, but Mermaid draws no link on a subgraph. Thus
  * [[group]] does not have `URL`.
  *
  * The shape palette reads `MermaidShapes` ([[rule]]): a Mermaid flowchart that Mermaid draws offers the Mermaid
  * figures, and the other pairs of a source language and a drawer offer the Graphviz shapes with an exact Mermaid
  * shape.
  */
object MermaidReads:

  /** The graph attributes of the init directive (`MermaidInitDirective`): the theme, the font, the font size and the
    * background. Only Mermaid reads them. Graphviz ignores them, and the 3D view too.
    */
  val theme: Map[AttributeId, String] = Map(
    MermaidTheme.attrId      -> "the Mermaid theme",
    MermaidFontFamily.attrId -> "the Mermaid font",
    MermaidFontSize.attrId   -> "the Mermaid font size",
    MermaidBackground.attrId -> "the Mermaid background"
  )

  /** The graph attributes that Mermaid draws: the title, the direction and the init directive. These are also the
    * graph attributes that a Mermaid flowchart keeps: its printer writes these and no other graph attribute.
    */
  val diagram: Set[AttributeId] = Set(Label.attrId, Rankdir.attrId) ++ theme.keySet

  /** The node attributes that Mermaid draws. */
  val node: Set[AttributeId] = Set(
    Label.attrId,
    Shape.attrId,
    CornerStyle.attrId,
    FillColor.attrId,
    Color.attrId,
    PenWidth.attrId,
    BorderStyle.attrId,
    FontColor.attrId,
    FontName.attrId,
    FontSize.attrId,
    InvisibleStyle.attrId,
    URL.attrId
  )

  /** The arrow attributes that Mermaid draws: the label, the `linkStyle` line, and the attributes of the link token. */
  val arrow: Set[AttributeId] =
    Set(Label.attrId, Color.attrId, PenWidth.attrId, FontColor.attrId, FontName.attrId, FontSize.attrId) ++
      MermaidLinks.dotAttributes

  /** The group attributes that Mermaid draws: the title, and the style line of the subgraph. */
  val group: Set[AttributeId] =
    Set(Label.attrId, FillColor.attrId, PenColor.attrId, Color.attrId, PenWidth.attrId, FontColor.attrId, FontName.attrId, FontSize.attrId)

  /** True when Mermaid draws the attribute `id` of an element of kind `kind`. A table cell has no list yet. */
  def reads(kind: Kind, id: AttributeId): Boolean =
    val ids = kind match
      case Kind.Diagram => diagram
      case Kind.Node    => node
      case Kind.Arrow   => arrow
      case Kind.Group   => group
      case Kind.Cell    => Set.empty[AttributeId]
    kind == Kind.Cell || ids.exists(_.value == id.value)

  /** The rule of Mermaid for the row `attr` of the kind `kind`, or for its option `option` (ADR 0005).
    *
    * The Shape rows read the shape table (`MermaidShapes`):
    *   - The Mermaid Shape row ([[MermaidShape]]) and its figures apply only to a Mermaid flowchart that Mermaid draws.
    *   - The Graphviz Shape row does not apply there: the Mermaid Shape row replaces it.
    *   - A Graphviz shape with an exact Mermaid shape applies everywhere else. Another Graphviz shape applies only to a
    *     DOT source that Graphviz draws: Mermaid draws it as a box, and a Mermaid flowchart cannot keep it as a
    *     Mermaid shape.
    *
    * The rows of the Diagram panel follow the drawer, not the source language (ADR 0005, "What the UI does"):
    *   - A row of the init directive ([[theme]]) applies only when Mermaid draws. A DOT source keeps its value as a
    *     graph attribute, and the printer writes it in the directive when Mermaid draws the DOT source.
    *   - A Mermaid flowchart keeps only the graph attributes of [[diagram]]. Each other row fails on the language of
    *     a flowchart, also when Graphviz draws it (the Graphviz renderer, or the Manual mode): the next parse of the
    *     text loses the value.
    *
    * An end or a stroke of an arrow applies only when it is exact ([[linkValue]], [[inexactLink]]). Each other row and
    * option applies when Mermaid draws it ([[reads]], [[readsOption]]), else not with Mermaid.
    */
  def rule(kind: Kind, attr: DotAttribute[?], option: Option[String]): Rule =
    val id = attr.attrId.value
    if kind == Kind.Node && id == MermaidShape.attrId.value then mermaidShapes
    else if kind == Kind.Node && id == Shape.attrId.value then option.filterNot(exact).fold(graphvizShapes)(onlyGraphviz)
    else if kind == Kind.Node && id == CornerStyle.attrId.value then nodeCorner(option)
    else if kind == Kind.Diagram then
      theme.collectFirst { case (k, what) if k.value == id => Rule.drawers(_ == Drawer.Mermaid, what) }.getOrElse:
        if reads(kind, attr.attrId) then Rule.always
        else Rule.inLanguages(notKept, Language.Dot) && Rule.drawers(_ != Drawer.Mermaid, "this setting")
    else
      option.flatMap(o => linkValue(kind, attr, o).filter(_ != o).map(v => (o, v))) match
        case Some((o, v)) => inexactLink(attr, o, v)
        case None =>
          val drawn = option.fold(reads(kind, attr.attrId))(o => readsOption(kind, attr, o))
          if drawn then Rule.always
          else Rule.drawers(_ != Drawer.Mermaid, option.fold("this setting")(o => s"this value ($o)"))

  /** The Corner row of a node and its options, with Mermaid. The printer writes only the rounded corners of a box: the
    * round brackets `( )` (`MermaidShapes.formOf`). Mermaid draws no diagonals, and no corner of another shape. Real
    * Mermaid 11.12 shows this (`SettingsBrowserOracleSpec`, the node rules with Mermaid). A node with no shape is a
    * box.
    */
  private def nodeCorner(option: Option[String]): Rule =
    val roundedBox =
      Rule.drawersWhy(_ != Drawer.Mermaid, _ => "Mermaid draws the rounded corners only on a box.") ||
        Rule.onlyShapes("rounded corners", Shape.box)
    if option.contains(CornerStyle.diagonals.toString) then Rule.drawers(_ != Drawer.Mermaid, "this value (diagonals)")
    else roundedBox

  /** The value of the row `attr` that Mermaid draws for the option `option` of an arrow end or stroke: the DOT value
    * that the Mermaid reader gives for its mark (`MermaidLinks`). The value is `option` when the option is exact. None
    * for another row.
    *
    * A link of Mermaid has four end marks and four strokes. Thus the head offers `vee` (the arrow point, the default),
    * `none`, `dot` (the circle) and `tee` (the cross). The tail offers `none` (the default), `normal`, `dot` and `tee`.
    * The stroke offers `solid`, `dashed`, `bold` and `invis`. Example: Mermaid draws `odot` as `dot`, `box` as the
    * arrow point, and `dotted` as `dashed`.
    */
  def linkValue(kind: Kind, attr: DotAttribute[?], option: String): Option[String] =
    val id = attr.attrId.value
    if kind != Kind.Arrow then None
    else if id == ArrowHead.attrId.value then Some(MermaidLinks.headValue(MermaidLinks.endOf(option)))
    else if id == ArrowTail.attrId.value then Some(MermaidLinks.tailValue(MermaidLinks.endOf(option)))
    else if id == EdgeStyle.attrId.value then Some(MermaidLinks.strokeValue(MermaidLinks.strokeOf(option)))
    else None

  /** The rule of an end or a stroke `option` that Mermaid draws as the value `drawnAs` (ADR 0005, the options of an
    * arrow). Only the exact values show, one for each mark, as in the shape palette:
    *   - A Mermaid flowchart cannot keep the option: the printer writes the mark, and the reader gives `drawnAs` back.
    *   - A DOT source keeps it, but Mermaid draws `drawnAs`. When `drawnAs` is the default of the row, the option has no
    *     effect.
    */
  private def inexactLink(attr: DotAttribute[?], option: String, drawnAs: String): Rule =
    val why =
      if drawnAs == attr.default.toString then s"Mermaid does not read this value ($option)."
      else s"Mermaid draws this value ($option) as $drawnAs."
    Rule.inLanguages(s"A Mermaid flowchart has no link for this value ($option).", Language.Dot) &&
      Rule.drawersWhy(_ != Drawer.Mermaid, _ => why)

  /** The reason of a Diagram row that a Mermaid flowchart does not keep. */
  val notKept = "A Mermaid flowchart does not keep this setting."

  /** True when the Graphviz shape `shape` has an exact Mermaid shape: the Mermaid name gives the same DOT form back. */
  def exact(shape: String): Boolean = MermaidShapes.nameOf(MermaidShapes.formOf(shape)).isDefined

  /** The Mermaid Shape row and its figures: a Mermaid flowchart that Mermaid draws. */
  private val mermaidShapes: Rule =
    Rule.inLanguages("A DOT source has no Mermaid shapes.", Language.MermaidFlowchart) &&
      Rule.drawersWhy(_ == Drawer.Mermaid, d => s"${d.name} draws the closest Graphviz shape of a Mermaid shape.")

  /** The Graphviz Shape row, and a Graphviz shape with an exact Mermaid shape: each pair of a source language and a
    * drawer except a Mermaid flowchart that Mermaid draws. The reason comes from the first alternative.
    */
  private val graphvizShapes: Rule =
    Rule.drawersWhy(_ != Drawer.Mermaid, _ => "Mermaid draws the shapes of a Mermaid flowchart with their Mermaid names.") ||
      Rule.inLanguages("", Language.Dot)

  /** A Graphviz shape with no exact Mermaid shape: a DOT source that Graphviz draws. */
  private def onlyGraphviz(shape: String): Rule =
    Rule.inLanguages(s"A Mermaid flowchart has no Mermaid shape for this shape ($shape).", Language.Dot) &&
      Rule.drawersWhy(_ != Drawer.Mermaid, _ => s"Mermaid does not draw this shape ($shape).")

  /** True when Mermaid draws the option `option` of the row `attr`: Mermaid reads the row, and the option is exact. An
    * end or a stroke of an arrow is exact when Mermaid draws it as itself ([[linkValue]]): for example, Mermaid draws
    * `arrowhead=box` as the default arrow point, and `style=tapered` as the normal stroke. The default of a row is
    * exact. Each other option is exact.
    */
  def readsOption(kind: Kind, attr: DotAttribute[?], option: String): Boolean =
    reads(kind, attr.attrId) && linkValue(kind, attr, option).forall(_ == option)
