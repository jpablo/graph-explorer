package org.jpablo.graphexplorer.viewer.graph

/** "Match width": the selected nodes get the width of the widest one.
  *
  * The action writes a `width` attribute on each node, so the file draws the same in each Graphviz tool. In Graphviz,
  * `width` is a minimum: a node with a longer label still grows. The value is the widest drawn width, in inches,
  * rounded up to 0.01 inch, so no node is narrower than its label.
  */
object MatchWidth:

  /** The `width` value for nodes whose drawn widths are `widthsInPoints`. None with no width. */
  def inches(widthsInPoints: Iterable[Double]): Option[String] =
    widthsInPoints.filter(w => w > 0 && !w.isNaN && !w.isInfinite).maxOption.map: points =>
      // The small tolerance stops a width such as 2.3000000001 from rounding up to 2.31.
      val hundredths = math.ceil(points / 72 * 100 - 1e-6)
      BigDecimal(hundredths / 100).setScale(2, BigDecimal.RoundingMode.HALF_UP).bigDecimal.stripTrailingZeros.toPlainString
