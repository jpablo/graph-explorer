package org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes

import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.AttrStatus.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import StyleSubAttributes.missing
import scala.collection.mutable.ArrayBuffer

/** Provides "virtual" attributes that correspond to sub-attributes of the "style" attribute.
  *
  * The "style" attribute is a comma-separated list of sub-attributes, which complicates its usage in the application.
  *
  * These attributes are not part of the dot language.
  */
case class StyleSubAttributes(
    // automatically set based on the FillColor attribute
    fill: AttrStatus[Boolean] = Missing,
    // bold is not used but kept for compatibility
    bold:      AttrStatus[Boolean] = Missing,
    invisible: AttrStatus[Boolean] = Missing,
    border:    AttrStatus[BorderStyle] = Missing,
    corner:    AttrStatus[CornerStyle] = Missing
) derives CanEqual:

  /** If an attribute is missing in this instance, the value from the other instance is used.
    *
    * @param other
    *   the other StyleSubAttributes instance to be combined with this instance
    * @return
    *   a new StyleSubAttributes instance representing the combined attributes
    */
  def combine(other: StyleSubAttributes): StyleSubAttributes =
    StyleSubAttributes(
      fill = fill.orElse(other.fill),
      bold = bold.orElse(other.bold),
      invisible = invisible.orElse(other.invisible),
      border = border.orElse(other.border),
      corner = corner.orElse(other.corner)
    )

  private def toKV[A](attrId: AttributeId, status: AttrStatus[A])(using
      CanEqual[A, A]
  ): Option[(AttributeId, AttrValue)] =
    status match
      case Single(b) => Some(attrId -> AttrValue(b.toString))
      case _         => None

  def toAttributes: Attributes =
    Attributes(
      Seq(
        toKV(FillStyle.attrId, fill),
        toKV(BoldStyle.attrId, bold),
        toKV(InvisibleStyle.attrId, invisible),
        toKV(BorderStyle.attrId, border),
        toKV(CornerStyle.attrId, corner)
      ).flatten.toMap
    )

  /** Renders the sub-attributes as a comma-separated `style` value.
    *
    * @param dropDefaults
    *   when true, corner/border tokens equal to their defaults are omitted (element style, which inherits from emitted defaults); when
    *   false every Single value is emitted (the default attribute statements themselves).
    */
  private def styleTokens(dropDefaults: Boolean): Option[String] =
    if this == missing then None
    else
      val parts = ArrayBuffer.empty[String]
      if fill.is(true) then parts += FillStyle.filled
      if bold.is(true) then parts += BoldStyle.bold
      if invisible.is(true) then parts += InvisibleStyle.invis

      corner match
        case Single(c) if !dropDefaults || c != CornerStyle.default => parts += c.toString
        case _                                                      =>

      border match
        case Single(b) if !dropDefaults || b != BorderStyle.default => parts += b.toString
        case _                                                      =>

      // A non-`missing` StyleSubAttributes can legitimately emit no tokens (e.g. only fill=false).
      if parts.isEmpty then None else Some(parts.mkString(","))

  /** Style string for default attribute statements: every Single value is emitted. */
  def toStyleStringNoDefaults: Option[String] = styleTokens(dropDefaults = false)

  /** Style string for elements: emits only explicit, non-default tokens. */
  def toStyleStrings: Option[String] = styleTokens(dropDefaults = true)



