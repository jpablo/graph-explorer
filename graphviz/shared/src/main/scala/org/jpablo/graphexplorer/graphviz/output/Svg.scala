package org.jpablo.graphexplorer.graphviz.output

import org.jpablo.graphexplorer.graphviz.model.RGraph
import org.jpablo.graphexplorer.graphviz.layout.{Arrow, Coord, GraphBB, NodeSize, Polygon, Rank, RoundCorners, SamePort, Spline, XCoord}
import org.jpablo.graphexplorer.graphviz.metrics.FontMetrics

/** Phase 5 of the `dot` pipeline: the `svg` output writer (M7 increment 2).
  *
  * Faithful reimplementation of Graphviz 13.0.1's SVG renderer
  * (`plugin/core/gvrender_core_svg.c` + `lib/common/emit.c`/`labels.c`),
  * scoped to label-free TB poly (ellipse) nodes:
  *
  *  - header / `<svg>` / `viewBox` / `translate` (flipped-y) / background —
  *    bit-exact (derived from the goldens, cross-checked vs the C);
  *  - per node: `<ellipse>` (cx,−cy,rx=lw,ry=ht/2) + centered `<text>` whose
  *    baseline y = `−(cy + dimenY/2 − fontsize + 0.1·fontsize)` with
  *    `dimenY = fontsize·LINESPACING` (labels.c `emit_label` + textspan.c
  *    `yoffset_centerline`) — reproduces the golden exactly, not fitted;
  *  - per edge: `<path d="M..C..">` from the installed spline (y-negated) +,
  *    for a head arrow, the normal-arrowhead `<polygon>` (a[1..3] of
  *    `arrow_type_normal0`). The arrowhead's `delta_tip`/`delta_base` miter
  *    refinement is the same documented sub-2px M5 deferral.
  *
  * Numbers use Graphviz's `gvprintdouble` (`%.2f`, trailing zeros trimmed,
  * |x|<0.005 → "0"). Gated structurally + visually-close (ε) vs golden svg.
  */
