package org.jpablo.graphexplorer.viewer.notation

/** The call graph notation (ADR 0006, `docs/plan-notations.md`).
  *
  * The corners of a node show what the member is: a function has round corners, and a value has sharp corners. An arrow
  * goes from the caller to the callee, and `rankdir=LR` puts the callers on the left, as in go-callvis and Doxygen. The
  * color shows the side of the focus: the callers are blue, and the callees are amber. It gets lighter with the distance
  * from the focus. The line style of an arrow shows what the program does: solid is a direct reference, dashed is a
  * dispatch that the runtime selects, and dotted is a reference with no call. Light grey shows a guess.
  *
  * The side, the distance, the labels and the stacks read the whole graph: see [[CallGraphRules]].
  */
object CallGraph:
  import CallGraphColors.*

  // The label of the member is the text of the node, so the source and the panels can change its font.
  private val memberText =
    Seq("fontname" -> "Menlo", "fontsize" -> "12.5", "fontcolor" -> Ink)

  private def member(style: String): Look =
    Look.of(
      (Seq("shape" -> "box", "style" -> style, "fillcolor" -> NeutralFill, "color" -> NeutralLine, "margin" -> "0.12,0.06") ++ memberText)*
    )

  private def nodeStep(c: Shade): Look = Look.of("fillcolor" -> c.fill, "color" -> c.line)

  /** The sample of a side in the legend. */
  private def sideSample(fill: String, line: String): Look =
    Look.of("shape" -> "box", "style" -> "rounded,filled", "fillcolor" -> fill, "color" -> line)

  val nodes: ElementRules = ElementRules(
    kinds = Seq(
      Kind("function", "A method, a function, or a constructor.", member("rounded,filled")),
      Kind("value", "A val, a lazy val, or a var. A reference reads it.", member("filled")),
      Kind("lambda", "An anonymous function.", member("rounded,filled,dotted")),
      Kind(
        "unresolved",
        "A call target that the extractor did not find. The label is the text of the call.",
        Look.of((memberText ++ Seq("shape" -> "plaintext", "fontcolor" -> MidGrey))*)
      )
    ),
    grades = Seq(
      Grade(
        CallGraphRules.CallerAttr,
        "A caller of the focus, direct or not. The color gets lighter with the distance. The arrows have the same color.",
        first = nodeStep(Callers.head),
        later = Callers.tail.map(nodeStep),
        // From the color next to the focus to the color far from it.
        sample = sideSample(s"${Callers.head.fill}:${Callers.last.fill}", Callers.head.line)
      ),
      Grade(
        CallGraphRules.CalleeAttr,
        "A member that the focus refers to, direct or not. The arrows have the same color.",
        first = nodeStep(CalleeShade),
        later = Seq.empty,
        sample = sideSample(CalleeShade.fill, CalleeShade.line)
      )
    ),
    modifiers = Seq(
      Modifier(
        "focus",
        "true",
        "The member that the view starts from.",
        Look.of("style" -> "filled", "fillcolor" -> Ink, "color" -> Ink, "fontcolor" -> "#FFFFFF", "fontsize" -> "16", "margin" -> "0.16,0.1"),
        sample = Look.of("style" -> "rounded,filled")
      ),
      Modifier(
        "external",
        "true",
        "The member is outside the scope of the view, for example in a dependency.",
        Look.of("style" -> "filled,dashed", "fillcolor" -> Grey)
      ),
      Modifier(
        "truncated",
        "true",
        "The view does not show all the callers or all the callees of the member.",
        Look.none,
        sample = Look.of("label" -> CallGraphRules.MoreMark, "shape" -> "plaintext", "fontname" -> "Helvetica", "fontsize" -> "14", "fontcolor" -> More)
      ),
      Modifier(
        CallGraphRules.StackAttr,
        "true",
        "The overrides of one method, as one node. Click the number to open it.",
        Look.of("peripheries" -> "2"),
        sample = Look.of("style" -> "rounded,filled", "fillcolor" -> NeutralFill, "color" -> NeutralLine)
      )
    )
  )

  val arrows: ElementRules = ElementRules(
    kinds = Seq(
      Kind(
        "call",
        "The body of the tail refers to the head: a call, a use as a function value, or a read of a value.",
        Look.of("arrowhead" -> "normal", "arrowsize" -> "0.6", "color" -> NeutralArrow, "penwidth" -> "1.2")
      ),
      Kind(
        "dispatch",
        "A call of the tail can run the head, because the head overrides or implements the tail.",
        Look.of("style" -> "dashed", "arrowhead" -> "onormal", "arrowsize" -> "0.6", "color" -> NeutralArrow, "penwidth" -> "1.2")
      )
    ),
    // The meaning is the meaning of the node of the same grade, so the legend has no row for them.
    grades = Seq(
      Grade(
        CallGraphRules.CallerAttr,
        "An arrow on the side of the callers.",
        first = Look.of("color" -> Callers.head.line, "penwidth" -> "1.9"),
        later = Callers.tail.map(c => Look.of("color" -> c.line)),
        sample = Look.of("color" -> Callers.head.line)
      ),
      Grade(
        CallGraphRules.CalleeAttr,
        "An arrow on the side of the callees.",
        first = Look.of("color" -> CalleeShade.line, "penwidth" -> "1.9"),
        later = Seq(Look.of("color" -> CalleeFarArrow)),
        sample = Look.of("color" -> CalleeShade.line)
      )
    ),
    modifiers = Seq(
      Modifier(
        "certainty",
        "dynamic",
        "The head is one of the overrides that the runtime can select for the call.",
        Look.of("style" -> "dashed")
      ),
      Modifier(
        "certainty",
        "reference",
        "The tail passes or keeps the head as a value, and does not call it there.",
        Look.of("style" -> "dotted", "arrowhead" -> "vee")
      ),
      Modifier("resolved", "guess", "A syntax-only extractor found the head by its name only.", Look.of("color" -> MidGrey)),
      Modifier(
        "mode",
        "async",
        "The call starts concurrent work, for example a Future or a fiber.",
        Look.of("arrowhead" -> "normalodot")
      )
    )
  )

  // The drawing has no box for these groups: the label of each member shows them (`inLabel`). The look applies to the
  // box of a collapsed group.
  val groups: ElementRules = ElementRules(
    kinds = Seq(
      Kind(
        "package",
        "A package. The members of one package have a square of one color.",
        Look.of("style" -> "rounded,filled", "fillcolor" -> NeutralFill, "color" -> MidGrey),
        inLabel = Some(Look.of("label" -> CallGraphRules.PackageSign, "fontname" -> "Helvetica", "fontsize" -> "18", "fontcolor" -> Packages.head.color))
      ),
      Kind(
        "type",
        "The class, the trait, or the object that holds the member. Its name is above the name of the member.",
        Look.of("style" -> "rounded,filled", "fillcolor" -> TypeFill, "color" -> GroupLine),
        inLabel = Some(ownerSample("Type"))
      ),
      Kind(
        "file",
        "The source file that holds a top-level definition. Its name is above the name of the member.",
        Look.of("style" -> "rounded,filled", "fillcolor" -> FileFill, "color" -> GroupLine),
        inLabel = Some(ownerSample("File"))
      )
    )
  )

  private def ownerSample(text: String): Look =
    Look.of("label" -> text, "fontname" -> "Helvetica", "fontsize" -> "11", "fontcolor" -> OwnerText)

  val notation: Notation = Notation(
    id = "call-graph",
    title = "Call graph",
    // `newrank` ranks the members by their calls only. Without it, the members of one group have near ranks.
    graphLook = Look.of(
      "rankdir"   -> "LR",
      "newrank"   -> "true",
      "nodesep"   -> "0.16",
      "ranksep"   -> "0.42",
      "fontname"  -> "Helvetica",
      "fontsize"  -> "11",
      "fontcolor" -> OwnerText
    ),
    nodes = nodes,
    arrows = arrows,
    groups = groups,
    graphRules = CallGraphRules
  )