object StyleSubAttributes:

  val subAttributeIds =
    Set(FillStyle, BoldStyle, InvisibleStyle, BorderStyle, CornerStyle).map(_.attrId)

  val default = StyleSubAttributes(
    fill = Single(FillStyle.default),
    bold = Single(BoldStyle.default),
    invisible = Single(InvisibleStyle.default),
    border = Single(BorderStyle.default),
    corner = Single(CornerStyle.default)
  )

  val missing = StyleSubAttributes()

  /** The style tokens that have a part: `filled`, `bold`, `invis`, each border and each corner. */
  val partTokens: Set[String] =
    Set(FillStyle.filled, BoldStyle.bold, InvisibleStyle.invis) ++
      BorderStyle.values.map(_.toString) ++ CornerStyle.values.map(_.toString)

  /** The tokens of the style text `style`, in the order of the text. */
  private def tokensOf(style: String): Seq[String] =
    style.split(",").toSeq.map(_.trim).filter(_.nonEmpty)

  /** The tokens of the DOT style `style` that have no part, in the order of the text, each one time. Examples are
    * `tapered` on an arrow, `radial`, `striped` and `wedged` on a node, and `setlinewidth(2)`. A load keeps these
    * tokens in the `style` attribute (see [[expandStyle]]), and the printer writes them after the tokens of the parts
    * (see [[withTokensWithoutPart]]).
    *
    * A Mermaid style holds CSS declarations (`fill:#f9f`), not DOT tokens. It gives no token.
    */
  def tokensWithoutPart(style: String): Seq[String] =
    if style.contains(":") then Seq.empty
    else tokensOf(style).filterNot(partTokens).distinct

  /** `attrs` with the parts of the style text `style` (see [[fromStyleString]]). The `style` attribute keeps only the
    * tokens of `style` that have no part (see [[tokensWithoutPart]]). With no such token, `attrs` has no `style`
    * attribute.
    */
  def expandStyle(attrs: Attributes, style: String): Attributes =
    val withoutPart = tokensWithoutPart(style)
    val expanded    = attrs ++ fromStyleString(Some(style)).toAttributes
    if withoutPart.isEmpty then expanded - Style.attrId
    else expanded + (Style.attrId -> AttrValue(withoutPart.mkString(",")))

  /** The style text `partsStyle` of the parts of an element, then each token of its `style` attribute `style` that has
    * no part. Each token is in the text one time. A token of `style` that has a part is not in the text, because the
    * parts win.
    */
  def withTokensWithoutPart(partsStyle: String, style: Option[String]): String =
    (tokensOf(partsStyle) ++ style.toSeq.flatMap(tokensWithoutPart)).distinct.mkString(",")

  /** The whole style of an element with the attributes `attrs`, as one text, or None when it has no style.
    *
    *   - With parts, it is the text that the printer writes for these parts and for the tokens with no part, for example
    *     `dashed,tapered`. It is `solid` when each part has its default value.
    *   - With no part, it is the `style` attribute. A loaded Mermaid arrow has only this attribute.
    *   - A Mermaid style with CSS declarations (`fill:#f9f`) is not a DOT style, thus it stays as it is.
    *
    * The text does not have the values that the element gets from a `node [...]` or an `edge [...]` statement.
    */
  def styleText(attrs: Attributes): Option[String] =
    val style = attrs.get(Style).map(_.toString)
    val parts = fromExpandedScope(attrs)
    if parts == missing || style.exists(_.contains(":")) then style
    else
      val text = withTokensWithoutPart(parts.toStyleStrings.getOrElse(""), style)
      Some(if text.isEmpty then BorderStyle.default.toString else text)

  /** The style tokens with no part that fill an element with the colors of `fillcolor`: `radial` (a node, a cluster or
    * a graph), `striped` (a cluster or a box node) and `wedged` (an ellipse node). Graphviz needs no `filled` token
    * with them. Thus the fill part alone does not tell if an element uses its `fillcolor` (see
    * [[hasFillTokenWithoutPart]]).
    *
    * Graphviz ignores `striped` and `wedged` on the other shapes. The app does not read the shape here, so the element
    * keeps its `fillcolor` as the source gives it.
    */
  val fillTokensWithoutPart: Set[String] = Set("radial", "striped", "wedged")

  /** True when the `style` attribute of `attrs` has a token that fills the element with no `filled` token (see
    * [[fillTokensWithoutPart]]). The load keeps these tokens in the `style` attribute (see [[expandStyle]]).
    *
    * A node or a group with such a token uses its `fillcolor`, as a node or a group with the fill part does. So the
    * load, the panel and the printer keep its `fillcolor`, and they do not add `filled` to its style. Thus the source
    * text stays the same after a load and a save. An arrow uses its `fillcolor` with each style, so this function does
    * not apply to an arrow.
    */
  def hasFillTokenWithoutPart(attrs: Attributes): Boolean =
    attrs.get(Style.attrId).exists(style => tokensWithoutPart(style.toString).exists(fillTokensWithoutPart))

  /** True when the style of `attrs`, in the form that [[expandStyle]] gives, fills a node: the fill part, or a token of
    * [[fillTokensWithoutPart]].
    */
  def fillsNode(attrs: Attributes): Boolean =
    fromExpandedScope(attrs).fill.is(true) || hasFillTokenWithoutPart(attrs)

  /** As [[fillsNode]], for a whole `style` text. */
  def styleFillsNode(style: String): Boolean =
    fromStyleString(Some(style)).fill.is(true) || tokensWithoutPart(style).exists(fillTokensWithoutPart)

  /** Extracts a `StyleSubAttributes` instance from the given `Attributes` by mapping relevant sub-attributes of the "style" attribute to
    * their corresponding properties.
    *
    * @param attrs
    *   the `Attributes` instance containing sub-attributes STRINGS from which `StyleSubAttributes` will be constructed
    * @return
    *   a `StyleSubAttributes` instance with properties derived from the input attributes
    */
  def fromExpandedAttributes(attrs: Attributes): StyleSubAttributes =
    val borderStr = attrs.get(BorderStyle).map(_.toString)
    val cornerStr = attrs.get(CornerStyle).map(_.toString)
    val border    = BorderStyle.values.find(style => borderStr.contains(style.toString))
    val corner    = CornerStyle.values.find(style => cornerStr.contains(style.toString))

    // Do not infer fill=true from fillcolor here. Normalization to true happens on update paths.
    // However, if an explicit transparent color is set, reflect that as fill=false even if FillStyle=true.
    val fillFromStyle = attrs.get(FillStyle).map(_.isTrue)
    // Graphviz fills with `fillcolor`, else with `color`. Thus `color=none` removes the fill only with no `fillcolor`.
    val usedColor  = attrs.get(FillColor).orElse(attrs.get(Color))
    val fillIsNone = fillFromStyle.contains(true) && usedColor.exists(_.toString == FillColor.none)

    val fillStatus =
      if fillIsNone then Single(false)
      else fillFromStyle.fold(Missing)(Single(_))

    StyleSubAttributes(
      fill = fillStatus,
      bold = attrs.get(BoldStyle).map(_.isTrue).fold(Missing)(Single(_)),
      invisible = attrs.get(InvisibleStyle).map(_.isTrue).fold(Missing)(Single(_)),
      border = border.map(Single(_)).getOrElse(Missing),
      corner = corner.map(Single(_)).getOrElse(Missing)
    )

  /** As [[fromExpandedAttributes]], for a group or the root graph: the fill part does not read the colors. A nested group
    * inherits the token `filled` of this scope, also when `fillcolor=none` or `color=none` leaves this scope with no
    * visible fill. The nested group can have a color of its own.
    */
  def fromExpandedScope(attrs: Attributes): StyleSubAttributes =
    fromExpandedAttributes(attrs - FillColor - Color)

  /** Parses a style attribute string into a `StyleSubAttributes` instance, representing the individual sub-attributes derived from the
    * comma-separated "style" attribute string. Handles sub-attributes such as `filled`, `bold`, `invisible`, and specific `border` and
    * `corner` styles.
    *
    * @param attrValue
    *   The `AttrValue` representing the "style" attribute string. It is expected to contain a comma-separated list of style attributes,
    *   which may include keywords like "filled", "bold", "invis", and named border or corner styles.
    * @return
    *   A `StyleSubAttributes` instance with each property mapped to its corresponding sub-attribute from the input string. If no valid
    *   sub-attribute is found, defaults (e.g., `Missing`) will be assigned.
    */
  def fromStyleString(styleStr: Option[String]): StyleSubAttributes =
    // viz-js will transform style="" (RESET) into an element WITHOUT a style attribute.
    // So the case Some("") is redundant. Keeping it for clarity.
    styleStr match
      // No style specified, missing, that will be interpreted as the harc-coded default
      case None | Some("") => missing
      case Some(str) =>
        val parts = str.split(",").map(_.trim).filterNot(_.isEmpty).toSet
        if parts.isEmpty then
          // https://graphviz.org/docs/attrs/style/
          // "If the default style attribute has been set for a component,
          // an individual component can use style="" to revert to the normal default."
          missing
        else
          StyleSubAttributes(
            fill = singleOrMissing(NodeStyle.filled.toString in parts),
            bold = singleOrMissing(NodeStyle.bold.toString in parts),
            invisible = singleOrMissing(NodeStyle.invis.toString in parts),
            border = BorderStyle.values.find(_.toString in parts).map(Single(_)).getOrElse(Missing),
            corner = CornerStyle.values.find(_.toString in parts).map(Single(_)).getOrElse(Missing)
          )

  // This is used at a phase when there are no global defaults, for a node. A group and the root graph keep their fill
  // color, because a nested group can inherit it (see `ViewerGraphElements.isFilled`). An arrow keeps its fill color,
  // because Graphviz draws the ends of the arrow with it, and the style does not decide.
  def removeIncorrectCombos(attrs: Attributes, subAttrs: StyleSubAttributes): Attributes =
    val fillColor = attrs.get(FillColor)
    // It doesn't make sense for a node to have a fill color without the fill style,
    // because Graphviz will just ignore it. Let's remove it here to avoid confusion.
    // A node with a `kind` keeps it: the notation fills the node, and the
    // source color wins over the color of the look (ADR 0006).
    // A node with `radial`, `striped` or `wedged` keeps it too: Graphviz fills
    // the node with these colors and with no `filled` token (see hasFillTokenWithoutPart).
    if fillColor.isDefined && !subAttrs.fill.is(true) && !hasFillTokenWithoutPart(attrs) &&
      !attrs.contains(Notation.KindAttribute)
    then
      attrs - FillColor
    else
      attrs

  private inline def singleOrMissing(value: Boolean): AttrStatus[Boolean] =
    if value then Single(true) else Missing
