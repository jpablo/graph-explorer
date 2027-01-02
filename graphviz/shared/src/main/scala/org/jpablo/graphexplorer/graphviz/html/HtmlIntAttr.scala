package org.jpablo.graphexplorer.graphviz.html

/** An integer attribute of an HTML-like element, with the values that gv accepts
  * (`doInt` and its callers, htmllex.c:201).
  *
  * gv reads the integer at the start of the value with C `strtol`, base 10. The
  * text after the integer has no effect: "2.9" is 2, and "3px" is 3. gv ignores the
  * attribute when the value has no integer at its start, or when the integer is not
  * in `min..max`.
  *
  * This is the only place that reads these attributes. Use [[in]], and apply the
  * default of gv to a `None`.
  *
  * @param key the name of the attribute in the map of the parser
  */
enum HtmlIntAttr(val key: String, min: Int, max: Int) derives CanEqual:
  case Border      extends HtmlIntAttr("border", 0, 255)         // borderfn: UCHAR_MAX
  case CellBorder  extends HtmlIntAttr("cellborder", 0, 127)     // cellborderfn: INT8_MAX
  case CellPadding extends HtmlIntAttr("cellpadding", 0, 255)    // cellpaddingfn: UCHAR_MAX
  case CellSpacing extends HtmlIntAttr("cellspacing", -128, 127) // cellspacingfn: SCHAR_MIN, SCHAR_MAX
  // widthfn and heightfn accept 0, and USHRT_MAX is the largest value. A 0 is the
  // value of an element with no WIDTH, so here it is the same as no attribute.
  case Width  extends HtmlIntAttr("width", 1, 65535)
  case Height extends HtmlIntAttr("height", 1, 65535)
  // colspanfn and rowspanfn refuse 0. UINT16_MAX is the largest value.
  case ColSpan extends HtmlIntAttr("colspan", 1, 65535)
  case RowSpan extends HtmlIntAttr("rowspan", 1, 65535)
  case GradientAngle extends HtmlIntAttr("gradientangle", 0, 360)
  // ptsizefn: UCHAR_MAX. A 0 has a meaning: the size of the label (HtmlParser).
  case PointSize extends HtmlIntAttr("point-size", 0, 255)

  /** The value of this attribute in `attrs`. `None` when the element does not have
    * the attribute, and when gv ignores its value. */
  def in(attrs: Map[String, String]): Option[Int] =
    attrs.get(key).flatMap(HtmlIntAttr.leadingInteger).filter(n => min <= n && n <= max).map(_.toInt)

object HtmlIntAttr:
  private val LeadingInteger = """\s*([+-]?[0-9]+)""".r

  /** The integer at the start of `v`, as C `strtol` with base 10 finds it. A `Double`
    * holds each integer of the ranges exactly. A longer integer stays out of range. */
  private def leadingInteger(v: String): Option[Double] =
    LeadingInteger.findPrefixMatchOf(v).flatMap(_.group(1).toDoubleOption)