/** The fill and the line of a member at one distance from the focus. */
private[notation] final case class Shade(fill: String, line: String) derives CanEqual

/** The colors of the call graph notation. This object reads no other object of the notation, so its values are ready
  * when `CallGraph` starts.
  */
private[notation] object CallGraphColors:
  /** The text of a member, and the fill of the focus. */
  val Ink = "#16323C"

  // The colors of a member with no side: the view has no focus, or the focus does not reach the member.
  val NeutralFill  = "#F4F7F9"
  val NeutralLine  = "#9DB0B9"
  val NeutralArrow = "#7E97A2"

  /** The callers by their distance from the focus: 1, 2, and so on. The last one is for each longer distance. */
  val Callers: List[Shade] = List(
    Shade("#B5D8F0", "#1F6FA6"),
    Shade("#CBE3F4", "#4287B5"),
    Shade("#DDEDF8", "#5F9BC2"),
    Shade("#EAF4FA", "#7BACCB"),
    Shade("#F2F8FC", "#8FB8D2"),
    Shade("#F7FBFD", "#9FC1D6"),
    Shade("#F9FCFE", "#A9C7D9")
  )

  /** Each callee. The default view has only the direct callees. */
  val CalleeShade    = Shade("#FCE9C4", "#D8951C")
  val CalleeFarArrow = "#EFD6A6"

  /** The mark of one package, and the lighter mark on the dark fill of the focus. */
  final case class PackageMark(color: String, onFocus: String) derives CanEqual

  /** The marks of the packages, in the order of their ids. The seventh package starts again at the first color. */
  val Packages: Vector[PackageMark] = Vector(
    PackageMark("#0F7C9B", "#5CC3DE"),
    PackageMark("#8A56B0", "#C39AE0"),
    PackageMark("#3B8F5A", "#85CBA0"),
    PackageMark("#B0567A", "#E3A0BE"),
    PackageMark("#6B7A2E", "#BCCB78"),
    PackageMark("#5A6B78", "#A9B8C4")
  )

  /** The type name in a label. */
  val OwnerText        = "#5E7680"
  val OwnerTextOnFocus = "#A9C3CD"

  /** The mark of a member with more callers or callees than the view shows. */
  val More        = "#A8720F"
  val MoreOnFocus = "#F0B94A"

  /** The members outside the scope of the view, and the guesses. */
  val Grey    = "#DDDDDD"
  val MidGrey = "#999999"

  // The box of a collapsed group.
  val TypeFill  = "#EEF1F5"
  val FileFill  = "#FBF6E9"
  val GroupLine = "#C8CCD2"
