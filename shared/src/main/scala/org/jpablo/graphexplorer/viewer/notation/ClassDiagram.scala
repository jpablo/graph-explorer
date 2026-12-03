package org.jpablo.graphexplorer.viewer.notation

/** The UML class diagram notation: the schema of level S for the hub (H2, `docs/structure-editor/analysis.md` M.12
  * and M.14).
  *
  * A relation goes from its tail to its head, and the symbol of its kind is at the head: a subtype points to its
  * supertype, and a part points to its whole. Thus `rankdir=BT` puts the supertypes and the wholes on top, as in the
  * type hierarchy. The fills come from the type hierarchy, so a class has the same color in both notations.
  */
object ClassDiagram:

  val Id = "class-diagram"

  // Okabe-Ito colors, as in TypeHierarchy.
  private val Green  = "#009E73"
  private val Sky    = "#56B4E9"
  private val Orange = "#E69F00"
  private val Yellow = "#F0E442"
  private val Grey   = "#999999"

  /** The kinds of node that are classes. A note is not a class. */
  val classKinds: Set[String] = Set("class", "abstract", "interface", "enum")

  /** The symbol at an end of a relation. The relation kind gives the symbol at the head. */
  val markers: Seq[String] = Seq("inheritance", "composition", "aggregation", "arrow")

  private val classifier =
    AttrSpec("classifier", AttrType.OneOf(Seq("static", "abstract")), "A static member, or an abstract method.")

  private val visibility =
    AttrSpec("visibility", AttrType.OneOf(UmlMember.visibilities.map(_._1)), "The visibility of the member.")

  val attributePart: PartSpec = PartSpec(
    "attribute",
    "A field of the class, or a value of an enum.",
    Seq(
      visibility,
      AttrSpec(
        "text",
        AttrType.Text,
        "The declaration as the source writes it: the name and the type in any order, for example `String owner`."
      ),
      classifier
    ),
    UmlMember.attributeRow
  )

  val methodPart: PartSpec = PartSpec(
    "method",
    "An operation of the class.",
    Seq(
      visibility,
      AttrSpec("name", AttrType.Text, "The name of the method."),
      AttrSpec("params", AttrType.Text, "The parameters, as the source writes them."),
      AttrSpec("returnType", AttrType.Text, "The return type."),
      classifier
    ),
    UmlMember.methodRow
  )

  private val classAttrs = Seq(
    AttrSpec("displayName", AttrType.Text, "The name that the box shows in place of the id.", "displayname", AttrShow.Name),
    AttrSpec("generic", AttrType.Text, "The type parameters, for example `T`.", "generic", AttrShow.AfterName),
    AttrSpec("stereotype", AttrType.Text, "A UML stereotype, for example `Service`.", "stereotype", AttrShow.Above)
  )

  private def classKind(name: String, meaning: String, color: String, rounded: Boolean) =
    Kind(
      name,
      meaning,
      Look.of(
        "shape"     -> "box",
        "margin"    -> "0",
        "style"     -> (if rounded then "rounded,filled" else "filled"),
        "fillcolor" -> color
      ),
      attrs = classAttrs,
      parts = Seq(attributePart, methodPart)
    )

  val nodes: ElementRules = ElementRules(
    kinds = Seq(
      classKind("class", "A concrete class.", Green, rounded = false),
      classKind("abstract", "An abstract class.", Green, rounded = true),
      classKind("interface", "An interface.", Sky, rounded = true),
      classKind("enum", "An enumeration. Its attributes are its values.", Orange, rounded = true),
      Kind(
        "note",
        "A note with free text.",
        Look.of("shape" -> "note", "style" -> "filled", "fillcolor" -> Yellow),
        attrs = Seq(AttrSpec("text", AttrType.Text, "The text of the note.", "label", AttrShow.Hidden))
      )
    )
  )

  private val relationAttrs = Seq(
    AttrSpec("label", AttrType.Text, "The text on the relation.", "label", AttrShow.Hidden),
    AttrSpec("fromMultiplicity", AttrType.Text, "The multiplicity at the tail, for example `1`.", "taillabel", AttrShow.Hidden),
    AttrSpec("toMultiplicity", AttrType.Text, "The multiplicity at the head, for example `*`.", "headlabel", AttrShow.Hidden),
    AttrSpec(
      "tailMarker",
      AttrType.OneOf(markers),
      "A second symbol, at the tail, for a relation with a symbol at each end.",
      "tailmarker",
      AttrShow.Hidden
    )
  )

  private val classEnds = Some(Ends(classKinds, classKinds))

  private def relation(name: String, meaning: String, look: Look) =
    Kind(name, meaning, look, attrs = relationAttrs, ends = classEnds)

  val arrows: ElementRules = ElementRules(
    kinds = Seq(
      relation("inheritance", "The tail is a subclass of the head.", Look.of("arrowhead" -> "onormal")),
      relation("realization", "The tail implements the interface at the head.", Look.of("style" -> "dashed", "arrowhead" -> "onormal")),
      relation("composition", "The tail is a part of the head, and it does not live without the head.", Look.of("arrowhead" -> "diamond")),
      relation("aggregation", "The tail is a part of the head, and it can live without the head.", Look.of("arrowhead" -> "odiamond")),
      relation("association", "The tail knows the head.", Look.of("arrowhead" -> "vee")),
      relation("dependency", "The tail uses the head.", Look.of("style" -> "dashed", "arrowhead" -> "vee")),
      relation("link", "A connection with no direction.", Look.of("arrowhead" -> "none")),
      relation("dashed-link", "A dashed connection with no direction.", Look.of("style" -> "dashed", "arrowhead" -> "none")),
      Kind(
        "anchor",
        "The note at the tail is about the element at the head.",
        Look.of("style" -> "dotted", "arrowhead" -> "none"),
        ends = Some(Ends(Set("note"), classKinds + "note"))
      )
    ),
    modifiers = Seq(
      ("inheritance", "onormal"),
      ("composition", "diamond"),
      ("aggregation", "odiamond"),
      ("arrow", "vee")
    ).map: (marker, arrow) =>
      Modifier("tailmarker", marker, s"The tail also has the symbol of $marker.", Look.of("dir" -> "both", "arrowtail" -> arrow))
  )

  val groups: ElementRules = ElementRules(
    kinds = Seq(
      Kind("namespace", "A namespace of classes.", Look.of("style" -> "rounded", "color" -> Grey)),
      Kind(
        "package",
        "A UML package.",
        Look.of("style" -> "filled", "fillcolor" -> "#F5F5F5", "color" -> Grey),
        attrs = Seq(AttrSpec("stereotype", AttrType.Text, "A stereotype of the package, for example `Folder`."))
      )
    )
  )

  val diagramAttrs: Seq[AttrSpec] = Seq(
    AttrSpec("direction", AttrType.OneOf(Seq("TB", "BT", "LR", "RL")), "The direction of the layout.", "rankdir", AttrShow.Hidden),
    AttrSpec("title", AttrType.Text, "The title of the diagram.", "label", AttrShow.Hidden)
  )

  val notation: Notation = Notation(
    id = Id,
    title = "Class diagram",
    graphLook = Look.of("rankdir" -> "BT"),
    nodes = nodes,
    arrows = arrows,
    groups = groups,
    diagramAttrs = diagramAttrs
  )