object Svg:

  private val Margin       = 4.0   // GAP / default graph margin (pt)
  private val FontSize     = 14.0  // DEFAULT_FONTSIZE

  /** `ps_font_equiv.h` PostScript aliases, NATIVEFONTS view (the default
    * `GD_fontnames`): name → (family, weight, stretch, style, svgFamily).
    * gv's svg writer (`gvrender_core_svg.c:461`) matches the fontname
    * case-insensitively against this table; a hit emits
    * `font-family="family[,svgFamily]"` (+ weight/stretch/style attrs), a
    * miss emits the fontname VERBATIM — so the default "Times-Roman" prints
    * as "Times,serif" while a CSS-style list passes through untouched. */
  private val psAlias: Map[String, (String, String, String, String, String)] = Map(
    "avantgarde-book"             -> ("URW Gothic L", "book", "", "", "sans-Serif"),
    "avantgarde-bookoblique"      -> ("URW Gothic L", "book", "", "oblique", "sans-Serif"),
    "avantgarde-demi"             -> ("URW Gothic L", "demi", "", "", "sans-Serif"),
    "avantgarde-demioblique"      -> ("URW Gothic L", "demi", "", "oblique", "sans-Serif"),
    "bookman-demi"                -> ("URW Bookman L", "demi", "", "", "serif"),
    "bookman-demiitalic"          -> ("URW Bookman L", "demi", "", "italic", "serif"),
    "bookman-light"               -> ("URW Bookman L", "light", "", "", "serif"),
    "bookman-lightitalic"         -> ("URW Bookman L", "light", "", "italic", "serif"),
    "courier"                     -> ("Courier", "", "", "", "monospace"),
    "courier-bold"                -> ("Courier", "bold", "", "", "monospace"),
    "courier-boldoblique"         -> ("Courier", "bold", "", "oblique", "monospace"),
    "courier-oblique"             -> ("Courier", "", "", "oblique", "monospace"),
    "helvetica"                   -> ("Helvetica", "", "", "", "sans-Serif"),
    "helvetica-bold"              -> ("Helvetica", "bold", "", "", "sans-Serif"),
    "helvetica-boldoblique"       -> ("Helvetica", "bold", "", "oblique", "sans-Serif"),
    "helvetica-narrow"            -> ("Helvetica", "", "condensed", "", "sans-Serif"),
    "helvetica-narrow-bold"       -> ("Helvetica", "bold", "condensed", "", "sans-Serif"),
    "helvetica-narrow-boldoblique"-> ("Helvetica", "bold", "condensed", "oblique", "sans-Serif"),
    "helvetica-narrow-oblique"    -> ("Helvetica", "", "condensed", "oblique", "sans-Serif"),
    "helvetica-oblique"           -> ("Helvetica", "", "", "oblique", "sans-Serif"),
    "newcenturyschlbk-bold"       -> ("Century Schoolbook L", "bold", "", "", "serif"),
    "newcenturyschlbk-bolditalic" -> ("Century Schoolbook L", "bold", "", "italic", "serif"),
    "newcenturyschlbk-italic"     -> ("Century Schoolbook L", "", "", "italic", "serif"),
    "newcenturyschlbk-roman"      -> ("Century Schoolbook L", "roman", "", "", "serif"),
    "palatino-bold"               -> ("Palatino Linotype", "bold", "", "", "serif"),
    "palatino-bolditalic"         -> ("Palatino Linotype", "bold", "", "italic", "serif"),
    "palatino-italic"             -> ("Palatino Linotype", "", "", "italic", "serif"),
    "palatino-roman"              -> ("Palatino Linotype", "roman", "", "", "serif"),
    "symbol"                      -> ("Symbol", "", "", "", "fantasy"),
    "times-bold"                  -> ("Times", "bold", "", "", "serif"),
    "times-bolditalic"            -> ("Times", "bold", "", "italic", "serif"),
    "times-italic"                -> ("Times", "", "", "italic", "serif"),
    "times-roman"                 -> ("Times", "", "", "", "serif"),
    "zapfchancery-mediumitalic"   -> ("URW Chancery L", "medium", "", "italic", "serif"),
    "zapfdingbats"                -> ("Dingbats", "", "", "", "fantasy"))

  /** The `<text>` font attribute string for a fontname (see [[psAlias]]).
    *
    * A monospaced font name that the metrics give the Courier widths (see
    * `FontMetrics.isMonospacedAlias`) gets a `monospace` fallback:
    * `font-family="Menlo,monospace"`. This is a departure from Graphviz,
    * which writes the name only. Without the fallback, a browser that does
    * not have the font draws its default font, which is not monospaced. The
    * name `monospace` itself gets no fallback. A name that [[psAlias]] knows
    * keeps the Graphviz output.
    */
  private def svgFontAttrs(fontName: String): String =
    psAlias.get(fontName.toLowerCase) match
      case Some((family, weight, stretch, style, svgFam)) =>
        val fam = if svgFam.nonEmpty && svgFam != family then s"$family,$svgFam" else family
        val sb  = new StringBuilder(s""" font-family="$fam"""")
        if weight.nonEmpty then sb ++= s""" font-weight="$weight""""
        if stretch.nonEmpty then sb ++= s""" font-stretch="$stretch""""
        if style.nonEmpty then sb ++= s""" font-style="$style""""
        sb.toString
      case None if FontMetrics.isMonospacedAlias(fontName) && fontName.trim.toLowerCase != "monospace" =>
        s""" font-family="${fontName},monospace""""
      case None => s""" font-family="${fontName}""""
  private val LineSpacing  = 1.20  // LINESPACING
  private val ArrowLen     = 10.0  // ARROW_LENGTH (× arrowsize)
  private val GvVersion    = "13.0.1 (20250615.1724)"

  /** C `printf("%g")`, thus with the default precision 6 ([[Output.cGeneral]]).
    * `gvloadimage_core.c` prints the `<image>` attributes with it, and
    * `svg_begin_page` prints the scale with it. They do not use
    * `gvprintdouble`. If 0 < |x| < 1e-11, the result is "0" here, but C
    * prints an exponent. */
  private[output] def g6(x: Double): String =
    if x > -1e-11 && x < 1e-11 then "0" else Output.cGeneral(x, 6)

  /** `gvrender_usershape` (gvrender.c): place an image inside a target box
    * `[bllx,burx]×[blly,bury]` (world y-up), scaled per the `SCALE`/`imagescale`
    * value — `TRUE` fits preserving aspect (smaller axis scale), `WIDTH`/`HEIGHT`
    * fill that one axis, `BOTH` fills both, anything else (incl. default) is
    * `FALSE` (natural size). The image is then centred (imagepos "mc") in
    * whichever axis it ends up smaller than the box. `natW/natH` are the natural
    * pt dimensions (`gvusershape_size_dpi` at 72 dpi = the pt value). Emits the
    * `<image>` line (`gvloadimage_core`: width=UR.x−LL.x, height=UR.y−LL.y,
    * x=LL.x, y=−UR.y, %g-formatted, src raw). */
  private[output] def usershapeImage(src: String, bllx: Double, burx: Double,
                                     blly: Double, bury: Double,
                                     natW: Double, natH: Double, scale: Option[String],
                                     pos: String = "mc"): String =
    var (llx, urx, lly, ury) = (bllx, burx, blly, bury)
    val pw = urx - llx; val ph = ury - lly
    if natW > 0 && natH > 0 then
      var iw = natW; var ih = natH
      scale.map(_.toLowerCase) match
        case Some("true")   => val s = math.min(pw / natW, ph / natH); iw = natW * s; ih = natH * s
        case Some("width")  => iw = pw                 // fill width, natural height
        case Some("height") => ih = ph                 // fill height, natural width
        case Some("both")   => iw = pw; ih = ph        // fill both (no aspect)
        case _              => ()                      // false/default: natural size
      // imagepos (`<v><h>`, v∈t/m/b, h∈l/c/r; default mc) positions the image in
      // whichever axis it is smaller than the box — else it fills that axis.
      if iw < pw then pos.lift(1) match
        case Some('l') => urx = llx + iw
        case Some('r') => llx = urx - iw
        case _         => llx += (pw - iw) / 2.0; urx -= (pw - iw) / 2.0
      if ih < ph then pos.headOption match
        case Some('t') => lly = ury - ih
        case Some('b') => ury = lly + ih
        case _         => lly += (ph - ih) / 2.0; ury -= (ph - ih) / 2.0
    s"""<image xlink:href="$src" width="${g6(urx - llx)}px" height="${g6(ury - lly)}px" preserveAspectRatio="xMinYMin meet" x="${g6(llx)}" y="${g6(-ury)}"/>\n"""

  /** The periphery loop of `poly_gencode` (shapes.c) for a polygon shape with
    * sides >= 3. Each drawn periphery `j` gets `AF` = ring `j` translated by
    * the node centre (SVG negates y). Only the innermost periphery is filled.
    * The order of the tests is the C order: `underline`, then
    * `round_corners` (diagonals, then the special shape, then rounded),
    * then a plain polygon.
    * @param fill     the fill paint, or "none"
    * @param stroke   the pen paint
    * @param swAttr   the stroke-width, dash and stroke-opacity attributes
    * @param strokeOp the stroke-opacity part at the end of `swAttr`
    * @param styles   the `style` tokens
    * @param fillAt   for a filled shape: the points of the shape in graph
    *                 coordinates ⇒ the gradient `<defs>` text (or "") and
    *                 the fill paint (or "" for `fill`); svg_gradstyle
    * @param stripes  for `style=striped` on an isBox shape: the innermost
    *                 AF in graph coordinates and "the pen is transparent"
    *                 ⇒ the stripes of stripedBox */
  private[output] def polyGencode(desc: Polygon.Desc, poly: Polygon.Poly, x: Double, cy: Double,
                                  fill: String, stroke: String, swAttr: String, strokeOp: String,
                                  styles: Set[String],
                                  fillAt: Vector[(Double, Double)] => (String, String) = _ => ("", ""),
                                  stripes: Option[(Vector[(Double, Double)], Boolean) => String] = None): String =
    val sb = new StringBuilder
    def pt(p: (Double, Double)) = s"${d2(x + p._1)},${d2(-(cy + p._2))}"
    def abs(pts: Vector[(Double, Double)]) = pts.map((px, py) => (x + px, cy + py))
    // svg_polygon / svg_bezier: a gradient takes the points of the element.
    def paint(pts: Vector[(Double, Double)], f: String): String =
      if f == "none" then f
      else
        val (defs, p) = fillAt(abs(pts))
        sb ++= defs
        if p.isEmpty then f else p
    // a transparent pen prints "none" and no stroke-opacity (svg_grstyle)
    val swNoOp = swAttr.stripSuffix(strokeOp)
    var pen    = stroke
    var penSw  = swAttr
    var peris  = desc.peripheries
    // if no boundary but filled, set boundary color to transparent
    // (striped and wedged also set `filled`)
    if peris == 0 && (fill != "none" || stripes.isDefined) then
      peris = 1; pen = "none"; penSw = swNoOp
    def polygon(pts: Vector[(Double, Double)], f: String, pn: String, sw: String): Unit =
      val fp = paint(pts, f)
      sb ++= s"""<polygon fill="$fp" stroke="$pn"$sw points="${(pts :+ pts.head).map(pt).mkString(" ")}"/>\n"""
    def polyline(pts: Vector[(Double, Double)]): Unit =
      sb ++= s"""<polyline fill="none" stroke="$pen"$penSw points="${pts.map(pt).mkString(" ")}"/>\n"""
    def bezier(pts: Vector[(Double, Double)], f: String): Unit =
      val fp = paint(pts, f)
      sb ++= s"""<path fill="$fp" stroke="$pen"$penSw d="M${pt(pts.head)}C${pts.tail.map(pt).mkString(" ")}"/>\n"""
    def ops(l: List[RoundCorners.Op], f: String): Unit = l.foreach {
      case RoundCorners.Op.Poly(pts, filled) => polygon(pts, if filled then f else "none", pen, penSw)
      case RoundCorners.Op.Line(pts)         => polyline(pts)
    }
    val diagonals = desc.diagonals || styles.contains("diagonals")
    val rounded   = styles.contains("rounded")
    var j = 0
    while j < peris do
      val af = poly.rings(j)
      val f  = if j == 0 then fill else "none" // fill innermost periphery only
      if stripes.isDefined then
        // STRIPED: stripedBox on the innermost periphery, then the
        // polygon with no fill.
        if j == 0 then sb ++= stripes.get(abs(af), pen == "none")
        polygon(af, "none", pen, penSw)
      else if desc.underline then
        polygon(af, f, "none", swNoOp)
        polyline(Vector(af(2), af(3)))
      else if diagonals then
        ops(RoundCorners.diagonals(af, af.length, f != "none"), f)
      else if desc.gen.contains(Polygon.Gen.Cylinder) then
        // cylinder_draw: the 19-point body bezier + a 7-point top cap
        // (AF[0..6] mirrored across y0 = AF[0].y).
        bezier(af, f)
        val y0  = af(0)._2
        val cap = Vector(af(0)) ++ (1 to 5).map(k => (af(k)._1, 2 * y0 - af(k)._2)) :+ af(6)
        bezier(cap, "none")
      else if desc.shape != 0 then
        ops(RoundCorners(af, desc.shape, f != "none"), f)
      else if rounded then
        val pts = RoundCorners.rounded(af)
        bezier(pts, f)
      else polygon(af, f, pen, penSw)
      j += 1
    sb.toString

  /** gvprintdouble: %.2f, trim trailing zeros & point, snap near-zero to 0.
    * The %.2f rounds as musl does ([[Output.cFixed]]): 92.625 gives
    * "92.62". */
  private[output] def d2(x: Double): String =
    if x > -0.005 && x < 0.005 then "0"
    else
      var s = Output.cFixed(x, 2)
      if s.contains('.') then
        s = s.reverse.dropWhile(_ == '0').dropWhile(_ == '.').reverse
      if s == "-0" then "0" else s

  /** The `stroke-width` attribute of a pen width, as `svg_grstyle`
    * (gvrender_core_svg.c) writes it. The value goes through `gvprintdouble`
    * ([[d2]]), so it has two decimals at most. A width that is less than
    * 0.005 from 1 gives no attribute. */
  private[output] def strokeWidth(pw: Double): String =
    if math.abs(pw - 1.0) < 0.005 then "" else s""" stroke-width="${d2(pw)}""""

  /** `dotneato_closest` (utils.c:342): the point on a spline nearest `pt`.
    * The nearest CONTROL point picks which bezier to search, then a bisection
    * walks that one segment — so this is the closest point gv would pick, not
    * necessarily the true closest point on the curve. */
  private def closestOnSpline(pts: IndexedSeq[Spline.XY], pt: (Double, Double)): (Double, Double) =
    def dist2(x: Double, y: Double): Double =
      val dx = x - pt._1; val dy = y - pt._2
      dx * dx + dy * dy
    var bestj = 0
    var bestd = 0.0
    pts.indices.foreach { j =>
      val d = dist2(pts(j).x, pts(j).y)
      if j == 0 || d < bestd then { bestj = j; bestd = d }
    }
    // if the nearest control point is the last one, back up so the bezier it
    // starts is a whole segment
    if bestj == pts.length - 1 then bestj -= 1
    val j = 3 * (bestj / 3)
    val c = Array(pts(j), pts(j + 1), pts(j + 2), pts(j + 3))
    def at(t: Double): (Double, Double) =
      val tri = Array.ofDim[(Double, Double)](4, 4)
      var k   = 0
      while k <= 3 do { tri(0)(k) = (c(k).x, c(k).y); k += 1 }
      var i = 1
      while i <= 3 do
        k = 0
        while k <= 3 - i do
          tri(i)(k) = ((1.0 - t) * tri(i - 1)(k)._1 + t * tri(i - 1)(k + 1)._1,
                       (1.0 - t) * tri(i - 1)(k)._2 + t * tri(i - 1)(k + 1)._2)
          k += 1
        i += 1
      tri(3)(0)
    var low    = 0.0
    var high   = 1.0
    var dlow2  = dist2(c(0).x, c(0).y)
    var dhigh2 = dist2(c(3).x, c(3).y)
    var pt2    = (0.0, 0.0)
    var going  = true
    while going do
      val t = (low + high) / 2.0
      pt2 = at(t)
      if math.abs(dlow2 - dhigh2) < 1.0 || math.abs(high - low) < 0.00001 then going = false
      else if dlow2 < dhigh2 then { high = t; dhigh2 = dist2(pt2._1, pt2._2) }
      else { low = t; dlow2 = dist2(pt2._1, pt2._2) }
    pt2

  /** Fixed "%.2f" (svg font-size — gv does NOT gvprintdouble-trim it). */
  private[output] def f2(x: Double): String = Output.cFixed(x, 2)

  /** `gvputs_xml` = gv_xml_escape with `{dash, nbsp}` (xml.c `xml_core`):
    * & < > " ' escaped (' → `&#39;`, siblings' De'Armond), `-` → `&#45;`
    * (avoids `--` in XML comments; `a&#45;&gt;b` in titles/comments), and
    * the 2nd+ of a consecutive space run → `&#160;`. The flag `raw` is not
    * set, thus a `&` that starts an entity stays (xml_isentity): the node
    * `"n&amp;m"` has the title `n&amp;m`. */
  private def xml(s: String): String =
    val b = new StringBuilder
    var prev = '\u0000'
    var i = 0
    while i < s.length do
      val c = s(i)
      c match
        case '&' if xmlIsEntity(s, i) => b += '&'
        case '&'                => b ++= "&amp;"
        case '<'                => b ++= "&lt;"
        case '>'                => b ++= "&gt;"
        case '"'                => b ++= "&quot;"
        case '\''               => b ++= "&#39;"
        case '-'                => b ++= "&#45;"
        case ' ' if prev == ' ' => b ++= "&#160;"
        case c                  => b += c
      prev = c
      i += 1
    b.toString

  /** xml_isentity (lib/util/xml.c): true when the `&` at `s(i)` starts
    * `&#digits;`, `&#xhexdigits;` or `&letters;`. The digits can be absent
    * (`&#;` is true), but `&;` is false. */
  private def xmlIsEntity(s: String, i: Int): Boolean =
    def at(k: Int): Char = if k < s.length then s(k) else '\u0000'
    def isAlpha(c: Char) = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
    def isDigit(c: Char) = c >= '0' && c <= '9'
    def isXDigit(c: Char) = isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')
    var j = i + 1
    if at(j) == ';' then return false
    if at(j) == '#' then
      j += 1
      if at(j) == 'x' || at(j) == 'X' then
        j += 1
        while isXDigit(at(j)) do j += 1
      else
        while isDigit(at(j)) do j += 1
    else
      while isAlpha(at(j)) do j += 1
    at(j) == ';'

  /** `gvrender_comment` and `svg_comment`: the line of one XML comment. An
    * empty text gives no line, thus a node with the empty name has no name
    * comment (594). */
  private def commentLine(text: String): String =
    if text.isEmpty then "" else s"<!-- ${xml(text)} -->\n"

  /** `svg_print_id_class`: the start of the group of an object, without the
    * `>`. The value of its `class` attribute comes after the kind (590–594).
    * @param attr the value of an attribute of the object. */
  private def groupStart(id: String, kind: String, attr: String => Option[String]): String =
    val own = attr("class").filter(_.nonEmpty).fold("")(c => s" ${xml(c)}")
    s"""<g id="${xml(id)}" class="$kind$own""""

  /** `gv_xml_escape` with flags `{0}` (svg_begin_anchor's HREF): only
    * & < > " ' escape — no dash/nbsp — and a `&` that already starts a
    * legal entity (`&#123;`, `&#xAB;`, `&name;`) stays literal
    * (xml_isentity). */
  private def xmlHref(s: String): String =
    def isEntity(i: Int): Boolean = xmlIsEntity(s, i)
    val b = new StringBuilder
    var i = 0
    while i < s.length do
      s(i) match
        case '&' if !isEntity(i) => b ++= "&amp;"
        case '&'                 => b += '&'
        case '<'                 => b ++= "&lt;"
        case '>'                 => b ++= "&gt;"
        case '"'                 => b ++= "&quot;"
        case '\''                => b ++= "&#39;"
        case c                   => b += c
      i += 1
    b.toString

  /** The text of an explicit tooltip (`tooltip`, `edgetooltip`,
    * `labeltooltip`, `headtooltip`, `tailtooltip`): preprocessTooltip
    * (emit.c) decodes the entities (htmlEntityUTF8, or latin1ToUTF8), then
    * interpretCRNL makes `\n`/`\l` a newline and `\r` a carriage return,
    * and drops the backslash of each other escape. Then
    * strdup_and_subst_obj (labels.c, `escBackslash = 1`) puts the names for
    * `\N` and `\G` and makes `\\` one backslash. A default tooltip (the
    * text of the label) does not come here. */
  private def tooltipText(raw: String, ctx: ObjEsc): String =
    import org.jpablo.graphexplorer.graphviz.html.Entities
    val dec = if ctx.latin1 then Entities.latin1ToUTF8(raw) else Entities.htmlEntityUTF8(raw)
    if dec.indexOf('\\') < 0 then return dec
    // interpretCRNL
    val crnl = new StringBuilder
    var i = 0
    while i < dec.length do
      val c = dec(i)
      if c == '\\' then
        if i + 1 < dec.length then
          dec(i + 1) match
            case 'n' | 'l' => crnl += '\n'
            case 'r'       => crnl += '\r'
            case other     => crnl += other
        i += 2
      else { crnl += c; i += 1 }
    substObj(crnl.toString, ctx)

  /** The values that strdup_and_subst_obj0 (labels.c) puts for the escapes
    * of one object. None keeps the escape as it is.
    *
    * @param graph the text for `\G`: the name of the graph object, or the
    *              name of the root graph for a node or an edge.
    * @param node  the text for `\N`: the name of a node. An edge or a graph
    *              keeps `\N`.
    * @param edge  the text for `\E`: `tail[:port]->head[:port]` (`--` in a
    *              graph) for an edge. A node or a graph puts no text.
    * @param tail  the text for `\T`: the tail name of an edge.
    * @param head  the text for `\H`: the head name of an edge.
    * @param label the text for `\L`: the text of the label (`lp->text`).
    *              An object with no label keeps `\L`.
    * @param latin1 true for `charset=latin1` (preprocessTooltip). */
  private final case class ObjEsc(graph: String, node: Option[String], edge: String, tail: Option[String],
                                  head: Option[String], label: Option[String], latin1: Boolean)
  private object ObjEsc:
    /** A root graph or a cluster. `ctx.graphName` is the name of that graph. */
    def graph(ctx: NodeSize.LabelCtx, label: Option[String]): ObjEsc =
      ObjEsc(ctx.graphName, None, "", None, None, label, ctx.latin1)
    /** A node. `ctx.node` is the name of the node. */
    def node(ctx: NodeSize.LabelCtx, label: String): ObjEsc =
      ObjEsc(ctx.graphName, ctx.node, "", None, None, Some(label), ctx.latin1)
    /** An edge. `name` is the text of the edge `<title>`. */
    def edge(ctx: NodeSize.LabelCtx, name: String, tail: String, head: String, label: Option[String]): ObjEsc =
      ObjEsc(ctx.graphName, None, name, Some(tail), Some(head), label, ctx.latin1)

  /** strdup_and_subst_obj (labels.c, `escBackslash = 1`): puts the values
    * of `\G`, `\N`, `\E`, `\T`, `\H` and `\L` for the object and makes `\\`
    * one backslash. An escape with no value stays as it is. initMapData
    * sends the `href`/`URL` of an object through it, with no other change. */
  private def substObj(t: String, ctx: ObjEsc): String =
    if t.indexOf('\\') < 0 then return t
    val sb = new StringBuilder
    var i = 0
    while i < t.length do
      val c = t(i)
      if c == '\\' && i + 1 < t.length then
        t(i + 1) match
          case 'G'                        => sb ++= ctx.graph
          case 'N' if ctx.node.isDefined  => sb ++= ctx.node.get
          case 'E'                        => sb ++= ctx.edge
          case 'T' if ctx.tail.isDefined  => sb ++= ctx.tail.get
          case 'H' if ctx.head.isDefined  => sb ++= ctx.head.get
          case 'L' if ctx.label.isDefined => sb ++= ctx.label.get
          case '\\'                       => sb += '\\'
          case other                      => sb += '\\' += other
        i += 2
      else { sb += c; i += 1 }
    sb.toString

  /** `gv_xml_escape` with the tooltip/anchor flag set `{raw, dash, nbsp}`
    * (`svg_begin_anchor`): `&` always escaped, `<`/`>`/`"`/`'` escaped, `-`
    * → `&#45;`, the 2nd+ of a consecutive space run → `&#160;`, `\n`/`\r`
    * → `&#10;`/`&#13;` (xml.c `xml_core`). */
  private def xmlTooltip(s: String): String =
    val b = new StringBuilder
    var prev = '\u0000'
    s.foreach { c =>
      c match
        case '&'                     => b ++= "&amp;"
        case '<'                     => b ++= "&lt;"
        case '>'                     => b ++= "&gt;"
        case '-'                     => b ++= "&#45;"
        case ' ' if prev == ' '      => b ++= "&#160;"
        case '"'                     => b ++= "&quot;"
        case '\''                    => b ++= "&#39;"
        case '\n'                    => b ++= "&#10;"
        case '\r'                    => b ++= "&#13;"
        case c                       => b += c
      prev = c
    }
    b.toString


  def svg(g: RGraph): String =
    val xs         = XCoord.xCoords(g)
    val (_, yOf)   = Coord.rankY(g)
    val ranks      = Rank.assign(g)
    val spl        = Spline.splinesEx(g)
    val labelPos   = org.jpablo.graphexplorer.graphviz.layout.XLabels.labelPositions(g)
    val xlabels    = org.jpablo.graphexplorer.graphviz.layout.XLabels.place(g)
    // map_point (postproc.c): rotate canonical coords into the drawing frame
    // (identity for TB — the corpus is untouched). Every point below is drawn
    // at tf(canonical); node/label extents stay true-size (the rotation of the
    // swapped layout size gives back the true size), so only centres transform.
    val tf0 = org.jpablo.graphexplorer.graphviz.layout.DrawTransform.of(g)

    // graph bbox = the shared node/cluster box grown by spline extent
    // (Output.bbox / compute_bb). The `<svg width/height>`/viewBox are the
    // ceil'd int canvas; the `translate` and background polygon keep the exact
    // float (gv: int canvas, 2-dp bb).
    val (rlx, rly, rux, ruy) =
      if org.jpablo.graphexplorer.graphviz.layout.DrawTransform.rotated(g) then GraphBB.finalBBox(g)
      else { val (a, b, c, d) = GraphBB.bbox(g); (a.value, b.value, c.value, d.value) }
    // translate_drawing (postproc.c): shift the full bb to the origin (a no-op
    // unless a spline overhangs the node/cluster box — see Output.json0), so
    // coords + the `translate` land exactly like gv's.
    val dx = -rlx; val dy = -rly
    val tf: (Double, Double) => (Double, Double) = (x, y) => { val (a, b) = tf0(x, y); (a + dx, b + dy) }
    val (lx, ly, ux, uy) = (rlx + dx, rly + dy, rux + dx, ruy + dy)
    // gv canvas: ROUND((pageSize + 2*margin) * dpi/72) with dpi=72 (emit.c:1288)
    // ⇒ ROUND(bb + 2*margin). (Was ceil — same for ≥.5 fractions; triangle
    // 69.291 → 69, not ceil's 70.)
    // `pad` graph attr (emit.c:2926): "x[,y]" INCHES × 72 overrides the
    // default 4pt canvas pad on each axis.
    val (padX, padY) =
      g.rootAttrs.get("pad").flatMap { p =>
        val parts = p.split(",").map(_.trim)
        parts.headOption.flatMap(_.toDoubleOption).map { x =>
          (x * 72.0, parts.lift(1).flatMap(_.toDoubleOption).getOrElse(x) * 72.0)
        }
      }.getOrElse((Margin, Margin))
    val bbW = ux - lx; val bbH = uy - ly
    // `size` graph attr (getdoubles2ptf, input.c:462): "x,y" or a single
    // value for both, INCHES → ROUND(×72) points; a trailing '!' sets the
    // `filled` flag (grow-to-fit). init_job_viewport (emit.c:3060) then
    // shrinks (or, with '!', grows) the whole canvas by
    // Z = fmin(size/sz) — layout coords are untouched; only the <svg>
    // width/height/viewBox and the root `scale(Z Z)` change.
    val (szX, szY) = (bbW + 2 * padX, bbH + 2 * padY)
    val zoom: Double =
      g.rootAttrs.get("size").flatMap { p =>
        val bang  = p.trim.endsWith("!")
        val parts = p.trim.stripSuffix("!").split(",").map(_.trim)
        val xf    = parts.headOption.flatMap(_.toDoubleOption)
        val yf    = if parts.length > 1 then parts.lift(1).flatMap(_.toDoubleOption) else xf
        for x <- xf; y <- yf; if x > 0 && y > 0
        yield (Output.gvRound(x * 72.0), Output.gvRound(y * 72.0), bang)
      } match
        case Some((sx, sy, filled)) if sx > 0.001 && sy > 0.001 =>
          if sx < szX || sy < szY || (filled && sx > szX && sy > szY)
          then math.min(sx / szX, sy / szY)
          else 1.0
        case _ => 1.0
    val w   = Output.gvRound(szX * zoom).toInt
    val h   = Output.gvRound(szY * zoom).toInt
    val trX = padX - lx
    val trY = uy + padY

    val sb = new StringBuilder
    sb ++= "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n"
    sb ++= "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\"\n"
    sb ++= " \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\">\n"
    sb ++= s"<!-- Generated by graphviz version $GvVersion\n -->\n"
    // emit_graph: the `comment` of the root graph comes before emit_begin_graph.
    sb ++= commentLine(g.rootAttrs.getOrElse("comment", ""))
    // `\E`/`\N`/title substitution (labels.c): a *named* graph emits the
    // `Title:` comment + a graph `<title>`; an anonymous graph (`%1`) emits
    // neither. (g.name == the graph id; None ⇒ anonymous.) An EXPLICITLY
    // empty name (`graph "" {`) is anonymous too — gv gates both on
    // `agnameof(g)[0] != '\0'` (svg_begin_graph / svg_begin_page).
    val gname = g.name.filter(_.nonEmpty)
    sb ++= (gname match
      case Some(nm) => s"<!-- Title: ${xml(nm)} Pages: 1 -->\n"
      case None     => "<!-- Pages: 1 -->\n")
    sb ++= s"""<svg width="${w}pt" height="${h}pt"\n"""
    sb ++= s""" viewBox="0.00 0.00 ${w}.00 ${h}.00" xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink">\n"""
    // svg_begin_page: scale is job->zoom via plain `%g` (not gvprintdouble —
    // "2 digits precision insufficient"); translate stays in graph units.
    val zs = g6(zoom)
    // The label context of the root graph, of each edge and of each end
    // label: `\G` is the root name, and `\N` stays (make_label).
    val labelCtx = NodeSize.LabelCtx.of(g)
    // The text of the root graph label (GD_label(g)->text): the raw text of
    // an HTML label, else the text of make_label.
    val rootLbl = g.rootAttrs.get("label").filter(_.nonEmpty)
      .map(l => if g.rootAttrs.isHtml("label") then l else NodeSize.plainLabelText(l, labelCtx))
    val rootEsc = ObjEsc.graph(labelCtx, rootLbl)
    // getObjId: the `id` of the root graph (GD_drawing(g)->id, graph_init)
    // replaces `graph0`. It also comes before the default id of each other
    // object, as `<id>_node1`. An explicit `id` of an object has no prefix.
    val rootId    = g.rootAttrs.get("id").filter(_.nonEmpty).map(substObj(_, rootEsc))
    val rootObjId = rootId.getOrElse("graph0")
    val idPrefix  = rootId.fold("")(_ + "_")
    sb ++= groupStart(rootObjId, "graph", g.rootAttrs.get)
    sb ++= s""" transform="scale($zs $zs) rotate(0) translate(${d2(trX)} ${d2(trY)})">\n"""
    gname.foreach(nm => sb ++= s"<title>${xml(nm)}</title>\n")
    // emit_page: `href` (else `URL`) or an explicit `tooltip` on the root
    // graph opens an anchor around the background and the graph label
    // (initObjMapData from emit_begin_graph). The default tooltip is the
    // text of the graph label (initMapData), and the anchor id is the id of
    // the root object. The href goes through strdup_and_subst_obj.
    val rootHref = g.rootAttrs.get("href").filter(_.nonEmpty)
      .orElse(g.rootAttrs.get("URL").filter(_.nonEmpty)).map(substObj(_, rootEsc))
    val rootExplTip = g.rootAttrs.get("tooltip").filter(_.nonEmpty).map(tooltipText(_, rootEsc))
    val rootAnchor = rootHref.isDefined || rootExplTip.isDefined
    if rootAnchor then
      val tip = rootExplTip.orElse(rootLbl.filter(_.nonEmpty))
      val an = new StringBuilder(s"""<g id="a_${xml(rootObjId)}"><a""")
      rootHref.foreach(h => an ++= s""" xlink:href="${xmlHref(h)}"""")
      tip.foreach(t => an ++= s""" xlink:title="${xmlTooltip(t)}"""")
      g.rootAttrs.get("target").filter(_.nonEmpty).foreach(t => an ++= s""" target="${xml(t)}"""")
      an ++= ">\n"
      sb ++= an.toString
    // background canvas
    val bx0 = lx - padX; val bx1 = ux + padX
    val by0 = padY; val by1 = -(uy + padY)
    // canvas fill = `bgcolor` graph attr (lowercased hex) else white
    val bgFill = g.rootAttrs.get("bgcolor").filter(_.nonEmpty)
      .map(c => if c.startsWith("#") then c.toLowerCase else c).getOrElse("white")
    sb ++= s"""<polygon fill="$bgFill" stroke="none" points="${d2(bx0)},${d2(by0)} ${d2(bx0)},${d2(by1)} ${d2(bx1)},${d2(by1)} ${d2(bx1)},${d2(by0)} ${d2(bx0)},${d2(by0)}"/>\n"""

    // Doc-wide gradient id counter (`l_N`) for `bgcolor="c0:c1"` fills of
    // HTML labels. It is declared before the local defs, because the root
    // graph label and the cluster labels (emitted first) can use it too.
    var htmlGradId = 0
    // svg_gradstyle shares the `l_N` counter above with the HTML labels;
    // svg_rgradstyle has its own static counter (`r_N`).
    var rGradId = 0

    // nodes (declaration order)
    def textAt(cx: Double, cyc: Double, s: String, fill: String = "",
               fontName: String = "Times-Roman", fontSize: Double = FontSize): String =
      val dimY = fontSize * LineSpacing
      val ty = -(cyc + dimY / 2.0 - fontSize + 0.1 * fontSize)
      // svg_textspan: a STRING color equal to "black" (case-insensitive) is
      // OMITTED (the default); resolved hex always prints (incl. #000000).
      val fillP = if fill.isEmpty then "" else fillPaint(fill)
      val f  = if fillP.nonEmpty && !fillP.equalsIgnoreCase("black") then s""" fill="$fillP"""" else ""
      // gv prints font-size with a fixed "%.2f" (not gvprintdouble's trim)
      // svg_textspan escapes with {raw, dash, nbsp} — the tooltip flag set
      // (2nd+ space of a run → &#160;, ' → &#39;), NOT the plain xml set.
      s"""<text xml:space="preserve" text-anchor="middle" x="${d2(cx)}" y="${d2(ty)}"${svgFontAttrs(fontName)} font-size="${f2(fontSize)}"$f>${xmlTooltip(s)}</text>\n"""

    /** Multi-line plain label centred at (cx, cyc), y-up (`emit_label` valign
      * 'c' + `svg_textspan`): split on `\n`/`\l`/`\r`, stack from the top
      * (`baseTop = cyc + dimen.y/2 − fontsize`, advancing by each line's own
      * height), anchor per justification (`n`→middle@cx, `l`→start@cx−w/2,
      * `r`→end@cx+w/2). Reduces to `textAt` for a single centred line. Empty
      * lines advance the cursor but draw nothing. */
    def textLines(cx: Double, cyc: Double, raw: String, fill: String,
                  ctx: NodeSize.LabelCtx, fontName: String, fontSize: Double = FontSize,
                  valign: Char = 'c', spaceY: Double = 0.0): String =
      val lines = NodeSize.labelLinesJust(raw, ctx)
      if lines.forall(_._1.isEmpty) then return ""
      val dimenY = lines.map((l, _) => NodeSize.lineHeightPt(l, fontSize)).sum
      val boxW   = NodeSize.labelBoxWidthPt(raw, fontSize, fontName, ctx)
      val fillP  = if fill.isEmpty then "" else fillPaint(fill)
      val f      = if fillP.nonEmpty && !fillP.equalsIgnoreCase("black") then s""" fill="$fillP"""" else ""
      val out    = new StringBuilder
      // emit_label valign (labels.c:236): 't'/'b' read the label SPACE
      // (poly_init's available interior), 'c' the label dimen.
      var baseTop = valign match
        case 't' => cyc + spaceY / 2.0 - fontSize
        case 'b' => cyc - spaceY / 2.0 + dimenY - fontSize
        case _   => cyc + dimenY / 2.0 - fontSize
      lines.foreach { case (line, just) =>
        val h  = NodeSize.lineHeightPt(line, fontSize)
        if line.nonEmpty then
          val ty = -(baseTop + 0.1 * fontSize)
          val (anchor, tx) = just match
            case 'l' => ("start", cx - boxW / 2.0)
            case 'r' => ("end",   cx + boxW / 2.0)
            case _   => ("middle", cx)
          out ++= s"""<text xml:space="preserve" text-anchor="$anchor" x="${d2(tx)}" y="${d2(ty)}"${svgFontAttrs(fontName)} font-size="${f2(fontSize)}"$f>${xmlTooltip(line)}</text>\n"""
        baseTop -= h
      }
      out.toString

    // root graph label (do_graph_label): centered horizontally, multi-line
    // (`\n`/`\l`/`\r`, trailing empties dropped), labelloc bottom (default)
    // at GAP + boxHeight/2, top at UR.y − GAP − boxHeight/2 — in the GRAPH
    // font + fontsize (git: 20). emit.c:3335-3337: emitted right after the
    // background, BEFORE clusters/nodes/edges (emit_view). An HTML-like label
    // draws its parsed content (emit_html_label) at the same centre.
    g.rootAttrs.get("label").filter(_.nonEmpty).foreach { lbl =>
      val gfs = g.rootAttrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(FontSize)
      val gfn = g.rootAttrs.getOrElse("fontname", "Times-Roman")
      val gfc = g.rootAttrs.getOrElse("fontcolor", "")
      val lh  = org.jpablo.graphexplorer.graphviz.layout.Coord.graphLabelDim(g).fold(0.0)(_._2)
      val top = g.rootAttrs.get("labelloc").exists(_.startsWith("t"))
      val ly2 = if top then (uy - ly) - 4.0 - lh / 2.0 else 4.0 + lh / 2.0
      // place_root_label: labeljust moves the label to the left or right edge.
      val glx = org.jpablo.graphexplorer.graphviz.layout.Coord.graphLabelX(g, lx, ux)
      val html =
        if g.rootAttrs.isHtml("label") then
          htmlLabel(glx, ly2, lbl, gfc, labelCtx, gfs, gfn, labelPenColor(g.rootAttrs.get))
        else None
      sb ++= html.getOrElse(textLines(glx, ly2, lbl, gfc, labelCtx, gfn, gfs))
    }
    // emit_page: the anchor of the root graph closes after the graph label.
    if rootAnchor then sb ++= "</a>\n</g>\n"

    // clusters (emit_clusters): each cluster draws a `<g class="cluster">`
    // with border polygon (LL→UL→UR→LR→LL) + its label, in GD_clust preorder,
    // after the background and before any node. TB clusters default to
    // fill=none / stroke=black; the label sits centred at lp (labelloc=t).
    locally {
      import org.jpablo.graphexplorer.graphviz.layout.{Cluster, RoundCorners}
      val cls = Cluster.clusters(g)
      if cls.nonEmpty then
        val cbbs = Cluster.bbs(g)
        // seq → RSubgraph, for the cluster's own graph attrs (style/colors).
        // A name is not sufficient: two clusters with different parents can
        // have the same name (591).
        val sgBySeq =
          val b = Map.newBuilder[Int, org.jpablo.graphexplorer.graphviz.model.RSubgraph]
          def walk(s: org.jpablo.graphexplorer.graphviz.model.RSubgraph): Unit =
            b += s.seq -> s; s.children.foreach(walk)
          g.subgraphs.foreach(walk)
          b.result()
        cls.zipWithIndex.foreach { (c, i) =>
          // translate_bb: the CANONICAL cluster box maps corner-wise through
          // the rankdir transform (identity+offset for TB).
          val cb  = Cluster.finalBB(g, cbbs(i), tf)
          val llx = cb.llx; val urx = cb.urx
          val lly = cb.lly; val ury = cb.ury
          // getObjId: an explicit `id` graph attr on the cluster replaces the
          // clust{seq} default (the viewer's `id="group:…"` injection). The
          // seq is the AGSEQ of the subgraph, so the plain subgraphs count
          // too (202: `cluster_q` is `clust6`). A cluster with no nodes is
          // not drawn, but its seq stays used: in `cluster_a { a }
          // cluster_e { } cluster_b { b }`, cluster_b is `clust3`.
          val seq = if c.seq > 0 then c.seq else i + 1
          val a = sgBySeq.get(c.seq).map(_.attrs).getOrElse(Map.empty)
          val clustObjId = a.get("id").filter(_.nonEmpty).getOrElse(s"${idPrefix}clust$seq")
          // emit_clusters writes no `comment` of a cluster (591).
          sb ++= groupStart(clustObjId, "cluster", a.get) + ">\n"
          sb ++= s"<title>${xml(c.name)}</title>\n"
          // emit_clusters (emit.c): `style=filled` ⇒ FILL; `color` sets BOTH
          // fill+pen; `pencolor`/`fillcolor` override; `bgcolor` fills when not
          // already filled. Defaults: pen=black, fill=lightgrey (when filled).
          // emit_begin_cluster → initObjMapData: `href` (else `URL`) and an
          // explicit `tooltip` open an anchor around the box and the label
          // (doAnchor). The default tooltip is the text of the label.
          val cCtx    = labelCtx.copy(graphName = c.name)
          // The text of the cluster label (GD_label(sg)->text).
          val cLbl    =
            if !c.hasLabel then None
            else if c.labelHtml then Some(c.label)
            else Some(NodeSize.plainLabelText(c.label, cCtx))
          val cEsc    = ObjEsc.graph(cCtx, cLbl)
          val cHref   = a.get("href").filter(_.nonEmpty).orElse(a.get("URL").filter(_.nonEmpty))
            .map(substObj(_, cEsc))
          val cExplTip = a.get("tooltip").filter(_.nonEmpty).map(tooltipText(_, cEsc))
          val cAnchor = cHref.isDefined || cExplTip.isDefined
          if cAnchor then
            val tip = cExplTip.orElse(cLbl.filter(_.nonEmpty))
            val an = new StringBuilder(s"""<g id="a_${xml(clustObjId)}"><a""")
            cHref.foreach(h => an ++= s""" xlink:href="${xmlHref(h)}"""")
            tip.foreach(t => an ++= s""" xlink:title="${xmlTooltip(t)}"""")
            a.get("target").filter(_.nonEmpty).foreach(t => an ++= s""" target="${xml(t)}"""")
            an ++= ">\n"
            sb ++= an.toString
          // style=invis: the <g>+<title> emit, but no box and no label.
          val styleToks = a.get("style").map(_.split(",").map(_.trim).toVector).getOrElse(Vector.empty)
          val invis     = styleToks.contains("invis")
          // checkClusterStyle: `radial` is also `filled`.
          val radial    = styleToks.contains("radial")
          val striped   = styleToks.contains("striped")
          var filled    = styleToks.contains("filled") || radial
          var pencolor  = Option.empty[String]
          var fillcolor = Option.empty[String]
          a.get("color").filter(_.nonEmpty).foreach { v => pencolor = Some(v); fillcolor = Some(v) }
          a.get("pencolor").filter(_.nonEmpty).foreach(v => pencolor = Some(v))
          a.get("fillcolor").filter(_.nonEmpty).foreach(v => fillcolor = Some(v))
          if (!filled || fillcolor.isEmpty) then
            a.get("bgcolor").filter(_.nonEmpty).foreach { v => fillcolor = Some(v); filled = true }
          // Cluster paint goes through the same colxlate path as nodes/edges
          // (hex lowercased, x11-only names resolved, `#rrggbbaa` split into
          // paint + opacity) — a cluster is not a special case in the driver.
          val penC = fillPaint(pencolor.getOrElse("black"))
          val fillC = fillcolor.getOrElse("lightgrey")
          // findStopColor: a filled cluster with a list of 2 colours gets a
          // gradient (RGRADIENT for `radial`).
          val cGrad = if filled then MultiFill.findStopColor(fillC) else None
          def fillAt(af: IndexedSeq[(Double, Double)]): String = cGrad match
            case Some((c0, c1, frac)) =>
              gradientFill(clustObjId, c0, c1.getOrElse("black"),
                MultiFill.lateInt(a.get("gradientangle"), 0, 0), frac, radial, af)
            case None => if filled then fillPaint(fillC) else "none"
          // cluster `penwidth` ⇒ stroke-width (gvrender set_penwidth; svg
          // omits the attr at the default 1.0).
          val cpw = Coord.penwidthOptM(a.get).getOrElse(1.0)
          // gvrender_set_style: the last of solid/dashed/dotted sets the pen.
          val cDash = styleToks.filter(t => t == "solid" || t == "dashed" || t == "dotted").lastOption match
            case Some("dashed") => """ stroke-dasharray="5,2""""
            case Some("dotted") => """ stroke-dasharray="1,5""""
            case _              => ""
          val sw  = strokeWidth(cpw) + cDash
          val rounded = styleToks.contains("rounded")
          // late_int(sg, G_peripheries, 1, 0): 0 draws no outline.
          val cPeris = MultiFill.lateInt(a.get("peripheries"), 1, 0)
          // gvrender_box: LL, (LL.x, UR.y), UR, (UR.x, LL.y)
          val boxAF = Vector((llx, lly), (llx, ury), (urx, ury), (urx, lly))
          if !invis then
            if rounded then
              // emit_clusters: AF = LL, (UR.x, LL.y), UR, (LL.x, UR.y) — the
              // cluster box walked counter-clockwise from its LL corner, which
              // is why the emitted path starts on the BOTTOM edge (a node's
              // starts on the top: poly_init's AF begins top-right).
              if cPeris != 0 || filled then
                val af = Vector((llx, lly), (urx, lly), (urx, ury), (llx, ury))
                val rpts = RoundCorners.rounded(af)
                val pen = if cPeris != 0 then penC else "none"
                val fill = fillAt(rpts)
                sb ++= s"""<path fill="$fill" stroke="$pen"$sw d="M${svgPts(rpts.take(1))}C${svgPts(rpts.drop(1))}"/>\n"""
            else if striped then
              // stripedBox (rotate = 0) on AF = LL, (UR.x, LL.y), UR,
              // (LL.x, UR.y) with a thin pen, then the box with no fill.
              val pen = if cPeris == 0 then "none" else penC
              val thinPw = if cpw > 0.5 then 0.5 else cpw
              val thinSw = strokeWidth(thinPw) + cDash
              val af = Vector((llx, lly), (urx, lly), (urx, ury), (llx, ury))
              MultiFill.stripes(af, fillC, rotate = false).foreach(_.foreach { (sc, sp) =>
                sb ++= s"""<polygon fill="${fillPaint(sc)}" stroke="$pen"$thinSw points="${svgPts(sp :+ sp.head)}"/>\n"""
              })
              sb ++= s"""<polygon fill="none" stroke="$pen"$sw points="${svgPts(boxAF :+ boxAF.head)}"/>\n"""
            else if cPeris != 0 || filled then
              val pen = if cPeris != 0 then penC else "none"
              val fill = fillAt(boxAF)
              sb ++= s"""<polygon fill="$fill" stroke="$pen"$sw points="${svgPts(boxAF :+ boxAF.head)}"/>\n"""
          if c.hasLabel && !invis then
            // label centre = lp (place_graph_label), computed in CANONICAL
            // coordinates and mapped through the same transform as the box —
            // the formula lives on CInfo.labelLp, shared with json0's `lp`.
            // The label is drawn in the CLUSTER's own font/size/colour.
            // An HTML-like label draws its parsed content (emit_html_label),
            // centred at lp. Thus labeljust/labelloc move the whole block.
            val (lpx, lpy) = tf.tupled(c.labelLp(cbbs(i), Rank.flip(g)))
            val html =
              if c.labelHtml then
                htmlLabel(lpx, lpy, c.label, c.fontColor, cCtx, c.fontSize, c.fontName,
                  labelPenColor(a.get))
              else None
            // A plain cluster label goes through make_label too: the
            // entities, `\G` (the name of the cluster), and the line breaks.
            sb ++= html.getOrElse(textLines(lpx, lpy, c.label, c.fontColor,
              labelCtx.copy(graphName = c.name), c.fontName, c.fontSize))
          if cAnchor then sb ++= "</a>\n</g>\n" // svg_end_anchor
          sb ++= "</g>\n"
        }
    }

    // colorxlate → the svg driver: `#RRGGBB` hex is emitted lowercase, SVG
    // color names pass through, x11-only names resolve to hex (X11Colors,
    // generated from gv's color_names minus svgcolor_names), and an
    // "H S V" / "H,S,V" float triple converts via hsv2rgb with TRUNCATED
    // byte conversion ((unsigned char)(R*255), colxlate.c:290).
    /** svg_print_paint (gvrender_core_svg.c:118): an `#rrggbbaa` hex splits
      * into the `#rrggbb` paint + a `*-opacity` attr = C `"%f"` of the FLOAT
      * a/255 (6 decimals); a=0 paints `none` (no opacity attr); a=255 is the
      * plain hex. Returns (paint, opacityValue).
      *
      * gvrender_set_pencolor and gvrender_set_fillcolor (gvrender.c:433) take
      * the text before the first ':'. If that text has a weight, colorxlate
      * reads an RGB or an HSV value, because the scan stops at the ';'. A name
      * with a weight and the empty name of a list (":red") are not known
      * colors, and the result is black. */
    def rgbaSplit(c: String): (String, Option[String]) =
      val first = c.takeWhile(_ != ':')
      val t =
        if !first.contains(';') && (first.nonEmpty || c.isEmpty) then svgColor(c)
        else
          val name = first.takeWhile(_ != ';').trim
          Option.when(name.headOption.exists(h => h == '#' || h == '.' || h.isDigit))(svgColor(name))
            .filter(_.matches("#[0-9a-f]{6}([0-9a-f]{2})?")).getOrElse("#000000")
      if t.length == 9 && t.charAt(0) == '#' then
        val a = Integer.parseInt(t.substring(7), 16)
        if a == 0 then ("none", None)
        else if a == 255 then (t.substring(0, 7), None)
        else
          // C "%f" (6 decimals) of the FLOAT a/255, via BigDecimal —
          // String.format(Locale, …) links java.text and breaks Scala.js.
          val v = Output.cFixed((a.toFloat / 255.0f).toDouble, 6)
          (t.substring(0, 7), Some(v))
      else (t, None)
    /** Fill paint with gv's in-stream `" fill-opacity="` injection (the
      * opacity attr sits immediately after fill, svg_grstyle). */
    def fillPaint(c: String): String =
      val (p, o) = rgbaSplit(c)
      o.fold(p)(ov => p + "\" fill-opacity=\"" + ov)
    /** (stroke paint, trailing ` stroke-opacity="…"` attr) — gv emits the
      * opacity AFTER stroke-width/dasharray (svg_grstyle). */
    def strokeSplit(c: String): (String, String) =
      val (p, o) = rgbaSplit(c)
      (p, o.fold("")(ov => s""" stroke-opacity="$ov""""))

    /** gvrender_set_pencolor / gvrender_set_fillcolor (gvrender.c:433): a
      * color list gives only its first color. But for an SVG color name the
      * driver prints the full list, because the C string pointer still points
      * at the full text. */
    def svgColor(c: String): String =
      val t     = c.trim
      val first = t.takeWhile(_ != ':')
      if first.startsWith("#") then first.toLowerCase
      else
        val parts = first.split("[,\\s]+")
        if parts.length == 3 && parts.forall(_.toDoubleOption.isDefined) then
          val h0 = parts(0).toDouble; val s0 = parts(1).toDouble; val v0 = parts(2).toDouble
          val (r, g, b) =
            if s0 <= 0.0 then (v0, v0, v0)
            else
              var h = if h0 >= 1.0 then 0.0 else h0
              h *= 6.0
              val i = h.toInt
              val f = h - i
              val pp = v0 * (1 - s0)
              val q  = v0 * (1 - s0 * f)
              val tt = v0 * (1 - s0 * (1 - f))
              i match
                case 0 => (v0, tt, pp)
                case 1 => (q, v0, pp)
                case 2 => (pp, v0, tt)
                case 3 => (pp, q, v0)
                case 4 => (tt, pp, v0)
                case _ => (v0, pp, q)
          f"#${(r * 255).toInt}%02x${(g * 255).toInt}%02x${(b * 255).toInt}%02x"
        else X11Colors.toHex.getOrElse(first.toLowerCase, t)

    /** svg_print_stop + svg_print_gradient_color (gvrender_core_svg.c): one
      * `<stop>` of a gradient. An alpha below 255 prints as the C `"%f"` of
      * the float a/255; "transparent" is black with the opacity 0. */
    def gradStop(offset: Double, c: String): String =
      val off =
        if math.abs(offset - 0.0) < 0.0005 then "0"
        else if math.abs(offset - 1.0) < 0.0005 then "1"
        else Output.cFixed(offset, 3)
      val t = svgColor(c)
      val (col, op) =
        if t.length == 9 && t.charAt(0) == '#' then
          val a = Integer.parseInt(t.substring(7), 16)
          (t.substring(0, 7), if a < 255 then Output.cFixed((a.toFloat / 255.0f).toDouble, 6) else "1.")
        else if t == "transparent" then ("black", "0")
        else (t, "1.")
      s"""<stop offset="$off" style="stop-color:$col;stop-opacity:$op;"/>\n"""

    /** svg_gradstyle / svg_rgradstyle (gvrender_core_svg.c): append the
      * `<defs>` of a gradient to the output and give the fill paint
      * `url(#…)` (svg_grstyle). `a` holds the points of the drawn shape in
      * graph coordinates; for an ellipse it is the centre and the corner.
      * `angleDeg` is the integer `gradientangle` (late_int). */
    def gradientFill(objId: String, c0: String, c1: String, angleDeg: Int, frac: Double,
                     radial: Boolean, a: IndexedSeq[(Double, Double)]): String =
      val (defs, paint) = gradientDefs(objId, c0, c1, angleDeg, frac, radial, a)
      sb ++= defs
      paint

    /** [[gradientFill]], but it gives the `<defs>` text and the paint and
      * does not append them. */
    def gradientDefs(objId: String, c0: String, c1: String, angleDeg: Int, frac: Double,
                     radial: Boolean, a: IndexedSeq[(Double, Double)]): (String, String) =
      val sb  = new StringBuilder
      val pre = xml(objId) + "_"
      if radial then
        val id = rGradId; rGradId += 1
        val (ifx, ify) =
          if angleDeg == 0 then (50L, 50L)
          else
            val ang = angleDeg * math.Pi / 180
            (math.round(50 * (1 + math.cos(ang))), math.round(50 * (1 - math.sin(ang))))
        sb ++= s"""<defs>\n<radialGradient id="${pre}r_$id" cx="50%" cy="50%" r="75%" fx="$ifx%" fy="$ify%">\n"""
        sb ++= gradStop(0.0, c0)
        sb ++= gradStop(1.0, c1)
        sb ++= "</radialGradient>\n</defs>\n"
        (sb.toString, s"url(#${pre}r_$id)")
      else
        val id = htmlGradId; htmlGradId += 1
        val ((x1, y1), (x2, y2)) = MultiFill.linearGradientPoints(a, angleDeg * math.Pi / 180)
        sb ++= s"""<defs>\n<linearGradient id="${pre}l_$id" gradientUnits="userSpaceOnUse" x1="${d2(x1)}" y1="${d2(y1)}" x2="${d2(x2)}" y2="${d2(y2)}" >\n"""
        sb ++= gradStop(if frac > 0 then frac - 0.001 else 0.0, c0)
        sb ++= gradStop(if frac > 0 then frac else 1.0, c1)
        sb ++= "</linearGradient>\n</defs>\n"
        (sb.toString, s"url(#${pre}l_$id)")

    /** The points of a polygon or a bezier path, graph coordinates, as SVG
      * text (y negated). A polygon repeats its first point at the end. */
    def svgPts(pts: Seq[(Double, Double)]): String =
      pts.map((px, py) => s"${d2(px)},${d2(-py)}").mkString(" ")

    // ── HTML-like label rendering (emit_html_txt / emit_htextspans) ──────────
    /** Render an HTML text block centred at (cx, cyc): each line is left-anchored
      * at its justified x, items laid left-to-right with per-run font styling.
      * The baseline reuses the quoted-label placement (gv's simple-text path);
      * multi-line stacks each line down by its height from the block top. */
    def htmlText(cx: Double, cyc: Double, block: org.jpablo.graphexplorer.graphviz.html.HtmlText,
                 defColor: String, alignWidth: Double,
                 defAlign: org.jpablo.graphexplorer.graphviz.html.HtmlAlign,
                 baseSize: Double, baseName: String): String =
      import org.jpablo.graphexplorer.graphviz.html.{HtmlLayout, HtmlAlign}
      val out = new StringBuilder
      // emit_htextspans (htmltable.c:116): the baseline cursor starts at the
      // box TOP and advances by each line's `lfsize`; the svg y is
      // −(baseline + yoffset_centerline) with yoffset = 0.1·fontsize for a
      // `simple` block and the constant 1 otherwise (svg_textspan adds it).
      val tm   = HtmlLayout.textLayout(block, baseSize, baseName)
      val boxW = alignWidth
      var baseline = cyc + tm.height / 2.0
      block.spans.zip(tm.lines).foreach { (sp, ln) =>
        baseline -= ln.lfsize
        val x0 = sp.align.getOrElse(defAlign) match
          case HtmlAlign.Left  => cx - boxW / 2.0
          case HtmlAlign.Right => cx + boxW / 2.0 - ln.width
          case _               => cx - ln.width / 2.0
        var xi = x0
        sp.items.foreach { it =>
          val fs   = it.font.size.getOrElse(baseSize)
          val nm   = it.font.name.getOrElse(baseName)
          val w    = HtmlLayout.itemWidth(it, baseSize, baseName)
          // svg_textspan: the <b> flag writes font-weight only when the
          // PostScript alias of the font gives no weight. The <i> flag writes
          // font-style only when the alias gives no style. The font name
          // itself does not set a flag. Thus each attribute occurs one time.
          val pa   = psAlias.get(nm.toLowerCase)
          val wgt  = if it.font.bold && !pa.exists(_._2.nonEmpty) then " font-weight=\"bold\"" else ""
          val sty  = if it.font.italic && !pa.exists(_._4.nonEmpty) then " font-style=\"italic\"" else ""
          // <sub>/<sup> ⇒ SVG baseline-shift (same font size, same baseline).
          // svg_textspan attr order: font-weight, font-style, text-decoration,
          // baseline-shift, font-size, fill.
          val bsh  = if it.font.sub then " baseline-shift=\"sub\""
                     else if it.font.sup then " baseline-shift=\"super\"" else ""
          val col  = it.font.color.orElse(Option(defColor).filter(_.nonEmpty))
          val f    = col.map(fillPaint).filterNot(_.equalsIgnoreCase("black"))
            .map(c => s""" fill="$c"""").getOrElse("")
          // svg_textspan: `<u>`, `<o>` and `<s>` share one text-decoration
          // attr, in the order underline, overline, line-through
          // ("underline,overline,line-through" when all three apply).
          val decs = (if it.font.underline then List("underline") else Nil) ++
                     (if it.font.overline then List("overline") else Nil) ++
                     (if it.font.strike then List("line-through") else Nil)
          val dec  = if decs.isEmpty then "" else decs.mkString(" text-decoration=\"", ",", "\"")
          val yoffC = if tm.simple then 0.1 * fs else 1.0
          val ty    = -(baseline + yoffC)
          // svg_textspan: html spans escape with {raw, dash, nbsp} too
          // (' → &#39;, 2nd+ space of a run → &#160; — psg's quoted tokens).
          // gvrender_textspan draws no run with an empty text: `\N` of a node
          // with the name "".
          if it.str.nonEmpty then out ++= s"""<text xml:space="preserve" text-anchor="start" x="${d2(xi)}" y="${d2(ty)}"${svgFontAttrs(nm)}$wgt$sty$dec$bsh font-size="${f2(fs)}"$f>${xmlTooltip(it.str)}</text>\n"""
          xi += w
        }
      }
      out.toString

    /** Render an HTML `<table>` centred at (cx, cyc): cells first (border box +
      * centred content), then the outer table border (emit order: cell, content,
      * …, table border last — matches gv). Coords are table-local y-up + centre. */
    def htmlTable(cx: Double, cyc: Double, tbl: org.jpablo.graphexplorer.graphviz.html.HtmlTable,
                  defColor: String, baseSize: Double, baseName: String,
                  defPen: String, fit: Option[(Double, Double)] = None): String =
      import org.jpablo.graphexplorer.graphviz.html.{HtmlTableLayout, HtmlLabel, HtmlAlign, HtmlStyle}
      val laid     = HtmlTableLayout.layout(tbl, baseSize, baseName, g.images, fit)
      val tblSpace = tbl.cellspacing.toDouble
      val out      = new StringBuilder
      // box polygon in world coords: LL, UL, UR, LR, LL (gvrender_box order).
      def boxPoly(b: HtmlTableLayout.BoxLocal): String =
        val (l, r) = (cx + b.llx, cx + b.urx)
        val (lo, hi) = (cyc + b.lly, cyc + b.ury)
        s"${d2(l)},${d2(-lo)} ${d2(l)},${d2(-hi)} ${d2(r)},${d2(-hi)} ${d2(r)},${d2(-lo)} ${d2(l)},${d2(-lo)}"
      // doBorder (htmltable.c:251): draw a cell/table border. A `sides` attr
      // (any of l/t/r/b; naming all four is ignored, per sidesfn) masks which
      // edges are stroked, as open polylines chained through the corners
      // SW→SE→NE→NW (mkPts order); otherwise the full box polygon. border > 1
      // insets the corners by border/2 and sets the pen width.
      def doBorder(attrs: Map[String, String], border: Int, b: HtmlTableLayout.BoxLocal,
                   inherited: String): Unit =
        // emit_html_tbl: border pencolor = the element's COLOR attr, else the
        // pencolor that the element inherits (pos_html_tbl, pos_html_cell).
        val (stroke, strokeOp) = strokeSplit(attrs.get("color").getOrElse(inherited))
        val st = HtmlStyle(attrs)
        val dash =
          if st.dashed then """ stroke-dasharray="5,2""""
          else if st.dotted then """ stroke-dasharray="1,5""""
          else ""
        // svg_grstyle writes stroke-width before stroke-dasharray.
        val swA   = if border != 1 then s""" stroke-width="$border"""" else ""
        val delta = if border > 1 then border / 2.0 else 0.0
        val (l, r)   = (cx + b.llx + delta, cx + b.urx - delta)
        val (lo, hi) = (-(cyc + b.lly + delta), -(cyc + b.ury - delta))
        def pt(px: Double, py: Double) = s"${d2(px)},${d2(py)}"
        val (sw, se, ne, nw) = (pt(l, lo), pt(r, lo), pt(r, hi), pt(l, hi))
        def line(pts: String*): Unit =
          out ++= s"""<polyline fill="none" stroke="$stroke"$swA$dash$strokeOp points="${pts.mkString(" ")}"/>\n"""
        val mask = attrs.get("sides").map(_.toLowerCase.filter("ltrb".contains(_)).toSet).getOrElse(Set.empty)
        // doBorder: a rounded style wins over `sides`. round_corners(ROUNDED)
        // strokes the mkPts box as one bezier path with no fill.
        if st.rounded then
          out ++= s"""<path fill="none" stroke="$stroke"$swA$dash$strokeOp d="${roundedD(mkPts(b, border))}"/>\n"""
        else mask.toSeq.sorted.mkString match
          case "b"    => line(sw, se)
          case "r"    => line(se, ne)
          case "t"    => line(ne, nw)
          case "l"    => line(nw, sw)
          case "br"   => line(sw, se, ne)
          case "rt"   => line(se, ne, nw)
          case "lt"   => line(ne, nw, sw)
          case "bl"   => line(nw, sw, se)
          case "brt"  => line(sw, se, ne, nw)
          case "lrt"  => line(se, ne, nw, sw)
          case "blt"  => line(ne, nw, sw, se)
          case "blr"  => line(nw, sw, se, ne)
          case "bt"   => line(sw, se); line(ne, nw)
          case "lr"   => line(nw, sw); line(se, ne)
          case _      => // none or all four sides ⇒ the full closed box
            out ++= s"""<polygon fill="none" stroke="$stroke"$swA$dash$strokeOp points="$sw $nw $ne $se $sw"/>\n"""
      // mkPts (htmltable.c:226): the four corners of the box b in graph
      // coordinates (y up), in the order LL, LR, UR, UL. A border > 1 insets
      // the corners by border/2.
      def mkPts(b: HtmlTableLayout.BoxLocal, border: Int): Vector[(Double, Double)] =
        val delta = if border > 1 then border / 2.0 else 0.0
        val (l, r)   = (cx + b.llx + delta, cx + b.urx - delta)
        val (lo, hi) = (cyc + b.lly + delta, cyc + b.ury - delta)
        Vector((l, lo), (r, lo), (r, hi), (l, hi))
      // rounded_draw (shapes.c:641) over the mkPts corners: the `d` text of
      // the bezier path that gvrender_beziercurve gets (svg y is negated).
      def roundedD(af: Vector[(Double, Double)]): String =
        val pts = RoundCorners.rounded(af).map((px, py) => s"${d2(px)},${d2(-py)}")
        s"M${pts.head}C${pts.tail.mkString(" ")}"
      // Background fill: solid, or a two-colour left→right linear gradient when
      // bgcolor is `c0:c1` (a `<defs>` linearGradient across the box + url() ref).
      // emit_html_tbl / emit_html_cell: a rounded style fills the mkPts box
      // with round_corners(ROUNDED); else gvrender_box fills the full box.
      def bgFill(bg: String, box: HtmlTableLayout.BoxLocal, attrs: Map[String, String], border: Int): Unit =
        val rounded = HtmlStyle(attrs).rounded
        val af      = mkPts(box, if rounded then border else 0)
        def shape(paint: String): String =
          if rounded then s"""<path fill="$paint" stroke="none" d="${roundedD(af)}"/>\n"""
          else s"""<polygon fill="$paint" stroke="none" points="${boxPoly(box)}"/>\n"""
        val parts = bg.split(":")
        if parts.length >= 2 then
          val id     = s"l_$htmlGradId"; htmlGradId += 1
          // get_gradient_points: the bounding box of the drawn points.
          val (l, r) = (af(0)._1, af(1)._1)
          val gy     = -(cyc + box.cy)
          def col(s: String) = s.split(";").head
          out ++= s"""<defs>\n<linearGradient id="$id" gradientUnits="userSpaceOnUse" x1="${d2(l)}" y1="${d2(gy)}" x2="${d2(r)}" y2="${d2(gy)}" >\n"""
          out ++= s"""<stop offset="0" style="stop-color:${col(parts(0))};stop-opacity:1.;"/>\n"""
          out ++= s"""<stop offset="1" style="stop-color:${col(parts(1))};stop-opacity:1.;"/>\n"""
          out ++= "</linearGradient>\n</defs>\n"
          out ++= shape(s"url(#$id)")
        else
          out ++= shape(fillPaint(bg))
      // table bgcolor fills the whole table box first (behind cells).
      val tblBox = HtmlTableLayout.BoxLocal(-laid.width / 2.0, -laid.height / 2.0, laid.width / 2.0, laid.height / 2.0)
      tbl.attrs.get("bgcolor").foreach(bg => bgFill(bg, tblBox, tbl.attrs, laid.border))
      // pos_html_tbl / pos_html_cell: a table without COLOR takes the pencolor
      // of its parent; a cell without COLOR takes the pencolor of its table.
      val tblPen = tbl.attrs.get("color").getOrElse(defPen)
      laid.cells.foreach { pc =>
        // cell bgcolor fill (no stroke) before the border.
        pc.cell.attrs.get("bgcolor").foreach(bg => bgFill(bg, pc.box, pc.cell.attrs, pc.cellBorder))
        if pc.cellBorder > 0 then doBorder(pc.cell.attrs, pc.cellBorder, pc.box, tblPen)
        val ccx = cx + pc.contentBox.cx
        pc.cell.content match
          case HtmlLabel.Text(block)  =>
            // valign positions the text within the (taller) content area:
            // top ⇒ text top at the area top, bottom ⇒ text bottom at the
            // area bottom, middle (default) ⇒ centred. (pos_html_cell alignment.)
            val (_, contentH) = org.jpablo.graphexplorer.graphviz.html.HtmlLayout.size(pc.cell.content, baseSize, baseName, g.images)
            val ccy = pc.cell.attrs.get("valign").map(_.toLowerCase) match
              case Some("top")    => cyc + pc.contentBox.ury - contentH / 2.0
              case Some("bottom") => cyc + pc.contentBox.lly + contentH / 2.0
              case _              => cyc + pc.contentBox.cy
            val cw = pc.contentBox.urx - pc.contentBox.llx
            val al = pc.cell.attrs.get("align").map(_.toLowerCase) match
              case Some("left")  => HtmlAlign.Left
              case Some("right") => HtmlAlign.Right
              case _             => HtmlAlign.Center
            out ++= htmlText(ccx, ccy, block, defColor, cw, al, baseSize, baseName)
          case HtmlLabel.Table(inner) =>
            // pos_html_cell calls pos_html_tbl with the whole content box, and
            // pos_html_tbl stretches the table to fill it. So the cell's VALIGN
            // does not move a nested table: its centre is the box centre.
            out ++= htmlTable(ccx, cyc + pc.contentBox.cy, inner, defColor, baseSize, baseName,
              pc.cell.attrs.get("color").getOrElse(tblPen),
              Some((pc.contentBox.urx - pc.contentBox.llx, pc.contentBox.ury - pc.contentBox.lly)))
          case HtmlLabel.Image(src, scale) =>
            // Emit an `<image>` only when the dimensions are known (else gv can't
            // load the file and draws nothing — the missing-image case). The
            // target box is the cell content box; the shared usershape placer
            // handles SCALE + centring.
            g.images.get(src).foreach { dim =>
              out ++= usershapeImage(src,
                cx + pc.contentBox.llx, cx + pc.contentBox.urx,
                cyc + pc.contentBox.lly, cyc + pc.contentBox.ury,
                dim.w, dim.h, scale)
            }
      }
      // <hr/>/<vr/> rules: degenerate (zero-width/height) black polygons.
      // HR spans the full table width; VR the full height minus the bottom gap.
      val (tl, tr) = (cx - laid.width / 2.0, cx + laid.width / 2.0)
      val (tb, tt) = (cyc - laid.height / 2.0, cyc + laid.height / 2.0)
      laid.hrs.foreach { hy =>
        val y = -(cyc + hy)
        out ++= s"""<polygon fill="black" stroke="black" points="${d2(tl)},${d2(y)} ${d2(tl)},${d2(y)} ${d2(tr)},${d2(y)} ${d2(tr)},${d2(y)} ${d2(tl)},${d2(y)}"/>\n"""
      }
      laid.vrs.foreach { vx =>
        val x  = cx + vx
        val lo = -(tb + tblSpace); val hi = -tt
        out ++= s"""<polygon fill="black" stroke="black" points="${d2(x)},${d2(lo)} ${d2(x)},${d2(hi)} ${d2(x)},${d2(hi)} ${d2(x)},${d2(lo)} ${d2(x)},${d2(lo)}"/>\n"""
      }
      if laid.border > 0 then doBorder(tbl.attrs, laid.border, tblBox, defPen)
      out.toString

    /** Default border colour of an HTML table in a label of a graph, a cluster,
      * a node or an arrow (htmltable.c `getPenColor`): the `pencolor` attr, else
      * the `color` attr, else black. */
    def labelPenColor(attr: String => Option[String]): String =
      attr("pencolor").filter(_.nonEmpty).orElse(attr("color").filter(_.nonEmpty)).getOrElse("black")

    /** Render an HTML-like graph or cluster label centred at (cx, cyc), with
      * the same code as a node label: a text block (bold, font, `<br/>`
      * lines) or a table. `None` when the markup does not parse; then the
      * caller draws the raw string as plain text, as Graphviz does. */
    def htmlLabel(cx: Double, cyc: Double, raw: String, color: String, ctx: NodeSize.LabelCtx,
                  fontSize: Double, fontName: String, defPen: String): Option[String] =
      import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlLayout, HtmlAlign}
      NodeSize.htmlLabel(raw, ctx).map {
        case HtmlLabel.Text(block) =>
          val bw = HtmlLayout.textSize(block, fontSize, fontName)._1
          htmlText(cx, cyc, block, color, bw, HtmlAlign.Center, fontSize, fontName)
        case HtmlLabel.Table(tbl) =>
          htmlTable(cx, cyc, tbl, color, fontSize, fontName, defPen = defPen)
        case HtmlLabel.Image(src, _) =>
          // A bare image: the drawn image, centred at the label centre.
          g.images.get(src).fold("") { dim =>
            val (dw, dh) = dim.drawn
            s"""<image xlink:href="$src" width="${g6(dw)}px" height="${g6(dh)}px" preserveAspectRatio="xMinYMin meet" x="${g6(cx - dw / 2.0)}" y="${g6(-(cyc + dh / 2.0))}"/>\n"""
          }
      }

    // record_gencode + gen_fields (shapes.c): outer box polygon, then per
    // table the inter-child separator polylines + per leaf the field text.
    // Boxes are node-local (centre origin, y-up) — add the node centre.
    // `pen` holds the stroke attributes of the outer box: gen_fields draws the
    // separators with the pen of the node. `defPen` is for an HTML table.
    def genFields(f: org.jpablo.graphexplorer.graphviz.layout.RecordLabel.Field,
                   ncx: Double, ncy: Double,
                   fontName: String, fontSize: Double, fontColor: String = "",
                   ctx: NodeSize.LabelCtx, pen: String, defPen: String): Unit =
      import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlLayout, HtmlAlign}
      if f.isLeaf then
        val fcx = ncx + (f.llx + f.urx) / 2.0
        val fcy = ncy + (f.lly + f.ury) / 2.0
        f.htmlLbl match
          // HTML-in-record: the field label is LT_HTML — emit_label places it
          // at the field-box centre, the block justifies within its OWN box.
          case Some(HtmlLabel.Text(block)) =>
            val bw = HtmlLayout.textSize(block, fontSize, fontName)._1
            sb ++= htmlText(fcx, fcy, block, fontColor, bw, HtmlAlign.Center, fontSize, fontName)
          case Some(HtmlLabel.Table(tbl)) =>
            sb ++= htmlTable(fcx, fcy, tbl, fontColor, fontSize, fontName, defPen)
          case Some(HtmlLabel.Image(_, _)) => () // no corpus exercise
          case None =>
            f.text.filter(_.nonEmpty).foreach { t =>
              // field text renders in the NODE's font through the same label
              // machinery as node labels (gen_fields → emit_label of the
              // field's make_label lp): \n/\l/\r splits + \N substitution.
              sb ++= textLines(fcx, fcy, t, fontColor, ctx, fontName, fontSize)
            }
      else
        f.flds.iterator.zipWithIndex.foreach { case (c, k) =>
          if k > 0 then
            val (a0, a1) =
              if f.lr then ((c.llx, c.lly), (c.llx, c.ury)) // vertical sep
              else        ((c.llx, c.ury), (c.urx, c.ury))  // horizontal sep
            sb ++= s"""<polyline fill="none" $pen points="${d2(ncx + a0._1)},${d2(-(ncy + a0._2))} ${d2(ncx + a1._1)},${d2(-(ncy + a1._2))}"/>\n"""
          genFields(c, ncx, ncy, fontName, fontSize, fontColor, ctx, pen, defPen)
        }

    val op      = if g.directed then "->" else "--"
    val nodeIdx = g.nodes.iterator.map(_.id).zipWithIndex.toMap

    def emitNode(i: Int): Unit =
      val n = g.nodes(i)
      // emit_node (emit.c:1863): the name comment, then the `comment` attribute.
      val comments = commentLine(n.id) + commentLine(n.attrs.getOrElse("comment", ""))
      // emit_node (emit.c:1873): any style token `invis` returns right after
      // the comments — no <g>, no shape, no xlabel. Object ids are
      // seq-based, so later nodes are unaffected (switch: `a` stays node17).
      if n.attrs.get("style").iterator.flatMap(_.split(",")).map(_.trim).contains("invis") then
        for xPt <- xs.get(n.id); sz <- NodeSize.nodeSize(n, g) do sb ++= comments
        return
      for xPt <- xs.get(n.id); sz <- NodeSize.nodeSize(n, g) do
        val (x, cy) = tf(xPt.value, yOf(ranks(n.id)).value)
        // getObjId (emit.c): explicit `id` attr, else `node{seq}` (== our
        // 1-based decl index — byte-exact across the corpus).
        val objId = n.attrs.get("id").filter(_.nonEmpty).getOrElse(s"${idPrefix}node${i + 1}")
        sb ++= comments
        // the <g id> IS getObjId's result — an explicit `id` attr replaces
        // the node{seq} default (svg_print_id_class; the viewer relies on
        // its injected `id="node:…"` attrs to find elements for selection).
        sb ++= groupStart(objId, "node", n.attrs.get) + ">\n"
        sb ++= s"<title>${xml(n.id)}</title>\n"
        // emit_begin_node anchor: a node with a non-empty `href`/`URL`/`tooltip`
        // wraps its shape+label in `<g id="a_{objId}"><a …>…</a></g>`
        // (svg_begin_anchor / svg_end_anchor). href aliases URL; the tooltip
        // uses the raw/dash/nbsp escape set.
        // The text of the node label (ND_label(n)->text). For a plain
        // label, this is the text of make_label: `\N` is the name, and the
        // entities are decoded. For an HTML label or a record, make_label
        // keeps the raw text, thus the default label of a record stays `\N`.
        val nLbl =
          val shape = n.attrs.getOrElse("shape", "").toLowerCase
          if n.attrs.isHtml("label") || shape == "record" || shape == "mrecord" then
            n.attrs.getOrElse("label", "\\N")
          else NodeSize.plainLabelText(n.attrs.getOrElse("label", "\\N"), NodeSize.LabelCtx.of(g, Some(n.id)))
        val nEsc    = ObjEsc.node(NodeSize.LabelCtx.of(g, Some(n.id)), nLbl)
        val href    = n.attrs.get("href").filter(_.nonEmpty).orElse(n.attrs.get("URL").filter(_.nonEmpty))
          .map(substObj(_, nEsc))
        val explicitTooltip = n.attrs.get("tooltip").filter(_.nonEmpty)
          .map(tooltipText(_, nEsc))
        // an href'd anchor with no explicit tooltip titles with the node
        // LABEL (emit_begin_node: obj->tooltip = strdup(obj->label)).
        val tooltip = explicitTooltip.orElse(
          if href.isDefined then Option(nLbl).filter(_.nonEmpty)
          else None)
        val target  = n.attrs.get("target").filter(_.nonEmpty)
        val anchored = href.isDefined || tooltip.isDefined
        if anchored then
          val a = new StringBuilder(s"""<g id="a_${xml(objId)}"><a""")
          href.foreach(h => a ++= s""" xlink:href="${xmlHref(h)}"""")
          tooltip.foreach(t => a ++= s""" xlink:title="${xmlTooltip(t)}"""")
          target.foreach(t => a ++= s""" target="${xml(t)}"""")
          a ++= ">\n"
          sb ++= a.toString
        // penColor (shapes.c:387): the outline of a node reads ONLY the
        // `color` attr, and an absent or an empty value is black. `pencolor`
        // feeds html-table borders, not node shapes. An rgba alpha becomes a
        // trailing stroke-opacity AFTER width/dash (svg_grstyle order).
        val (stroke, strokeOp) = strokeSplit(n.attrs.get("color").filter(_.nonEmpty).getOrElse("black"))
        // findFillDflt (shapes.c:399): `fillcolor`, else `color`, else the
        // default. An empty value is an unset value.
        def findFillDflt(dflt: String): String =
          n.attrs.get("fillcolor").filter(_.nonEmpty)
            .orElse(n.attrs.get("color").filter(_.nonEmpty)).getOrElse(dflt)
        // findFill: the colour or the colour list of a filled node.
        val fillSpec = findFillDflt("lightgrey")
        NodeSize.recordLayout(n, g) match
          case Some(root) =>
            // outer record box (gvrender_box → svg polygon, LL/UL/UR/LR/LL);
            // record_gencode: style=filled ⇒ fill = findFill, stroke = penColor.
            val styles = n.attrs.get("style").map(_.split(",").iterator.map(_.trim).toSet).getOrElse(Set.empty)
            val fill = fillPaint(
              if styles.contains("filled") || styles.contains("radial") then fillSpec else "none")
            val rPw = Coord.penwidthOpt(n.attrs).getOrElse(1.0)
            val rDash =
              if styles.contains("dashed") then """ stroke-dasharray="5,2""""
              else if styles.contains("dotted") then """ stroke-dasharray="1,5""""
              else ""
            val rSw = strokeWidth(rPw) + rDash + strokeOp
            val (llx, lly) = (x + root.llx, cy + root.lly)
            val (urx, ury) = (x + root.urx, cy + root.ury)
            val mrecord = n.attrs.get("shape").map(_.toLowerCase).contains("mrecord")
            // record_gencode: a colour list of 2 gives a gradient
            // (findStopColor) over the points of the drawn element.
            val recGrad =
              if styles.contains("filled") || styles.contains("radial") then
                MultiFill.findStopColor(fillSpec)
              else None
            // A gradient fills the record, also if its first color is
            // transparent. The paint of that color alone is "none".
            val recFilled = fill != "none" || recGrad.isDefined
            def recPaint(pts: IndexedSeq[(Double, Double)], filled: Boolean): String = recGrad match
              case Some((c0, c1, frac)) if filled =>
                gradientFill(objId, c0, c1.getOrElse("black"),
                  MultiFill.lateInt(n.attrs.get("gradientangle"), 0, 0), frac, styles.contains("radial"), pts)
              case _ => if filled then fill else "none"
            if mrecord || styles.contains("rounded") || styles.contains("diagonals") then
              // record_gencode: SPECIAL_CORNERS(style) (Mrecord sets rounded)
              // ⇒ round_corners over AF = LL, LR, UR, UL (CCW from LL).
              // diagonals_draw wins over rounded_draw.
              val raf = Vector((llx, lly), (urx, lly), (urx, ury), (llx, ury))
              def rpt(p: (Double, Double)) = s"${d2(p._1)},${d2(-p._2)}"
              if styles.contains("diagonals") then
                RoundCorners.diagonals(raf, 4, recFilled).foreach {
                  case RoundCorners.Op.Poly(pts, f) =>
                    val fp = recPaint(pts, f)
                    sb ++= s"""<polygon fill="$fp" stroke="$stroke"$rSw points="${(pts :+ pts.head).map(rpt).mkString(" ")}"/>\n"""
                  case RoundCorners.Op.Line(pts) =>
                    sb ++= s"""<polyline fill="none" stroke="$stroke"$rSw points="${pts.map(rpt).mkString(" ")}"/>\n"""
                }
              else
                val rpts = RoundCorners.rounded(raf)
                val pts = rpts.map(rpt)
                val fp = recPaint(rpts, recFilled)
                sb ++= s"""<path fill="$fp" stroke="$stroke"$rSw d="M${pts.head}C${pts.tail.mkString(" ")}"/>\n"""
            else
              // gvrender_box points: LL, (LL.x, UR.y), UR, (UR.x, LL.y)
              val recFill = recPaint(Vector((llx, lly), (llx, ury), (urx, ury), (urx, lly)), recFilled)
              sb ++= s"""<polygon fill="$recFill" stroke="$stroke"$rSw points="${d2(llx)},${d2(-lly)} ${d2(llx)},${d2(-ury)} ${d2(urx)},${d2(-ury)} ${d2(urx)},${d2(-lly)} ${d2(llx)},${d2(-lly)}"/>\n"""
            genFields(root, x, cy,
              n.attrs.getOrElse("fontname", "Times-Roman"),
              n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(FontSize),
              n.attrs.getOrElse("fontcolor", ""), NodeSize.LabelCtx.of(g, Some(n.id)),
              s"""stroke="$stroke"$rSw""", labelPenColor(n.attrs.get))
          case None =>
            val rx  = sz.halfWidthPt.value
            val ry  = sz.halfHeightPt.value
            val lbl = n.attrs.get("label").filter(_ != "\\N").getOrElse(n.id)
            // gv node style: `filled` ⇒ fill = findFill, else "none";
            // stroke = penColor; text = fontcolor.
            val styles = n.attrs.get("style").map(_.split(",").iterator.map(_.trim).toSet).getOrElse(Set.empty)
            // shape=point (point_init): implicitly style=filled with the pen
            // colour, and an empty label — a small filled circle.
            val isPoint = n.attrs.get("shape").contains("point")
            // point_gencode: fill = findFillDflt(n, "black").
            val pointFill = findFillDflt("black")
            val fill = fillPaint(
              if isPoint then pointFill
              else if styles.contains("filled") || styles.contains("radial") then fillSpec
              else "none")
            // penwidth ≠ 1 ⇒ every drawn outline gets stroke-width (gvrender
            // set_penwidth before the shape ops).
            // style=bold ⇒ penwidth 2 unless an explicit penwidth attr wins.
            val nodePw = Coord.penwidthOpt(n.attrs).getOrElse(1.0)
            // dashed/dotted node borders take stroke-dasharray exactly like
            // edges (gvrender pencil style; sbt's dashed boxes).
            val nodeDash =
              if styles.contains("dashed") then """ stroke-dasharray="5,2""""
              else if styles.contains("dotted") then """ stroke-dasharray="1,5""""
              else ""
            val swAttr =
              strokeWidth(nodePw) + nodeDash + strokeOp
            // checkStyle: `wedged` needs isEllipse and `striped` needs isBox,
            // both of the shape descriptor (not of the node attributes).
            val baseDesc = {
              val sn = n.attrs.getOrElse("shape", "ellipse")
              Polygon.descOf(sn).orElse(Polygon.boxDescOf(sn))
            }
            val wedgedStyle  = !isPoint && styles.contains("wedged") && baseDesc.forall(_.sides <= 2)
            val stripedStyle = !isPoint && styles.contains("striped") && baseDesc.exists(_.isBox)
            // poly_gencode: striped/wedged without `filled` set filled = 1
            // and do not set the fill colour, so a drawn fill takes the
            // colour of the parent object: the fill of emit_background.
            val polyFill =
              if wedgedStyle && fill == "none" then
                val bg = g.rootAttrs.get("bgcolor").filter(_.nonEmpty).getOrElse("white")
                fillPaint(
                  if bg == "transparent" then "lightgrey"
                  else MultiFill.findStopColor(bg).fold(bg)(_._1))
              else fill
            // Multi-colour fills (poly_gencode). `fillSpec` is the colour
            // list. A filled node (`radial` is filled too, checkStyle) with
            // a list of 2 colours gets a gradient (findStopColor). The
            // stripes and the wedges draw with THIN_LINE (0.5) or less.
            val nodeGrad =
              if !isPoint && (styles.contains("filled") || styles.contains("radial")) then
                MultiFill.findStopColor(fillSpec)
              else None
            def fillAt(a: => IndexedSeq[(Double, Double)]): String = nodeGrad match
              case Some((c0, c1, frac)) =>
                gradientFill(objId, c0, c1.getOrElse("black"),
                  MultiFill.lateInt(n.attrs.get("gradientangle"), 0, 0), frac, styles.contains("radial"), a)
              case None => polyFill
            // A gradient fills the node, also if its first color is transparent
            // and `polyFill` is "none". `fillAt` then replaces this paint.
            val shapeFill = if nodeGrad.isDefined then "black" else polyFill
            val thinPw = if nodePw > 0.5 then 0.5 else nodePw
            val thinSw =
              strokeWidth(thinPw) + nodeDash + strokeOp
            // `image` (a usershape) still draws as a rectangle <polygon>
            // (corners UR,UL,LL,LR,UR in flipped-y). Every builtin polygon
            // shape (the box family included) goes through [[polyGencode]].
            val boxLike   = Set("image")
            val shapeName = n.attrs.get("shape").getOrElse("")
            val noShape   = Set("plaintext", "none", "plain").contains(shapeName)
            // node-local, y-up box corners (poly_init isBox vertex order:
            // TR,TL,BL,BR).
            def af    = Vector((rx, ry), (-rx, ry), (-rx, -ry), (rx, -ry))
            def afSvg(p: (Double, Double)) = s"${d2(x + p._1)},${d2(-(cy + p._2))}"
            // poly_gencode (shapes.c:2948): xsize = (ND_lw + ND_rw) / width
            // scales the x of every vertex. It is 1, unless ND_rw keeps the
            // self-loop space (Spline.keptSelfRw).
            val keptSw = Spline.keptSelfRw(g).get(n.id)
            val xsize  = keptSw.fold(1.0)(Spline.keptXsize(sz.widthPt.value, _))
            val polyOpt =
              if isPoint then None
              else NodeSize.polygon(n, g).map(p =>
                if xsize == 1.0 then p else p.copy(rings = p.rings.map(_.map((vx, vy) => (vx * xsize, vy)))))
            if polyOpt.isDefined then
              sb ++= polyGencode(NodeSize.polyDescOf(n).get, polyOpt.get, x, cy, shapeFill, stroke,
                swAttr, strokeOp, styles,
                fillAt = pts => nodeGrad match
                  case Some((c0, c1, frac)) =>
                    gradientDefs(objId, c0, c1.getOrElse("black"),
                      MultiFill.lateInt(n.attrs.get("gradientangle"), 0, 0), frac, styles.contains("radial"), pts)
                  case None => ("", ""),
                stripes = Option.when(stripedStyle) { (ring, transparent) =>
                  val (pn, sw) = if transparent then ("none", thinSw.stripSuffix(strokeOp)) else (stroke, thinSw)
                  MultiFill.stripes(ring, fillSpec, rotate = true).fold("")(_.map { (c, sp) =>
                    s"""<polygon fill="${fillPaint(c)}" stroke="$pn"$sw points="${svgPts(sp :+ sp.head)}"/>\n"""
                  }.mkString)
                })
            else if boxLike.contains(shapeName) then
              val (l, rr)  = (x - rx, x + rx)
              val (t, b)   = (-(cy + ry), -(cy - ry))
              // poly_gencode tests STRIPED before the special corners.
              val striped = styles.contains("striped")
              if styles.contains("rounded") && !striped then
                // round_corners' ROUNDED branch over poly_init's box AF
                // (TR, TL, BL, BR) ⇒ the path starts on the top edge and runs
                // counter-clockwise. Same generator as the rounded cluster box.
                val rpts = RoundCorners.rounded(af)
                val pts = rpts.map(afSvg)
                val rf = fillAt(rpts.map((px, py) => (x + px, cy + py)))
                sb ++= s"""<path fill="$rf" stroke="$stroke"$swAttr d="M${pts.head}C${pts.tail.mkString(" ")}"/>\n"""
              else
                // one rectangle per periphery (poly p_box, sides=4): innermost
                // first and filled, each outer ring GAP larger, outlines only.
                val peris = math.max(NodeSize.peripheriesOf(n), 1)
                var k = 0
                while k < peris do
                  val off = 4.0 * (peris - 1 - k) // GAP; inner ring is smallest
                  val (l2, rr2, t2, b2) = (l + off, rr - off, t + off, b - off)
                  // the ring in graph coordinates (poly_init AF: TR, TL, BL, BR)
                  val ring = Vector((rr2, -t2), (l2, -t2), (l2, -b2), (rr2, -b2))
                  // stripedBox (rotate = 1) on the innermost ring; then the
                  // outline has no fill.
                  if striped && k == 0 then
                    MultiFill.stripes(ring, fillSpec, rotate = true).foreach(_.foreach { (c, sp) =>
                      sb ++= s"""<polygon fill="${fillPaint(c)}" stroke="$stroke"$thinSw points="${svgPts(sp :+ sp.head)}"/>\n"""
                    })
                  val rf = if k == 0 && !striped then fillAt(ring) else "none"
                  sb ++= s"""<polygon fill="$rf" stroke="$stroke"$swAttr points="${d2(rr2)},${d2(t2)} ${d2(l2)},${d2(t2)} ${d2(l2)},${d2(b2)} ${d2(rr2)},${d2(b2)} ${d2(rr2)},${d2(t2)}"/>\n"""
                  k += 1
            else
                  // ellipse family: draw `peripheries` concentric rings from the
                  // inner (label-fit) outward; each ring is GAP larger (poly_gencode
                  // draws periphery 0 first). doublecircle ⇒ 2 rings (18, 22).
                  val peris = NodeSize.peripheriesOf(n)
                  val gap   = 4.0 // const.h GAP
                  // point_gencode: the point_init radii; peripheries=0 draws
                  // one ring with the pen in the fill colour. poly_gencode:
                  // peripheries=0 and filled draws one ring with a
                  // transparent pen.
                  val pointR = if isPoint then NodeSize.pointRadii(n) else Vector.empty
                  val noRing = peris == 0 && (isPoint || shapeFill != "none")
                  val ringStroke =
                    if !noRing then stroke
                    else if isPoint then strokeSplit(pointFill)._1
                    else "none"
                  var j     = 0
                  // WEDGED (isEllipse, a colour list): wedgedEllipse on the
                  // innermost ring, then that ring has no fill.
                  val wedged = wedgedStyle && MultiFill.multicolor(fillSpec)
                  while j < peris || (noRing && j == 0) do
                    val off = gap * math.max(peris - 1 - j, 0) // inner ring is smallest
                    // poly_init, ellipse branch: with peripheries=0, `outp >
                    // peripheries` holds, so vertex ring 0 is the outline at
                    // penwidth/2 (the attribute) outside the bb.
                    val (erx, ery) =
                      if isPoint then (pointR(j), pointR(j))
                      else if peris == 0 then
                        val opw = Polygon.attrPenwidth(n.attrs)
                        ((rx + opw / 2) * xsize, ry + opw / 2)
                      else ((rx - off) * xsize, ry - off)
                    if wedged && j == 0 then
                      val wSw = if ringStroke == "none" then thinSw.stripSuffix(strokeOp) else thinSw
                      MultiFill.wedges((x, cy), erx, ery, fillSpec).foreach(_.foreach { (c, wp) =>
                        sb ++= s"""<path fill="${fillPaint(c)}" stroke="$ringStroke"$wSw d="M${svgPts(wp.take(1))}C${svgPts(wp.drop(1))}"/>\n"""
                      })
                    // fill innermost periphery only (poly_gencode, point_gencode)
                    val ef =
                      if j != 0 || wedged then "none"
                      else if isPoint then fill
                      else fillAt(Vector((x, cy), (x + erx, cy + ery)))
                    sb ++= s"""<ellipse fill="$ef" stroke="$ringStroke"$swAttr cx="${d2(x)}" cy="${d2(-cy)}" rx="${d2(erx)}" ry="${d2(ery)}"/>\n"""
                    if !isPoint && (shapeName == "Mcircle" || styles.contains("diagonals")) then
                      // Mcircle_hack (style.diagonals, once for each periphery):
                      // two horizontal chords near top/bottom (x=rw·0.6614,
                      // y=ht/2·0.75, on the unit circle x²+y²≈1).
                      val px = (rx + keptSw.getOrElse(0.0)) * 0.6614 // ND_rw * x
                      val py = ry * 0.75
                      sb ++= s"""<polyline fill="none" stroke="$ringStroke"$swAttr points="${afSvg((px, py))} ${afSvg((-px, py))}"/>\n"""
                      sb ++= s"""<polyline fill="none" stroke="$ringStroke"$swAttr points="${afSvg((px, -py))} ${afSvg((-px, -py))}"/>\n"""
                    j += 1
            // node `image=`: place the image inside the node's bounding box
            // (gvrender_usershape — natural size, centred), after the border and
            // before the label. Every bordered shape (box, ellipse, convex
            // polygon) centres the image in its `2rx × 2ry` bbox; a borderless
            // shape (plaintext/none/plain) is left to its own image path.
            if !noShape then
              n.attrs.get("image").filter(_.nonEmpty).foreach { src =>
                g.images.get(src).foreach { dim =>
                  // `gvrender_usershape` gets AF = the innermost-periphery
                  // vertices, so the placement box is their bounding box. For a
                  // convex polygon that differs from the node box (a triangle's
                  // vertices sit asymmetrically inside its bbox); box/ellipse
                  // fall back to the node box (2rx × 2ry).
                  val (bllx, burx, blly, bury) = polyOpt.orElse(NodeSize.polygon(n, g)) match
                    case Some(poly) =>
                      val vx = poly.vertices.map(_._1); val vy = poly.vertices.map(_._2)
                      (x + vx.min, x + vx.max, cy + vy.min, cy + vy.max)
                    case None => (x - rx * xsize, x + rx * xsize, cy - ry, cy + ry)
                  sb ++= usershapeImage(src, bllx, burx, blly, bury,
                    dim.w, dim.h, n.attrs.get("imagescale"),
                    n.attrs.get("imagepos").getOrElse("mc"))
                }
              }
            // HTML-like label ⇒ render the parsed content; else the plain text.
            if n.attrs.isHtml("label") then
              import org.jpablo.graphexplorer.graphviz.html.HtmlLabel
              NodeSize.htmlLabel(n.attrs.getOrElse("label", ""), NodeSize.LabelCtx.of(g, Some(n.id))) match
                case Some(HtmlLabel.Text(block)) =>
                  val nfs = n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0)
                  val nfn = n.attrs.getOrElse("fontname", "Times-Roman")
                  val bw = org.jpablo.graphexplorer.graphviz.html.HtmlLayout.textSize(block, nfs, nfn)._1
                  sb ++= htmlText(x, cy, block, n.attrs.get("fontcolor").getOrElse(""), bw,
                    org.jpablo.graphexplorer.graphviz.html.HtmlAlign.Center, nfs, nfn)
                case Some(HtmlLabel.Table(tbl)) =>
                  val nfs = n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0)
                  val nfn = n.attrs.getOrElse("fontname", "Times-Roman")
                  sb ++= htmlTable(x, cy, tbl, n.attrs.get("fontcolor").getOrElse(""), nfs, nfn,
                    defPen = labelPenColor(n.attrs.get))
                case Some(HtmlLabel.Image(src, _)) =>
                  // Bare-image node label: the drawn image, centred in the node.
                  g.images.get(src).foreach { dim =>
                    val (dw, dh) = dim.drawn
                    sb ++= s"""<image xlink:href="$src" width="${g6(dw)}px" height="${g6(dh)}px" preserveAspectRatio="xMinYMin meet" x="${g6(x - dw / 2.0)}" y="${g6(-(cy + dh / 2.0))}"/>\n"""
                  }
                case None                     => if lbl.nonEmpty then sb ++= textLines(x, cy, lbl, n.attrs.get("fontcolor").getOrElse(""), NodeSize.LabelCtx.of(g, Some(n.id)), n.attrs.getOrElse("fontname", "Times-Roman"),
                    n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(FontSize))
            // an empty label (`label=""`) draws no <text> (emit_label skips it);
            // shape=point has an implicit empty label.
            else if lbl.nonEmpty && !isPoint then
              val va = n.attrs.get("labelloc").map(_.headOption.getOrElse('c')).filter(c => c == 't' || c == 'b').getOrElse('c')
              sb ++= textLines(x, cy, lbl, n.attrs.get("fontcolor").getOrElse(""), NodeSize.LabelCtx.of(g, Some(n.id)), n.attrs.getOrElse("fontname", "Times-Roman"),
                n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(FontSize),
                valign = va, spaceY = if va != 'c' then NodeSize.labelSpaceY(n, g) else 0.0)
        // external label (addXLabels) at its placed centre, emitted after
        // the shape+label (emit_node xlabel order). An HTML-like xlabel draws
        // its parsed content (emit_html_label), with the font of the node,
        // as XLabels.place sizes it. Else the label is plain text.
        n.attrs.get("xlabel").filter(_.nonEmpty).foreach { xl =>
          xlabels.nodes.get(n.id).foreach { p =>
            val (lx, ly) = tf(p.cx, p.cy)
            val col  = n.attrs.get("fontcolor").getOrElse("")
            val html =
              if n.attrs.isHtml("xlabel") then
                htmlLabel(lx, ly, xl, col, NodeSize.LabelCtx.of(g, Some(n.id)),
                  n.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0),
                  n.attrs.getOrElse("fontname", "Times-Roman"), labelPenColor(n.attrs.get))
              else None
            sb ++= html.getOrElse(textLines(lx, ly, xl, col, NodeSize.LabelCtx.of(g, Some(n.id)),
              n.attrs.getOrElse("fontname", "Times-Roman")))
          }
        }
        if anchored then sb ++= "</a>\n</g>\n" // svg_end_anchor
        sb ++= "</g>\n"

    // The port of a `samehead` or `sametail` group has no name (sameport.c:157).
    lazy val sameEnds = SamePort.ends(g)
    def emitEdge(ix: Int, ei: Int): Unit =
      val e = g.edges(ix)
      // The ports of the title: `ED_tail_port(e).name` and `ED_head_port(e).name`.
      def titlePort(id: String, name: Option[String]): String =
        name.filterNot(_ => sameEnds((ix, id))).fold("")(":" + _)
      val tp = titlePort(e.tail, e.tailPortName)
      val hp = titlePort(e.head, e.headPortName)
      // edge_in_box (emit.c:2375): an edge without a spline is on the page only
      // when it has a label. An unset label has the position (0,0), and it
      // overlaps the page too. emit_edge then writes all but the line: the
      // comment, the group, the title, the link, and a label that is set. This
      // occurs with splines=none, and for an edge that concentrate=true and
      // splines=curved draw as another edge (565).
      val drawn = spl.get(ix)
      if drawn.isDefined || e.attrs.get("label").exists(_.nonEmpty) then
        scala.util.boundary {
          // emit_edge (emit.c:2738): the comment with the name of the edge has
          // no port (agnameof tail/head), and the `comment` attribute follows;
          // the `<title>` is the `\E` expansion = tail[:port]op head[:port]
          // where port = chkPort `.name` (after the first ':' if any, else
          // whole) = compass when a field+compass was given (`f2:s` ⇒ `s`).
          val name = s"${e.tail}$op${e.head}"
          val label = s"${e.tail}$tp$op${e.head}$hp"
          sb ++= commentLine(name) + commentLine(e.attrs.getOrElse("comment", ""))
          // style=invis: the edge ranks/routes normally (json0 keeps its pos)
          // and its COMMENTS print, but the drawing <g> is skipped entirely.
          if e.attrs.get("style").exists(_.split(",").iterator.map(_.trim).contains("invis")) then
            scala.util.boundary.break()
          // getObjId (emit.c): an explicit `id` attr overrides `edge{seq}`
          // (ds declares `id = 0..16` on every edge).
          val edgeObjId = e.attrs.get("id").filter(_.nonEmpty).getOrElse(s"${idPrefix}edge$ei")
          sb ++= groupStart(edgeObjId, "edge", e.attrs.get) + ">\n"
          sb ++= s"<title>${xml(label)}</title>\n"
          // emit_begin_edge anchors: href/URL is the shared default; the
          // GRAPHICS anchor (`a_{objId}`, wrapping spline+arrows) fires iff
          // edge url || EXPLICIT tooltip (`tooltip`/`edgetooltip` attr), the
          // LABEL anchor (`a_{objId}-label`, emit_edge_label) iff labelurl ||
          // explicit `labeltooltip`. Both tooltips default to the label TEXT
          // (used only when the url makes the anchor fire anyway).
          // the text of make_label (ED_label(e)->text): entities decoded
          val eLblTxt   = e.attrs.get("label").filter(_.nonEmpty)
            .map(t => if e.attrs.isHtml("label") then t else NodeSize.plainLabelText(t, labelCtx))
          // emit_begin_edge sends each url and each explicit tooltip of the
          // edge through strdup_and_subst_obj: `\E` is the text of the title.
          val eEsc      = ObjEsc.edge(labelCtx, label, e.tail, e.head, eLblTxt)
          val eDfltUrl  = e.attrs.get("href").orElse(e.attrs.get("URL")).filter(_.nonEmpty).map(substObj(_, eEsc))
          val eUrl      = e.attrs.get("edgehref").orElse(e.attrs.get("edgeURL")).filter(_.nonEmpty)
            .map(substObj(_, eEsc)).orElse(eDfltUrl)
          val eLblUrl   = e.attrs.get("labelhref").orElse(e.attrs.get("labelURL")).filter(_.nonEmpty)
            .map(substObj(_, eEsc)).orElse(eDfltUrl)
          val eExpTip   = e.attrs.get("tooltip").orElse(e.attrs.get("edgetooltip")).filter(_.nonEmpty)
          val eLblExpTip = e.attrs.get("labeltooltip").filter(_.nonEmpty)
          val eTip      = eExpTip.map(tooltipText(_, eEsc)).orElse(eLblTxt)
          val eLblTip   = eLblExpTip.map(tooltipText(_, eEsc)).orElse(eLblTxt)
          val eDfltTgt  = e.attrs.get("target").filter(_.nonEmpty)
          val eTgt      = e.attrs.get("edgetarget").filter(_.nonEmpty).orElse(eDfltTgt)
          val eLblTgt   = e.attrs.get("labeltarget").filter(_.nonEmpty).orElse(eDfltTgt)
          def edgeAnchorOpen(id: String, url: Option[String], tip: Option[String], tgt: Option[String]): Unit =
            val a = new StringBuilder(s"""<g id="a_${xml(id)}"><a""")
            url.foreach(h => a ++= s""" xlink:href="${xmlHref(h)}"""")
            tip.foreach(t => a ++= s""" xlink:title="${xmlTooltip(t)}"""")
            tgt.foreach(t => a ++= s""" target="${xml(t)}"""")
            a ++= ">\n"
            sb ++= a.toString
          val eAnchored    = eUrl.isDefined || eExpTip.isDefined
          val eLblAnchored = eLblUrl.isDefined || eLblExpTip.isDefined
          if eAnchored then edgeAnchorOpen(edgeObjId, eUrl, eTip, eTgt)
          // map_point: each point of the spline in the drawing frame.
          def drawing(bz: Spline.ESpline): Vector[Spline.XY] =
            bz.pts.map(p => { val (x, y) = tf(p.x, p.y); Spline.XY(x, y) })
          drawn.foreach { es =>
            val pts  = drawing(es)
            val head = pts.head
            val rest = pts.tail.map(p => s"${d2(p.x)},${d2(-p.y)}").mkString(" ")
            // gv edge: stroke = `color` (black if it is absent or empty);
            // `dashed`/`dotted` style ⇒ stroke-dasharray. An arrow takes the
            // same stroke, and its fill is `arrowFill`.
            val eStroke = e.attrs.get("color").filter(_.nonEmpty).getOrElse("black")
            val eStyles = e.attrs.get("style").map(_.split(",").iterator.map(_.trim).toSet).getOrElse(Set.empty)
            val dash =
              if eStyles.contains("dashed") then """ stroke-dasharray="5,2""""
              else if eStyles.contains("dotted") then """ stroke-dasharray="1,5""""
              else ""
            val ePw = Coord.penwidthOpt(e.attrs).getOrElse(1.0)
            val eSw = strokeWidth(ePw)
            // emit_edge_graphics `numc` branch (emit.c:2244): a ':'-separated
            // color list (with no weights) draws PARALLEL beziers, one per
            // color: perpendicular offsets per control point (computeoffset_p
            // at segment joins, computeoffset_qr — shared by both interior
            // points — inside a segment; SEP=2, EPSILON=1e-4 stabilized),
            // starting at pt − (2+numc)/2·off and advancing +off per color
            // (strtok skips empty components; numc counts RAW ':'s). The tail
            // arrow takes the 2nd color, the head arrow the 1st.
            val numc  = eStroke.count(_ == ':')
            // emit_edge_graphics (emit.c:2190): a list with a ':' and a ';' goes
            // to `multicolor` before the other branches. If a weight is bad, the
            // other branches draw with black, and `numc` keeps its value.
            val hasWeights = numc > 0 && eStroke.contains(';')
            val weights    = if hasWeights then MultiFill.parseSegs(eStroke).map(_._1) else None
            val lineCol    = if hasWeights && weights.isEmpty then "black" else eStroke
            val comps = lineCol.split(":").iterator.filter(_.nonEmpty).toVector
            // multicolor (emit.c:2028): `weights` cuts each bezier of the edge into
            // one piece for each color. A piece keeps the pen width and the dash.
            def piecesOf(bz: Vector[Spline.XY]): Vector[(String, Vector[Spline.XY])] =
              weights.fold(Vector.empty)(MultiFill.splitLine(bz, _))
            def drawPieces(pieces: Vector[(String, Vector[Spline.XY])]): Unit =
              pieces.foreach { (c, piece) =>
                val (cp, cop) = strokeSplit(c)
                val ps = piece.map(p => s"${d2(p.x)},${d2(-p.y)}")
                sb ++= s"""<path fill="none" stroke="$cp"$eSw$dash$cop d="M${ps.head}C${ps.tail.mkString(" ")}"/>\n"""
              }
            // emit_edge_graphics `tapered` branch (emit.c:2223): it comes before
            // the `numc` branch. The edge is a filled polygon (taper.c) with a
            // transparent pen and the edge color as fill, from list[0] only.
            val tapered = weights.isEmpty && eStyles.contains("tapered")
            val multi = weights.isEmpty && !tapered && numc > 0
            val pieces = piecesOf(pts)
            if weights.isDefined then drawPieces(pieces)
            else if tapered then
              import org.jpablo.graphexplorer.graphviz.layout.Taper
              val poly = Taper.taper(pts.map(p => (p.x, p.y)),
                Taper.radFunc(e.attrs.get("dir"), g.directed), ePw)
              val ps = (poly :+ poly.head).map(p => s"${d2(p._1)},${d2(-p._2)}").mkString(" ")
              sb ++= s"""<polygon fill="${fillPaint(lineCol)}" stroke="none"$eSw$dash points="$ps"/>\n"""
            else if multi then
              val SepE = 2.0; val EpsE = 0.0001
              val np = pts.length
              def offP(p: Spline.XY, q: Spline.XY): (Double, Double) =
                val x = p.x - q.x; val y = p.y - q.y
                val d = SepE / math.sqrt(x * x + y * y + EpsE)
                (y * d, -x * d)
              def offQR(p: Spline.XY, q: Spline.XY, r: Spline.XY, s: Spline.XY): (Double, Double) =
                var x = q.x - r.x; var y = q.y - r.y
                var len = math.hypot(x, y)
                if len < EpsE then
                  x = p.x - s.x; y = p.y - s.y
                  len = math.sqrt(x * x + y * y + EpsE)
                val d = SepE / len
                (y * d, -x * d)
              val off = new Array[(Double, Double)](np)
              var pf3 = pts(0); var pf2 = Spline.XY(0, 0)
              var j = 0
              while j < np - 1 do
                val pf0 = pf3; val pf1 = pts(j + 1)
                off(j) = if j == 0 then offP(pf0, pf1) else offP(pf2, pf1)
                pf2 = pts(j + 2); pf3 = pts(j + 3)
                val o = offQR(pf0, pf1, pf2, pf3)
                off(j + 1) = o; off(j + 2) = o
                j += 3
              off(j) = offP(pf2, pf3)
              val numc2 = (2.0 + numc) / 2.0
              val tmp = Array.tabulate(np)(k => (pts(k).x - numc2 * off(k)._1, pts(k).y - numc2 * off(k)._2))
              comps.foreach { c0 =>
                var k = 0
                while k < np do
                  tmp(k) = (tmp(k)._1 + off(k)._1, tmp(k)._2 + off(k)._2)
                  k += 1
                val body = (1 until np).map(k => s"${d2(tmp(k)._1)},${d2(-tmp(k)._2)}").mkString(" ")
                val (cp, cop) = strokeSplit(c0)
                sb ++= s"""<path fill="none" stroke="$cp"$eSw$dash$cop d="M${d2(tmp(0)._1)},${d2(-tmp(0)._2)}C$body"/>\n"""
              }
            else
              val (ep, eop) = strokeSplit(eStroke)
              sb ++= s"""<path fill="none" stroke="$ep"$eSw$dash$eop d="M${d2(head.x)},${d2(-head.y)}C$rest"/>\n"""
            val headArrowCol = if multi then svgColor(comps.head) else lineCol
            val tailArrowCol = if multi && comps.length > 1 then svgColor(comps(1)) else headArrowCol
            // late_nnstring(e, E_fillcolor, color) (emit.c:2216): `fillcolor` is
            // the fill of the arrows, and an empty value is the line color. For a
            // color list, C sets the fill again from the list, but not if the
            // edge is `tapered`.
            val arrowFill = e.attrs.get("fillcolor").filter(v => v.nonEmpty && (tapered || numc == 0))
            // arrow_gen per drawn end (emit_edge_graphics: tail arrow at sp
            // with the FIRST spline point, then head arrow at ep with the
            // LAST) — arrow_flags decides which ends draw and with what name.
            def drawArrow(attach: Spline.XY, base: Spline.XY, flag: Int, aCol: String): Unit =
              val tip = { val (x, y) = tf(attach.x, attach.y); Spline.XY(x, y) }
              // arrow_gen (arrows.c) has no length guard: EPSILON keeps a zero-length
              // arrow vector stable, so a degenerate spline (a curved self-loop)
              // still draws its arrowhead.
              locally:
                val pw = Coord.penwidthOpt(e.attrs).getOrElse(1.0)
                val as = e.attrs.get("arrowsize").flatMap(_.toDoubleOption).getOrElse(1.0)
                def pt(p: (Double, Double)) = s"${d2(p._1)},${d2(-p._2)}"
                val (aPen, aPenOp0) = strokeSplit(aCol)
                val aFill           = fillPaint(arrowFill.getOrElse(aCol))
                // arrow_gen keeps the edge's penwidth (svg stroke-width, before
                // stroke-opacity) but resets the dash style to solid.
                val aPenOp =
                  strokeWidth(pw) + aPenOp0
                // The geometry knows nothing about SVG; it hands back the same
                // gvrender_* primitives the C emits, in the same order.
                Arrow.gen(flag, (tip.x, tip.y), (base.x, base.y), as, pw).foreach {
                  case Arrow.Prim.Polygon(a, filled) =>
                    // svg_polygon repeats the first point ("because Adobe SVG is broken")
                    val poly = (a.map(pt) :+ pt(a(0))).mkString(" ")
                    val fill = if filled then aFill else "none"
                    sb ++= s"""<polygon fill="$fill" stroke="$aPen"$aPenOp points="$poly"/>\n"""
                  case Arrow.Prim.Polyline(a) =>
                    sb ++= s"""<polyline fill="none" stroke="$aPen"$aPenOp points="${a.map(pt).mkString(" ")}"/>\n"""
                  case Arrow.Prim.Ellipse(c, r, filled) =>
                    val fill = if filled then aFill else "none"
                    sb ++= s"""<ellipse fill="$fill" stroke="$aPen"$aPenOp cx="${d2(c._1)}" cy="${d2(-c._2)}" rx="${d2(r)}" ry="${d2(r)}"/>\n"""
                  case Arrow.Prim.Curve(a) =>
                    val body = a.tail.map(pt).mkString(" ")
                    sb ++= s"""<path fill="none" stroke="$aPen"$aPenOp d="M${pt(a(0))}C$body"/>\n"""
                }
            val (sFlag0, eFlag0) = org.jpablo.graphexplorer.graphviz.layout.Concentrate.arrowFlags(g, ix)
            // emit_edge_graphics draws bz.sflag at sp and bz.eflag at ep. A
            // swapped spline (Spline.ESpline.swapped) has the two flags in
            // the other places.
            val (sFlag, eFlag) = if es.swapped then (eFlag0, sFlag0) else (sFlag0, eFlag0)
            // multicolor: the tail arrow takes the first color of the list, also
            // if that color draws no piece. The head arrow takes the color of the
            // last piece. An absent color is black.
            val (tailCol, headCol) = weights.fold((tailArrowCol, headArrowCol))(segs =>
              (segs.headOption.flatMap(_.color).getOrElse("#000000"), pieces.lastOption.fold("#000000")(_._1)))
            if sFlag != Arrow.TypeNone then es.sp.foreach(spR => drawArrow(spR, pts.head, sFlag, tailCol))
            if eFlag != Arrow.TypeNone then es.ep.foreach(epR => drawArrow(epR, pts.last, eFlag, headCol))
            // emit_edge_graphics (emit.c:2352): the plain branch and `multicolor`
            // draw each bezier of ED_spl(e) and then its arrows. Only
            // concentrate=true makes more than one bezier. The tapered and the
            // parallel branches keep the first bezier only (no corpus).
            if !tapered && !multi then
              es.rest.foreach { bz =>
                val bp = drawing(bz)
                val body = bp.tail.map(p => s"${d2(p.x)},${d2(-p.y)}").mkString(" ")
                val (ep, eop) = strokeSplit(eStroke)
                if weights.isDefined then drawPieces(piecesOf(bp))
                else sb ++= s"""<path fill="none" stroke="$ep"$eSw$dash$eop d="M${d2(bp.head.x)},${d2(-bp.head.y)}C$body"/>\n"""
                if sFlag != Arrow.TypeNone then bz.sp.foreach(spR => drawArrow(spR, bp.head, sFlag, tailCol))
                if eFlag != Arrow.TypeNone then bz.ep.foreach(epR => drawArrow(epR, bp.last, eFlag, headCol))
              }
          }
          if eAnchored then sb ++= "</a>\n</g>\n"
          // emit_attachment (emit.c:1920): `decorate=true` ties a label to the
          // curve with a polyline along the label box's bottom edge and on to
          // the nearest point of the spline. It uses the FONT colour rather
          // than the edge's — parallel multicoloured edges would be ambiguous
          // otherwise — and is always solid, whatever the edge style is.
          val decorated = NodeSize.mapBool(e.attrs.get("decorate"))
          def attachment(lpx: Double, lpy: Double, w: Double, h: Double, text: String): Unit =
            drawn.filter(_ => text.exists(c => !c.isWhitespace)).foreach { es =>
              val (ax, ay) = (lpx + w / 2.0, lpy - h / 2.0)
              val cl       = closestOnSpline(drawing(es), (lpx, lpy))
              val (fPen, fOp) = strokeSplit(e.attrs.get("fontcolor").filter(_.nonEmpty).getOrElse("black"))
              val pl = Seq((ax, ay), (ax - w, ay), cl).map((x, y) => s"${d2(x)},${d2(-y)}").mkString(" ")
              sb ++= s"""<polyline fill="none" stroke="$fPen"$fOp points="$pl"/>\n"""
            }
          // edge label text at its lp (make_chain label_vnode): HTML ⇒ the
          // parsed block, else a multi-line plain label (`\n`/`\l`/`\r`).
          e.attrs.get("label").filter(_.nonEmpty).foreach { lbl =>
            labelPos.get(ix).foreach { lp =>
              if eLblAnchored then edgeAnchorOpen(s"$edgeObjId-label", eLblUrl, eLblTip, eLblTgt)
              // map_edge (postproc.c) does not move the label of an edge without
              // a spline. That label stays in the frame of the C layout (565).
              val (lpx, lpy) =
                if drawn.isDefined then tf(lp.x, lp.y) else (lp.x, lp.y + Spline.orthoFrameDy(g))
              val col = e.attrs.get("fontcolor").getOrElse("")
              if e.attrs.isHtml("label") then
                import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlLayout, HtmlAlign}
                NodeSize.htmlLabel(lbl, labelCtx) match
                  case Some(HtmlLabel.Text(block)) =>
                    val efs = e.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0)
                    val efn = e.attrs.getOrElse("fontname", "Times-Roman")
                    val bw = HtmlLayout.textSize(block, efs, efn)._1
                    sb ++= htmlText(lpx, lpy, block, col, bw, HtmlAlign.Center, efs, efn)
                  case Some(HtmlLabel.Table(tbl)) =>
                    val efs = e.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0)
                    val efn = e.attrs.getOrElse("fontname", "Times-Roman")
                    sb ++= htmlTable(lpx, lpy, tbl, col, efs, efn, labelPenColor(e.attrs.get))
                  case _                          => ()
              else
                sb ++= textLines(lpx, lpy, lbl, col, labelCtx, e.attrs.getOrElse("fontname", "Times-Roman"),
                  e.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(FontSize))
              if decorated then
                val (lw, lh) = Coord.edgeLabelDim(e, g)
                attachment(lpx, lpy, lw, lh, lbl)
              if eLblAnchored then sb ++= "</a>\n</g>\n"
            }
          }
          // external edge label (addXLabels) after the regular label; gv's
          // xlabel emit_edge_label call reuses the SAME `{id}-label` anchor id.
          e.attrs.get("xlabel").filter(_.nonEmpty).foreach { xl =>
            xlabels.edges.get(ix).foreach { p =>
              if eLblAnchored then edgeAnchorOpen(s"$edgeObjId-label", eLblUrl, eLblTip, eLblTgt)
              val (lx, ly) = tf(p.cx, p.cy)
              // An HTML-like xlabel draws its parsed content, as for a node.
              val col  = e.attrs.get("fontcolor").getOrElse("")
              val html =
                if e.attrs.isHtml("xlabel") then
                  htmlLabel(lx, ly, xl, col, labelCtx, e.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(14.0),
                    e.attrs.getOrElse("fontname", "Times-Roman"), labelPenColor(e.attrs.get))
                else None
              sb ++= html.getOrElse(textLines(lx, ly, xl, col, labelCtx, e.attrs.getOrElse("fontname", "Times-Roman")))
              // gv passes the spline to the xlabel's emit_edge_label too, so a
              // decorated edge attaches BOTH of its labels.
              if decorated then attachment(lx, ly, p.w, p.h, xl)
              if eLblAnchored then sb ++= "</a>\n</g>\n"
            }
          }
          // The end labels (emit_end_edge, emit.c:2708): the head label, then
          // the tail label, each in its own font (labelfontname etc.). The
          // anchor `{id}-headlabel` fires iff headURL/headhref (else the URL
          // of the edge) or an explicit headtooltip. The tooltip defaults to
          // the text of the end label. The same rules apply to the tail.
          def endLabel(head: Boolean, placed: Map[Int, org.jpablo.graphexplorer.graphviz.layout.XLabels.Placed]): Unit =
            val side = if head then "head" else "tail"
            org.jpablo.graphexplorer.graphviz.layout.XLabels.endLabel(e, head).foreach { l =>
              placed.get(ix).foreach { p =>
                val url    = e.attrs.get(s"${side}href").orElse(e.attrs.get(s"${side}URL")).filter(_.nonEmpty)
                  .map(substObj(_, eEsc)).orElse(eDfltUrl)
                val expTip = e.attrs.get(s"${side}tooltip").filter(_.nonEmpty)
                val tgt    = e.attrs.get(s"${side}target").filter(_.nonEmpty).orElse(eDfltTgt)
                val anchored = url.isDefined || expTip.isDefined
                if anchored then edgeAnchorOpen(s"$edgeObjId-${side}label", url,
                  expTip.map(tooltipText(_, eEsc)).orElse(Some(if l.html then l.text else NodeSize.plainLabelText(l.text, labelCtx))), tgt)
                val (lx, ly) = tf(p.cx, p.cy)
                val html =
                  if l.html then htmlLabel(lx, ly, l.text, l.fontColor, labelCtx, l.fontSize, l.fontName,
                    labelPenColor(e.attrs.get))
                  else None
                sb ++= html.getOrElse(textLines(lx, ly, l.text, l.fontColor, labelCtx, l.fontName, l.fontSize))
                if anchored then sb ++= "</a>\n</g>\n"
              }
            }
          endLabel(head = true, xlabels.heads)
          endLabel(head = false, xlabels.tails)
          sb ++= "</g>\n"
        }

    // gv svg emit order: for each node (first-mention order) emit it, then per
    // out-edge emit the head node (if unseen) then the edge — so nodes/edges
    // interleave (a node appears just before the first edge that closes on it).
    // svg `id="edgeN"` = the edge's declaration (AGSEQ) index + 1 (g.edges is
    // in declaration order) — decoupled from the interleaved *emit* order.
    val emitted = scala.collection.mutable.Set.empty[String]
    def ensureNode(id: String): Unit =
      nodeIdx.get(id).foreach(i => if !emitted(id) then { emitted += id; emitNode(i) })
    // `agfstout` order: out-edges by HEAD node id (declaration), then AGSEQ —
    // not edge-declaration order (see Output.edgesByK). The `id="edgeN"`
    // stays the AGSEQ index (ix+1); only the emit sequence is head-ordered.
    // One O(E) per-tail grouping instead of an all-edges scan per node.
    val outEdgeIdxByTail: Map[String, Seq[Int]] =
      g.edges.indices.groupBy(ix => g.edges(ix).tail)
    g.nodes.indices.foreach { ti =>
      ensureNode(g.nodes(ti).id)
      outEdgeIdxByTail.getOrElse(g.nodes(ti).id, Seq.empty)
        .sortBy(ix => (nodeIdx.getOrElse(g.edges(ix).head, Int.MaxValue), ix))
        .foreach { ix =>
          ensureNode(g.edges(ix).head)
          emitEdge(ix, ix + 1)
        }
    }
    g.nodes.indices.foreach(i => ensureNode(g.nodes(i).id)) // any isolated nodes

    sb ++= "</g>\n</svg>\n"
    sb.toString

end Svg
