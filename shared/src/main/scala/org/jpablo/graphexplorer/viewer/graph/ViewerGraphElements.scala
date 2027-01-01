package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes.{fromExpandedAttributes, fromExpandedScope, fromStyleString, subAttributeIds}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, FillColor, Style}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import upickle.default.*

import scala.collection.immutable.VectorMap

/** Internal representation of a graph in the viewer.
  *   - style attribute: only for the tokens with no sub-attribute (for example `tapered`). A group can also have
  *     `style=solid` from an edit, and a Mermaid element can have the style of its text
  *   - sub-attributes: supported
  *   - style inheritance (with sub-attributes): supported
  *   - default attributes: supported
  *   - meaning of missing or empty style attribute: inherit from global defaults (or hardcoded)
  *   - `fillcolor` of a node: only with a style that fills, for example `filled` (the printer asserts this). The value
  *     can be `none`. With a `kind`, the node can also have a `fillcolor` that the drawing does not use, because the
  *     look can fill the node (see `isFilledWith`)
  *   - `fillcolor` of an arrow: the value of the text, with each style. Graphviz draws the ends of the arrow with it, and
  *     `none` gives open ends
  *   - `fillcolor` of a group or of the root graph: the value of the text, which a nested group inherits. It does not
  *     tell that the group has a fill (see `isFilled`)
  */
case class ViewerGraphElements(
    nodes: VectorMap[NodeId, ViewerNode] = VectorMap.empty,
    // arrow endpoints should already be in nodes
    arrows: Map[ArrowId, Arrow] = Map.empty,
    // membership to the top-level graph is implicit
    // i.e. if an element is not in memberships, it belongs to top-level graph
    memberships: Map[GroupMemberId, GroupId] = Map.empty,
    // The subgraph an ARROW was declared in (innermost). Arrows absent here
    // belong to the top-level graph. Kept separate from `memberships` so the
    // GroupMemberId-based selection/visibility machinery is untouched — but
    // the DOT round-trip must preserve it: layout engines like fdp lay out
    // clusters separately, so an intra-cluster edge re-serialized at top
    // level changes the whole drawing ("wrong ownership of arrows").
    arrowMemberships: Map[ArrowId, GroupId] = Map.empty,
    groups:      Map[GroupId, ViewerGroup] = Map.empty,
    //
    graphAttributes: Attributes = Attributes.empty,
    // Global style
    defaultNodeAttributes:  Attributes = Attributes.empty,
    defaultArrowAttributes: Attributes = Attributes.empty,
    /** Node references in same-rank subgraphs, independent of the nodes' structural parents. */
    rankMembers: Map[GroupId, Set[NodeId]] = Map.empty,
    /** The places of the graph attribute statements among the subgraphs (see [[AttributePlaces]]). */
    attributePlaces: AttributePlaces = AttributePlaces.empty,
    /** The `node [...]` and `edge [...]` statements of the DOT text (see [[SourceDefaults]]). A graph from a Mermaid text
      * has none.
      */
    sourceDefaults: SourceDefaults = SourceDefaults.empty
//    defaultGroupAttributes: Attributes = Attributes.empty
) derives ReadWriter

/** The place of each graph attribute statement among the child subgraphs of its scope (the root or a group).
  *
  * In cgraph, a subgraph copies the graph attributes of its parent when the parser makes it. Thus the place of a
  * statement among the subgraphs is part of the meaning: a subgraph before `graph [labelloc=b]` does not get `b`.
  *
  * A place is the `_gvid` of the first child subgraph after the statement. [[AttributePlaces.AfterAll]] puts the
  * statement after all child subgraphs. An attribute with no place goes at the top of its scope: for example an
  * attribute from the Mermaid reader, or a new key that an edit adds. The writer puts a statement before the first
  * child subgraph with a `_gvid` at or above the place. Thus a place that names no child subgraph (for example after
  * the removal of that subgraph) is not an error. A child subgraph with no `_gvid` (a new group) comes last.
  *
  * @param root
  *   the places of the root attributes (`graphAttributes`)
  * @param groups
  *   the places of the own attributes of each group
  */
