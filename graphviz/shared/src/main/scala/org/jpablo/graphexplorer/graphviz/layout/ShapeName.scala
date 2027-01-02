package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RNode

/** The name of a node shape, as bind_shape (shapes.c:3994) finds it. The shape
  * tables of the port take this type, so the text of the attribute `shape`
  * cannot reach them without [[ShapeName.apply]]. */
opaque type ShapeName <: String = String

object ShapeName:

  /** The names of `Shapes[]` (shapes.c:290), without `epsf`. That shape needs a
    * file, and the port draws it as a box. */
  private val known: Set[String] = Set(
    "box", "polygon", "ellipse", "oval", "circle", "point", "egg", "triangle", "none", "plaintext", "plain",
    "diamond", "trapezium", "parallelogram", "house", "pentagon", "hexagon", "septagon", "octagon", "note", "tab",
    "folder", "box3d", "component", "cylinder", "rect", "rectangle", "square", "doublecircle", "doubleoctagon",
    "tripleoctagon", "invtriangle", "invtrapezium", "invhouse", "underline", "Mdiamond", "Msquare", "Mcircle",
    "promoter", "cds", "terminator", "utr", "insulator", "ribosite", "rnastab", "proteasesite", "proteinstab",
    "primersite", "restrictionsite", "fivepoverhang", "threepoverhang", "noverhang", "assembly", "signature",
    "rpromoter", "larrow", "rarrow", "lpromoter", "record", "Mrecord", "star")

  /** An empty text gives `ellipse` (DEFAULT_NODESHAPE). The comparison is exact,
    * and an unknown name gives `box`: "using box for unknown shape". */
  def apply(shape: String): ShapeName =
    if shape.isEmpty then "ellipse"
    else if known(shape) then shape
    else "box"

  def of(n: RNode): ShapeName = apply(n.attrs.getOrElse("shape", ""))

  /** shapeOf (shapes.c:1906) gives SH_RECORD. */
  def isRecord(n: RNode): Boolean = of(n) match
    case "record" | "Mrecord" => true
    case _                    => false

end ShapeName
