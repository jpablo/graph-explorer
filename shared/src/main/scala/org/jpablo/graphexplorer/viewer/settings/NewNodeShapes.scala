package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidShape, MermaidShapes}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.models.{AttributeUpdates, Attributes}

/** The shapes of the menu of a new node (the toolbar): a few shapes of the shape palette. The menu offers a shape when
  * the shape palette offers it (ADR 0005): the rules of the registry decide, with the drawer and the source language
  * of the view.
  */
object NewNodeShapes:

  /** One shape of the menu. */
  enum Entry derives CanEqual:
    /** A Graphviz shape, for a DOT source or a diagram that Graphviz draws. */
    case Graphviz(shape: Shape)

    /** A Mermaid figure (a name of `MermaidShapes.palette`), for a Mermaid flowchart that Mermaid draws. */
    case Mermaid(figure: String)

    def name: String = this match
      case Graphviz(s) => s.toString
      case Mermaid(f)  => f

    /** The attributes of a new node with this shape. A Mermaid figure gives its DOT form and, when the DOT form does
      * not give the name back, its Mermaid name (`MermaidShapes.pick`).
      */
    def attributes: Attributes = this match
      case Graphviz(s) => Attributes.of(Shape -> s)
      case Mermaid(f)  => MermaidShapes.pick(AttributeUpdates(), f).applyTo(Attributes.empty)

  /** The shapes of the menu, in order. */
  val entries: List[Entry] =
    List(Shape.box, Shape.circle, Shape.ellipse, Shape.diamond, Shape.star).map(Entry.Graphviz(_)) ++
      List("rect", "rounded", "circle", "diam", "bang").map(Entry.Mermaid(_))

  /** The shapes of the menu that the shape palette offers in the drawing `d` of a source in the language `l`. */
  def offered(d: Drawing, l: Language): List[Entry] =
    val c = Contexts.of(d, l, Kind.Node)
    entries.filter:
      case e @ Entry.Graphviz(_) => Settings.ruleOf(Kind.Node, Shape, Some(e.name)).effect(c).applies
      case e @ Entry.Mermaid(_)  => Settings.ruleOf(Kind.Node, MermaidShape, Some(e.name)).effect(c).applies