case class AttributePlaces(
    root:   Map[AttributeId, Int] = Map.empty,
    groups: Map[GroupId, Map[AttributeId, Int]] = Map.empty
) derives ReadWriter

object AttributePlaces:
  val empty: AttributePlaces = AttributePlaces()

  /** The place after all child subgraphs of the scope. */
  val AfterAll: Int = Int.MaxValue

object ViewerGraphElements:

  implicit val nodeMapRW: ReadWriter[VectorMap[NodeId, ViewerNode]] =
    readwriter[Map[String, ViewerNode]].bimap[VectorMap[NodeId, ViewerNode]](
      _.map { case (k, v) => k.value -> v },
      map => VectorMap.from(map.map { case (k, v) => NodeId(k) -> v })
    )

  val defaultRootId = GroupId("G")
  val minimal       = ViewerGraphElements()

  extension (elements: ViewerGraphElements)

    /** Combines the style sub-attributes into a single "style" attribute, simulating style inheritance.
      *
      * This is done when converting from ViewerGraph to DOT format.
      *
      * The convention is: ViewerGraph contains expanded sub-attributes, while DOT uses a single "style" attribute.
      *
      * The challenge is that while DOT internally combines attributes (local / global), it doesn't do that with style-subattributes.
      *
      * For example:
      *
      *    digraph "G" { node[shape=rectangle, style="rounded"] "a" [style="dashed"]; }
      *
      * style="dashed" replaces style="rounded", instead of combining them.
      *
      * Simulating inheritance requires this:
      *
      *   digraph "G" { node[shape=rectangle, style="rounded"] "a" [style="dashed,rounded"]; }
      */
    def combineStyleAttributes: ViewerGraphElements =
      // Extract defaults for style sub-attributes so elements can inherit them
      val nodeDefaultsSubAttrs  = fromExpandedAttributes(elements.defaultNodeAttributes)
      val arrowDefaultsSubAttrs = fromExpandedAttributes(elements.defaultArrowAttributes)
      val graphSubAttrs         = fromExpandedAttributes(elements.graphAttributes)
      // A default `style` with `radial` (for example) fills each node that has no style of its own.
      val nodeDefaultsFill = StyleSubAttributes.hasFillTokenWithoutPart(elements.defaultNodeAttributes)

      elements.copy(
        nodes = elements.nodes.transform { (_, n) =>
          n.modifyAttrs.using(attrs => combineNodeAttributes(attrs, nodeDefaultsSubAttrs, nodeDefaultsFill))
        },
        arrows = elements.arrows.transform { (_, a) =>
          a.modifyAttrs.using(attrs => combineAttributes(attrs, arrowDefaultsSubAttrs))
        },
        groups = elements.groups.transform { (_, g) => g.modifyAttrs.using(combineAttributes(_, hasParent = true)) },
        graphAttributes = combineAttributes(elements.graphAttributes, hasParent = false),
        defaultNodeAttributes  = combineDefaultAttributes(elements.defaultNodeAttributes, nodeDefaultsSubAttrs),
        defaultArrowAttributes = combineDefaultAttributes(elements.defaultArrowAttributes, arrowDefaultsSubAttrs)
      )

    /** The base of the element `id`: the values that the default statements of the DOT text give to it, in the form of the
      * values of an element (ADR 0007). The `style` is in its parts, as after a load. An element with no values of its own
      * has these values.
      *
      * The base has no empty value, because an empty value stops a default. A `label` is the exception: an empty label of
      * a node is a label. The value `\N` of a `label` is the default of Graphviz, thus the base does not have it.
      *
      * Two values are different from the values of a loaded element:
      *   - The `fillcolor` stays, also when the base has no fill. An own `style=filled` uses it.
      *   - The ports are the attributes `tailport` and `headport`. A loaded arrow has them in its fields.
      */
    def baseOf(id: ElementId): Attributes =
      if elements.sourceDefaults.statements.isEmpty then Attributes.empty
      else VizViewerGraphElements.loadedDefaults(elements.sourceDefaults.valuesOf(reaching(id)))

    /** The base of a new node or a new arrow at the end of the group `parent`, or of the root graph (see [[baseOf]]). */
    private[graph] def baseOfNew(target: DefaultTarget, parent: Option[GroupId]): Attributes =
      val source = elements.sourceDefaults
      if source.statements.isEmpty then Attributes.empty
      else
        val scopes = SourceDefaults.scopesOf(parent, elements.memberships)
        VizViewerGraphElements.loadedDefaults(source.valuesOf(source.atTheEndOf(scopes, target)))

    /** The default statements that reach the element `id` at its present place (see [[SourceDefaults.reaching]]). */
    def reaching(id: ElementId): Vector[StatementId] =
      elements.sourceDefaults.reaching(id, scopesOf(id))

    /** The default statement that gives the base of the element `id` its value for `key`: the last statement that reaches
      * the element and has the attribute. A part of the style comes from the statement with the last `style`.
      */
    private[graph] def statementOf(id: ElementId, key: AttributeId): Option[DefaultStatement] =
      val written = if StyleSubAttributes.subAttributeIds(key) then Style.attrId else key
      reaching(id).reverseIterator.flatMap(elements.sourceDefaults.statements.get).find(_.values.contains(written))

    /** The groups that hold the element `id`, from the outer group to the inner group. */
    def scopesOf(id: ElementId): Vector[GroupId] =
      val parent = id match
        case member: GroupMemberId => elements.memberships.get(member)
        case arrow: ArrowId        => elements.arrowMemberships.get(arrow)
      SourceDefaults.scopesOf(parent, elements.memberships)

    /** The base of the element `id` in the form of [[combineStyleAttributes]]: the `style` is one text again. A text patch
      * compares it with the values that it writes.
      */
    def writtenBaseOf(id: ElementId): Attributes =
      writtenStyle(baseOf(id))

    /** The elements with no default statements of the source: each element keeps its values, and its base is empty. Use it
      * for a graph whose text has no such statement, for example after a print of the whole text.
      */
    def withoutSourceDefaults: ViewerGraphElements =
      elements.copy(sourceDefaults = SourceDefaults.empty)

    /** The style of a group with the attributes `group`: its own style, or else the style of the look of its `kind`
      * (ADR 0006). None when the two have no style.
      */
    private def ownOrLook[A](styleOf: Attributes => Option[A])(group: Attributes): Option[A] =
      styleOf(group).orElse(Notation.of(elements).flatMap(n => styleOf(n.groups.lookOf(group))))

    /** The style that the group `id` gets from the scopes above it: its parent group, then the parent of that group, up to
      * the root graph. The nearest scope with a style decides, because the `style` of a subgraph replaces the whole
      * `style` of its parent. Under a notation, a parent group with no style of its own has the style of its look. This
      * rule does not apply to the root graph: a `kind` gives the root graph no look.
      *
      * A `style` statement after the group does not reach it (see [[AttributePlaces]]). A group with no `_gvid` (a new
      * group) comes after its siblings, as in the writer.
      *
      * @param styleOf
      *   the style of one scope or of one look, or None when the attributes have no style
      */
    private def nearestStyle[A](id: GroupId)(styleOf: Attributes => Option[A]): Option[A] =
      nearest(id, Style.attrId)(styleOf)

    /** The value of the attribute `key` that the drawing of the group `id` uses: its own value, else the value of the look
      * of its `kind`, else the value of the nearest scope above it that has one. The load keeps no own value that is equal
      * to the inherited value, thus the attributes of a group do not give each value of its drawing.
      */
    def drawnGroupValue(id: GroupId, key: AttributeId): Option[AttrValue] =
      val valueOf = (attrs: Attributes) => attrs.get(key)
      elements.groups.get(id).flatMap(g => ownOrLook(valueOf)(g.attributes)).orElse(nearest(id, key)(valueOf))

    /** The value of the attribute `key` in the nearest scope above the group `id`, by the rules of [[nearestStyle]]. */
    private def nearest[A](id: GroupId, key: AttributeId)(valueOf: Attributes => Option[A]): Option[A] =
      // `path` stops the walk at a cycle in the memberships.
      def walk(child: GroupId, path: Set[GroupId]): Option[A] =
        val parent = elements.memberships.get(child).filter(p => elements.groups.contains(p) && !path(p))
        def value  = parent.fold(valueOf(elements.graphAttributes))(p => ownOrLook(valueOf)(elements.groups(p).attributes))
        val places = parent.fold(elements.attributePlaces.root)(elements.attributePlaces.groups.getOrElse(_, Map.empty))
        val order  = elements.groups.get(child).fold(NoGvid)(g => gvidOrder(g.attributes))
        val reaches = places.get(key).forall(place => place != AttributePlaces.AfterAll && place <= order)
        Option.when(reaches)(value).flatten.orElse(parent.flatMap(p => walk(p, path + p)))
      walk(id, Set(id))

    /** True when the drawing fills the group `id` (see [[isFilledWith]]). The `fillcolor` does not decide: a group can
      * have a color with no fill, for example a color that fills only a nested group.
      */
    def isFilled(id: GroupId): Boolean =
      elements.groups.get(id).exists(g => isFilledWith(id, g.attributes))

    /** True when the drawing fills the node or the group `id` while the element has the attributes `attrs`. Under a
      * notation (ADR 0006), an element with no style of its own has the style of its look.
      *
      *   - A node: its style decides, or else its look. The graph defaults give each part that is not there. The value
      *     `none` of the used color turns off a `filled` style. The rule does not read the place of the node in the graph,
      *     because the grades of a notation give only colors to a node.
      *   - A group: the nearest scope with a style decides, from the group up to the root graph (see [[nearestStyle]]).
      *
      * This is the only definition of the rule. Its law: the source graph and `Notation.drawn` of that graph give the same
      * result for each element.
      *
      * The drawn graph has all the groups. The rule does not know that [[Notation.view]] removes the groups that the
      * labels show. The function reads only the element and its parents, thus a caller can use it for each element.
      */
    private[graph] def isFilledWith(id: GroupMemberId, attrs: Attributes): Boolean =
      id match
        case _: NodeId =>
          val look = Notation.of(elements).fold(Attributes.empty)(_.nodes.lookOf(attrs))
          Notation.fills(look, attrs, defaults = fromExpandedAttributes(elements.defaultNodeAttributes))
        case group: GroupId =>
          ownOrLook(ownFill)(attrs).orElse(nearestStyle(group)(ownFill)).contains(true)

    /** True when the own `style` of the group `id` changes nothing. The printer then leaves it out. The elements come from
      * [[combineStyleAttributes]]. The `style` changes nothing when all these conditions are true:
      *   - It is `solid`.
      *   - The group has no `kind`. With a `kind`, the `solid` replaces the look (see [[keptStyle]]).
      *   - The scopes above the group give it no style, or `solid`. Under a notation, the look of a parent group is also
      *     such a style (see [[nearestStyle]]).
      *   - This build knows the notation of the root graph, or the root graph names no notation. A newer build can know
      *     the notation, and its looks can have a style. The reader has the same rule (`hasNotation` in
      *     `ToViewerGraph.scala`).
      */
    def isNeedlessSolid(id: GroupId): Boolean =
      def isSolid(style: String): Boolean = style == BorderStyle.default.toString
      // A scope has its style in `style`, and a look has it in the parts.
      def styleText(attrs: Attributes): Option[String] =
        attrs.get(Style.attrId).map(_.toString).orElse(fromExpandedAttributes(attrs).toStyleStrings)
      def hasUnknownNotation: Boolean =
        elements.graphAttributes.get(Notation.NotationAttribute).exists(_.toString.nonEmpty) && Notation.of(elements).isEmpty
      elements.groups.get(id).map(_.attributes).exists: own =>
        own.get(Style.attrId).exists(s => isSolid(s.toString)) && !hasKind(own) && !hasUnknownNotation &&
          nearestStyle(id)(styleText).forall(s => s.isEmpty || isSolid(s))

    /** The own `fillcolor` of the node or the group `id` when the drawing uses it. Read the fill color of a group, or of a
      * node with a `kind`, here and not in its attributes.
      *
      *   - A group uses its `fillcolor` when the drawing fills the group (see [[isFilledWith]]).
      *   - A node with a `kind` uses its `fillcolor` when the drawing fills the node, or when the value is `none`.
      *   - A node with no `kind` always uses its `fillcolor`. The load removes an unused one, and a Mermaid node can have a
      *     `fillcolor` with no fill part.
      */
    def ownFillColor(id: GroupMemberId): Option[AttrValue] =
      id match
        case node: NodeId =>
          val attrs = elements.nodes.get(node).fold(Attributes.empty)(_.attributes)
          attrs.get(FillColor).filter(c => !hasKind(attrs) || c.toString == FillColor.none || isFilledWith(node, attrs))
        case group: GroupId =>
          elements.groups.get(group).flatMap(_.attributes.get(FillColor)).filter(_ => isFilled(group))

  /** The values `values` of default statements in the form of [[combineStyleAttributes]]. The printer compares the values of
    * an element with them.
    */
  private[graph] def writtenValues(values: Attributes): Attributes =
    writtenStyle(VizViewerGraphElements.loadedDefaults(values))

  private def writtenStyle(attrs: Attributes): Attributes =
    combineAttributes(attrs, fromExpandedAttributes(Attributes.empty))

  /** The fill of a scope (a group or the root graph) with the attributes `attrs`: true for `filled`, `radial`, `striped`
    * or `wedged`. None when `attrs` have no style. The look of the scope or its parent then gives the fill (see
    * [[isFilled]]).
    */
  private[viewer] def ownFill(attrs: Attributes): Option[Boolean] =
    Option.when(Notation.hasStyle(attrs)):
      val parts = fromExpandedScope(attrs)
      // With no part, the printer writes the `style` attribute as it is, for example a `style=filled` that an edit
      // writes to the root graph.
      val style = if parts == StyleSubAttributes.missing then fromStyleString(attrs.get(Style).map(_.toString)) else parts
      style.fill.is(true) || StyleSubAttributes.hasFillTokenWithoutPart(attrs)

  /** Collapses only the own sub-attributes of a group or of the root graph into `style`, with no inheritance: the own
    * `style` of a subgraph replaces the whole `style` of its parent.
    *
    * @param hasParent
    *   true for a group. A group with only default parts gets `solid`, because it can get a style from the scopes above
    *   it, and `solid` replaces that style. The function reads only one scope. Thus the printer finds each `solid` that
    *   changes nothing, and it leaves it out (see [[isNeedlessSolid]]). The root graph inherits no style, so it gets no
    *   `solid`.
    */
  private def combineAttributes(expandedAttrs: Attributes, hasParent: Boolean): Attributes =
    val subAttrs = fromExpandedScope(expandedAttrs)
    val onlyDefaults =
      if subAttrs == StyleSubAttributes.missing then None
      else keptStyle(expandedAttrs).orElse(Option.when(hasParent)(""))
    addStyle(expandedAttrs, subAttrs.toStyleStrings.orElse(onlyDefaults))

  /** As [[combineAttributes]] with the defaults, for a node. It also asserts that a node with a `fillcolor` has a fill.
    * An arrow has no such rule, because Graphviz draws its ends with the `fillcolor` and with each style.
    *
    * @param defaultsFill
    *   true when the `style` attribute of the defaults has a fill token with no part, for example `radial` (see
    *   [[StyleSubAttributes.fillTokensWithoutPart]]).
    */
  private def combineNodeAttributes(expandedAttrs: Attributes, defaults: StyleSubAttributes, defaultsFill: Boolean): Attributes =
    // Forbid invalid expanded state: an explicit fillcolor without an effective filled style.
    // A node with a `kind` can have one: the source color wins over the look of the
    // notation, and the notation fills the node (ADR 0006). Graphviz ignores it.
    // `radial`, `striped` and `wedged` in the style of the node or of the defaults also
    // fill the node with the fillcolor, with no `filled` token.
    val hasFillColor   = expandedAttrs.get(FillColor).isDefined
    val effectiveFilled =
      fromExpandedScope(expandedAttrs).combine(defaults).fill.is(true) || defaultsFill ||
        StyleSubAttributes.hasFillTokenWithoutPart(expandedAttrs)
    assert(!(hasFillColor && !effectiveFilled) || hasKind(expandedAttrs),
      s"Invalid attributes: 'fillcolor' present without 'filled' style in node: ${expandedAttrs.values}")
    combineAttributes(expandedAttrs, defaults)

  /** Merges the own sub-attributes of a node or an arrow with `defaults`, and collapses them into `style`. */
  private def combineAttributes(expandedAttrs: Attributes, defaults: StyleSubAttributes): Attributes =
    // Merge element sub-attributes with defaults to simulate inheritance for DOT export.
    // The fill part does not read the colors, as for a group: with `fillcolor=none`, Graphviz draws no fill also when the
    // text has `filled`. Without `filled`, the next load removes the `fillcolor=none` of a node, and the next print is
    // different.
    val elementSubAttrs  = fromExpandedScope(expandedAttrs)
    val effectiveSubAttr = elementSubAttrs.combine(defaults)

    // If the element has no explicit style sub-attributes, do not emit a style
    // attribute here. Rely on defaults in the `node [...]` block instead.
    // This avoids redundantly outputting style="filled" on elements that
    // simply inherit the default filled style.
    val elementHasExplicitStyle = elementSubAttrs != StyleSubAttributes.missing
    val styleForElement =
      if elementHasExplicitStyle then
        // Use effective (element + defaults) to simulate inheritance when emitting DOT.
        // With no token of the parts, the text is empty here. Then `addStyle` writes the tokens with no part, or `solid`.
        effectiveSubAttr.toStyleStrings.orElse(keptStyle(expandedAttrs)).orElse(Some(""))
      else None

    addStyle(expandedAttrs, styleForElement)

  private def hasKind(expandedAttrs: Attributes): Boolean =
    expandedAttrs.contains(Notation.KindAttribute)

  /** The style to print for an element with style parts but no token to print, or None.
    *
    * Under a notation, an element with no style gets the style of its look, so a style with only default parts must stay
    * a style after a save and a load (ADR 0006). For an element with a `kind`, the printer thus writes the default
    * border, `solid`. It writes `solid` also before a token that has no part, for example `solid,tapered`. For an
    * element with no `kind`, [[addStyle]] writes `solid` only when the text has no other token.
    */
  private def keptStyle(expandedAttrs: Attributes): Option[String] =
    Option.when(hasKind(expandedAttrs))(BorderStyle.default.toString)

  private def combineDefaultAttributes(expandedAttrs: Attributes, subAttrs: StyleSubAttributes): Attributes =
    // Emit default style (including filled) when present, so node [style="filled"] can be output.
    addStyle(expandedAttrs, subAttrs.toStyleStringNoDefaults)

  /** `expandedAttrs` with no style parts.
    *
    *   - With the style `styleOpt` of the parts, the `style` attribute gets that style and then each token of the old
    *     `style` attribute that has no part, for example `tapered` (see [[StyleSubAttributes.withTokensWithoutPart]]).
    *     The load keeps these tokens in the `style` attribute.
    *   - When that text is empty, the `style` attribute gets the default border, `solid`. The structure JSON has no empty
    *     `style`, so the next load of an empty text gives no style, and the next print is different. `solid` gives the
    *     same drawing as an empty text, and it also replaces a default style, for example `node [style=filled]`, or the
    *     style that a group inherits from its parent.
    *   - With no style of the parts, the `style` attribute stays as it is.
    */
  private def addStyle(expandedAttrs: Attributes, styleOpt: Option[String]): Attributes =
    styleOpt match
      case None        => expandedAttrs -- subAttributeIds
      case Some(style) =>
        val written = StyleSubAttributes.withTokensWithoutPart(style, expandedAttrs.get(Style.attrId).map(_.toString))
        val text    = if written.isEmpty then BorderStyle.default.toString else written
        expandedAttrs -- subAttributeIds + (Style.attrId -> AttrValue(text))
