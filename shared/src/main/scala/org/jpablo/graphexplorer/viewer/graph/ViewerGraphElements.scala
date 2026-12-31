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
  *   - style attribute: only for the tokens with no sub-attribute (for example `tapered`), or for a style that the
  *     arrow Style row writes
  *   - sub-attributes: supported
  *   - style inheritance (with sub-attributes): supported
  *   - default attributes: supported
  *   - meaning of missing or empty style attribute: inherit from global defaults (or hardcoded)
  *   - `fillcolor` of a node or an arrow: only with a style that fills, for example `filled` (the printer asserts
  *     this). The value can be `none`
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
    attributePlaces: AttributePlaces = AttributePlaces.empty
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
      val nodeDefaultsFill  = StyleSubAttributes.hasFillTokenWithoutPart(elements.defaultNodeAttributes)
      val arrowDefaultsFill = StyleSubAttributes.hasFillTokenWithoutPart(elements.defaultArrowAttributes)

      elements.copy(
        nodes = elements.nodes.transform { (_, n) =>
          n.modifyAttrs.using(attrs => combineAttributes(attrs, nodeDefaultsSubAttrs, nodeDefaultsFill))
        },
        arrows = elements.arrows.transform { (_, a) =>
          a.modifyAttrs.using(attrs => combineAttributes(attrs, arrowDefaultsSubAttrs, arrowDefaultsFill))
        },
        groups = elements.groups.transform { (_, g) => g.modifyAttrs.using(combineAttributes(_, hasParent = true)) },
        graphAttributes = combineAttributes(elements.graphAttributes, hasParent = false),
        defaultNodeAttributes  = combineDefaultAttributes(elements.defaultNodeAttributes, nodeDefaultsSubAttrs),
        defaultArrowAttributes = combineDefaultAttributes(elements.defaultArrowAttributes, arrowDefaultsSubAttrs)
      )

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
      // `path` stops the walk at a cycle in the memberships.
      def walk(child: GroupId, path: Set[GroupId]): Option[A] =
        val parent = elements.memberships.get(child).filter(p => elements.groups.contains(p) && !path(p))
        def style  = parent.fold(styleOf(elements.graphAttributes))(p => ownOrLook(styleOf)(elements.groups(p).attributes))
        val places = parent.fold(elements.attributePlaces.root)(elements.attributePlaces.groups.getOrElse(_, Map.empty))
        val order  = elements.groups.get(child).fold(NoGvid)(g => gvidOrder(g.attributes))
        val reaches = places.get(Style.attrId).forall(place => place != AttributePlaces.AfterAll && place <= order)
        Option.when(reaches)(style).flatten.orElse(parent.flatMap(p => walk(p, path + p)))
      walk(id, Set(id))

    /** True when the drawing fills the group `id` (see [[isFilledWith]]). The `fillcolor` does not decide: a group can
      * have a color with no fill, for example a color that fills only a nested group.
      */
    def isFilled(id: GroupId): Boolean =
      elements.groups.get(id).exists(g => isFilledWith(id, g.attributes))

    /** True when the drawing fills the group `id` while the group has the attributes `attrs`. The nearest scope with a
      * style decides, from the group up to the root graph (see [[nearestStyle]]). Under a notation (ADR 0006), a group
      * with no style of its own has the style of its look.
      *
      * This is the only definition of the rule. Its law is `isFilled(id) == Notation.drawn(graph).elements.isFilled(id)`.
      * The drawn graph has all the groups. The rule does not know that [[Notation.view]] removes the groups that the
      * labels show. The function reads only the group and its parents, thus a caller can use it for each group.
      */
    private[graph] def isFilledWith(id: GroupId, attrs: Attributes): Boolean =
      ownOrLook(ownFill)(attrs).orElse(nearestStyle(id)(ownFill)).contains(true)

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

    /** The own `fillcolor` of the group `id` when the drawing fills the group. Read the fill color of a group here, not
      * in its attributes.
      */
    def ownFillColor(id: GroupId): Option[AttrValue] =
      elements.groups.get(id).flatMap(_.attributes.get(FillColor)).filter(_ => isFilled(id))

  /** The fill of a scope (a group or the root graph) with the attributes `attrs`: true for `filled`, `radial`, `striped`
    * or `wedged`. None when `attrs` have no style. The look of the scope or its parent then gives the fill (see
    * [[isFilled]]).
    */
  private[viewer] def ownFill(attrs: Attributes): Option[Boolean] =
    Option.when(Notation.hasStyle(attrs)):
      val parts = fromExpandedScope(attrs)
      // With no part, the printer writes the `style` attribute as it is, for example after `gx set a style=filled`.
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

  /** @param defaultsFill
    *   true when the `style` attribute of the defaults has a fill token with no part, for example `radial` (see
    *   [[StyleSubAttributes.fillTokensWithoutPart]]).
    */
  private def combineAttributes(expandedAttrs: Attributes, defaults: StyleSubAttributes, defaultsFill: Boolean): Attributes =
    // Merge element sub-attributes with defaults to simulate inheritance for DOT export.
    // The fill part does not read the colors, as for a group: with `fillcolor=none`, Graphviz draws no fill also when the
    // text has `filled`. Without `filled`, the next load removes `fillcolor=none`, and an arrow then gets a filled head.
    val elementSubAttrs  = fromExpandedScope(expandedAttrs)
    val effectiveSubAttr = elementSubAttrs.combine(defaults)

    // Forbid invalid expanded state: an explicit fillcolor without an effective filled style.
    // An element with a `kind` can have one: the source color wins over the look of the
    // notation, and the notation fills the element (ADR 0006). Graphviz ignores it.
    // `radial`, `striped` and `wedged` in the style of the element or of the defaults also
    // fill the element with the fillcolor, with no `filled` token.
    val hasFillColor   = expandedAttrs.get(FillColor).isDefined
    val effectiveFilled =
      effectiveSubAttr.fill.is(true) || defaultsFill || StyleSubAttributes.hasFillTokenWithoutPart(expandedAttrs)
    assert(!(hasFillColor && !effectiveFilled) || hasKind(expandedAttrs),
      s"Invalid attributes: 'fillcolor' present without 'filled' style in element: ${expandedAttrs.values}")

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
