package org.jpablo.graphexplorer.viewer.notation

/** The type hierarchy notation (ADR 0006, `docs/plan-notations.md`).
  *
  * The shape of a node shows whether the type can have direct instances: a box can, a rounded box cannot, and an
  * ellipse is the one instance. The fill shows the keyword of the declaration. The colors come from the Okabe-Ito
  * palette. An arrow goes from the subtype to the supertype, and `rankdir=BT` puts the supertypes on top, as in UML
  * and in Scaladoc 3.
  */
object TypeHierarchy:

  // Okabe-Ito colors
  private val Green  = "#009E73"
  private val Sky    = "#56B4E9"
  private val Purple = "#CC79A7"
  private val Orange = "#E69F00"
  private val Yellow = "#F0E442"
  // Not Okabe-Ito: the grey of an element outside the scope of the view.
  private val Grey    = "#DDDDDD"
  private val MidGrey = "#999999"

  private def filled(shape: String, color: String, rounded: Boolean = false) =
    Look.of(
      "shape"     -> shape,
      "style"     -> (if rounded then "rounded,filled" else "filled"),
      "fillcolor" -> color
    )

  val nodes: ElementRules = ElementRules(
    kinds = Seq(
      Kind("class", "A concrete class, case class, record, or struct.", filled("box", Green)),
      Kind("abstract", "An abstract class.", filled("box", Green, rounded = true)),
      Kind("trait", "A trait, an interface, or a protocol.", filled("box", Sky, rounded = true)),
      Kind("object", "A singleton object or a case object.", filled("ellipse", Purple)),
      Kind("enum", "The parent type of an enum.", filled("box", Orange, rounded = true)),
      Kind("enum-case", "A case of an enum that has fields.", filled("box", Orange)),
      Kind("enum-value", "A case of an enum that has no fields.", filled("ellipse", Orange)),
      Kind("alias", "A type alias or an opaque type.", filled("note", Yellow))
    ),
    modifiers = Seq(
      Modifier("sealed", "true", "The type fixes the set of its direct subtypes, for example a Scala sealed trait.", Look.of("peripheries" -> "2")),
      Modifier(
        "external",
        "true",
        "The type is outside the scope of the view, for example in a dependency.",
        Look.of("style" -> "filled,dashed", "fillcolor" -> Grey)
      ),
      Modifier("focus", "true", "The type that the view starts from.", Look.of("penwidth" -> "3"))
    )
  )

  val arrows: ElementRules = ElementRules(
    kinds = Seq(
      Kind(
        "extends",
        "The definition of the tail names the head as a parent: class inheritance, a trait mixin, or an enum case.",
        Look.of("arrowhead" -> "onormal")
      ),
      Kind(
        "implements",
        "The definition of the tail implements the head, and the head is an interface (Java, Kotlin, TypeScript).",
        Look.of("style" -> "dashed", "arrowhead" -> "onormal")
      ),
      Kind(
        "instance",
        "Code apart from the tail declares a type class instance of the head for it, for example a Scala given.",
        Look.of("style" -> "dotted", "arrowhead" -> "onormal")
      ),
      Kind(
        "self-type",
        "The head is the self type of the tail. It is not a subtype relation.",
        Look.of("style" -> "dashed", "arrowhead" -> "vee", "label" -> "«self»")
      ),
      Kind(
        "alias-of",
        "The tail is an alias of the head. It is not a subtype relation.",
        Look.of("style" -> "dashed", "arrowhead" -> "vee", "label" -> "«alias»")
      ),
      Kind(
        "opaque-of",
        "The head is the representation of the opaque type of the tail. It is not a subtype relation.",
        Look.of("style" -> "dashed", "arrowhead" -> "vee", "label" -> "«opaque»")
      )
    ),
    modifiers = Seq(
      Modifier("resolved", "guess", "A syntax-only extractor found the head by its name only.", Look.of("color" -> MidGrey))
    )
  )

  val groups: ElementRules = ElementRules(
    kinds = Seq(Kind("package", "A package or a namespace that holds types.", Look.of("style" -> "rounded", "color" -> MidGrey)))
  )

  val notation: Notation = Notation(
    id = "type-hierarchy",
    title = "Type hierarchy",
    graphLook = Look.of("rankdir" -> "BT"),
    nodes = nodes,
    arrows = arrows,
    groups = groups
  )
