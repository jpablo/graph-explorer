package org.jpablo.graphexplorer.viewer.formats.dot.attributes

import org.jpablo.graphexplorer.viewer.settings.{Kind, Rule}

// "Synthetic" attributes:
// These are attributes that are not part of the DOT language,
// but are used to represent a combination of multiple attributes.

/** Part of the "Style" attribute
  */
object FillStyle extends DotAttributeSimple[Boolean]:
  val default = false
  val label = "Filled"
  val filled = "filled"

/** Part of the "Style" attribute
  */
object BoldStyle extends DotAttributeSimple[Boolean]:
  val default = false
  val label = "Bold"
  val bold = "bold"

/** Part of the "Style" attribute
  */
object InvisibleStyle extends DotAttributeSimple[Boolean]:
  override def appliesWhenOn(kind: Kind): Rule =
    if kind == Kind.Group then ElementFacts.groupBox else appliesWhen
  val default = false
  val label = "Invisible"
  val invis = "invis"

enum BorderStyle derives CanEqual:
  case solid, dashed, dotted

/** Part of the "Style" attribute
  */
object BorderStyle extends DotAttributeEnum[BorderStyle]:
  // ADR 0005: a shape with no outline draws no border, and Graphviz draws a point with no line style.
  override def appliesWhen: Rule =
    import org.jpablo.graphexplorer.viewer.settings.ShapeFamily
    Rule.shapes("the border style", ShapeFamily.values.filter(f => f != ShapeFamily.Plain && f != ShapeFamily.Point).toSeq*)
  override def appliesWhenOn(kind: Kind): Rule =
    if kind == Kind.Group then ElementFacts.groupBox else appliesWhen
  val default = solid
  val label = "Style"

  override def valuesWithLabel = Array(
    ("Solid", solid),
    ("Dashed", dashed),
    ("Dotted", dotted)
  )

enum CornerStyle derives CanEqual:
  case rounded, diagonals, normal

/** Part of the "Style" attribute
  */
object CornerStyle extends DotAttributeEnum[CornerStyle]:
  val default = normal
  val label = "Corner"

  override def valuesWithLabel = Array(
    ("Normal", normal),
    ("Rounded", rounded),
    ("Diagonals", diagonals),
  )

  import org.jpablo.graphexplorer.viewer.settings.ShapeFamily
  import org.jpablo.graphexplorer.viewer.settings.Rule.{exceptShapes, shapes}

  /** The shapes that draw `style=rounded` (ADR 0005). A shape with an outline of its own keeps it. */
  val roundedWhen: Rule = shapes("rounded corners", ShapeFamily.Box, ShapeFamily.Polygon, ShapeFamily.Record)

  /** The shapes that draw `style=diagonals`. The M shapes have the diagonals already. Graphviz 13 draws a cylinder with
    * diagonals with NaN points, and the port fails on it, so the rule leaves the cylinder out.
    */
  val diagonalsWhen: Rule =
    shapes(
      "diagonals",
      ShapeFamily.Box, ShapeFamily.Polygon, ShapeFamily.Ellipse, ShapeFamily.Circle, ShapeFamily.Record, ShapeFamily.Special
    ) && exceptShapes("diagonals", Shape.underline, Shape.Msquare, Shape.Mdiamond, Shape.Mcircle, Shape.cylinder)

  /** The Corner row applies when one of its options applies. */
  override def appliesWhen: Rule = roundedWhen || diagonalsWhen

  /** A group box draws the rounded corners. */
  override def appliesWhenOn(kind: Kind): Rule =
    if kind == Kind.Group then ElementFacts.groupBox else appliesWhen

  override def optionAppliesWhen(option: String): Rule = option match
    case "rounded"   => roundedWhen
    case "diagonals" => diagonalsWhen
    case _           => appliesWhen
