package org.jpablo.graphexplorer.viewer.backends

/** A diagram with a notation: a specialized diagram (docs/structure-editor/analysis.md, M.13).
  *
  * A new specialized diagram gets the home language of its notation, and a small starter text that shows the
  * notation. A diagram with no notation is a general diagram, and its language is DOT (`DiagramSnapshot.minimalGraphText`).
  * The extracted notations (type hierarchy, call graph) come from `gx extract`, so this list does not have them.
  *
  * This enum is the one place for the starter texts. The library menu and the ⌘K palette read it.
  *
  * @param label       the entry of the menu, for example "Class diagram"
  * @param homeFormat  the home language of the notation
  * @param starterText the text of a new diagram
  */
enum SpecializedDiagram(val label: String, val homeFormat: DiagramFormat, val starterText: String) derives CanEqual:

  case Class
      extends SpecializedDiagram(
        "Class diagram",
        DiagramFormat.Mermaid,
        """classDiagram
          |  class Customer {
          |    +name: String
          |  }
          |  class Order
          |  Customer --> Order : places
          |""".stripMargin
      )

  case Sequence
      extends SpecializedDiagram(
        "Sequence diagram",
        DiagramFormat.Mermaid,
        """sequenceDiagram
          |  participant Client
          |  participant Server
          |  Client->>Server: request
          |""".stripMargin
      )

  case ER
      extends SpecializedDiagram(
        "ER diagram",
        DiagramFormat.Mermaid,
        """erDiagram
          |  CUSTOMER {
          |    string name
          |  }
          |  CUSTOMER ||--o{ ORDER : places
          |""".stripMargin
      )

  case State
      extends SpecializedDiagram(
        "State diagram",
        DiagramFormat.Mermaid,
        """stateDiagram-v2
          |  [*] --> Idle
          |  Idle --> Running : start
          |  Running --> Idle : stop
          |""".stripMargin
      )

  /** The name of a new diagram of this notation, for example "Untitled class diagram". The display shows the title
    * that the source declares in place of this name, as for "Untitled" (see [[SpecializedDiagram.isDefaultName]]).
    */
  def defaultName: String = s"Untitled ${lowerLabel}"

  /** The label of the ⌘K command, for example "Create new class diagram". */
  def commandLabel: String = s"Create new ${lowerLabel}"

  /** "class diagram", "ER diagram": the first letter is small, except in an abbreviation. */
  private def lowerLabel: String =
    if label.takeWhile(_ != ' ').forall(_.isUpper) then label else label.head.toLower +: label.tail

object SpecializedDiagram:

  /** True when `name` is the name of a new specialized diagram that the person did not rename. */
  def isDefaultName(name: String): Boolean =
    values.exists(_.defaultName == name)
