package org.jpablo.graphexplorer.viewer.notation

/** The call graph notation (ADR 0006, `docs/plan-notations.md`).
  *
  * The shape of a node shows what the member is: a rounded box is a function, an ellipse is a value. An arrow goes
  * from the caller to the callee, and `rankdir=LR` puts the callers on the left, as in go-callvis and Doxygen. The
  * line style shows what the program does: solid is a direct reference, dashed is a dispatch that the runtime
  * selects, and dotted is a reference with no call. Light grey shows a guess. Red `#D55E00` is a warning only.
  */
object CallGraph:

  // Not Okabe-Ito: the greys of the elements outside the scope and of the guesses.
  private val Grey    = "#DDDDDD"
  private val MidGrey = "#999999"
  // Okabe-Ito vermilion: a warning.
  private val Vermilion = "#D55E00"
  // The light fills of the groups. A group is not a category of the notation, so its fill has almost no hue.
  private val TypeFill   = "#EEF1F5"
  private val FileFill   = "#FBF6E9"
  private val GroupLine  = "#C8CCD2"

  val nodes: ElementRules = ElementRules(
    kinds = Seq(
      Kind("function", "A method, a function, or a constructor.", Look.of("shape" -> "box", "style" -> "rounded")),
      Kind("value", "A val, a lazy val, or a var. A reference reads it.", Look.of("shape" -> "ellipse")),
      Kind("lambda", "An anonymous function.", Look.of("shape" -> "box", "style" -> "rounded,dotted")),
      Kind(
        "unresolved",
        "A call target that the extractor did not find. The label is the text of the call.",
        Look.of("shape" -> "plaintext", "fontcolor" -> MidGrey)
      )
    ),
    modifiers = Seq(
      Modifier("focus", "true", "The member that the view starts from.", Look.of("penwidth" -> "3")),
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
        Look.of("color" -> Vermilion)
      )
    )
  )

  val arrows: ElementRules = ElementRules(
    kinds = Seq(
      Kind(
        "call",
        "The body of the tail refers to the head: a call, a use as a function value, or a read of a value.",
        Look.of("arrowhead" -> "normal")
      ),
      Kind(
        "dispatch",
        "A call of the tail can run the head, because the head overrides or implements the tail.",
        Look.of("style" -> "dashed", "arrowhead" -> "onormal")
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

  val groups: ElementRules = ElementRules(
    kinds = Seq(
      Kind("package", "A package. It holds the types and the files of its members.", Look.of("style" -> "rounded", "color" -> MidGrey)),
      Kind(
        "type",
        "The class, the trait, or the object that holds the members.",
        Look.of("style" -> "rounded,filled", "fillcolor" -> TypeFill, "color" -> GroupLine)
      ),
      Kind(
        "file",
        "The source file that holds top-level definitions.",
        Look.of("style" -> "rounded,filled", "fillcolor" -> FileFill, "color" -> GroupLine)
      )
    )
  )

  val notation: Notation = Notation(
    id = "call-graph",
    title = "Call graph",
    graphLook = Look.of("rankdir" -> "LR"),
    nodes = nodes,
    arrows = arrows,
    groups = groups
  )
