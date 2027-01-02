package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.metrics.FontMetrics
import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlLayout, HtmlParser}
import org.jpablo.graphexplorer.graphviz.model.{RGraph, RNode}
import org.jpablo.graphexplorer.graphviz.units.Length
import org.jpablo.graphexplorer.graphviz.units.Length.{In, Pt}

/** Pure-Scala port of Graphviz `poly_init` node sizing (lib/common/shapes.c,
  * gv 13.0.1) for the poly shapes the corpus needs: ellipse, circle, box and
  * synonyms, square, plaintext/none, plain.
  *
  * Records / Mrecords / HTML-table labels return `None` — their recursive
  * field layout is M6. The result is the node bounding box in **inches**, the
  * same quantity Graphviz echoes as `width`/`height` in `dot` output, so it is
  * diffed directly against the oracle golden.
  */
object NodeSize:

  // ── per-graph geometry cache ──────────────────────────────────────────────
  // gv computes ND_lw/ND_rw/ND_ht (and the parsed label) ONCE per node in
  // common_init_node and stores them on the node struct; the port substituted
  // recomputation for those fields — a typical node was re-measured 8-12×
  // per render (Coord/XCoord/Spline/Output/Svg all re-derive sizes). These
  // GraphMemo-backed tables restore the C's compute-once shape. The inner
  // update is `synchronized` only to guard the mutable map under sbt's
  // concurrent suites (a no-op on Scala.js); the compute is pure, so a
  // racing double-compute is harmless.
  private val sizeMemo   = GraphMemo[scala.collection.mutable.HashMap[String, Option[Size]]]()
  private val recordMemo = GraphMemo[scala.collection.mutable.HashMap[String, Option[RecordLabel.Field]]]()
  private val polyMemo   = GraphMemo[scala.collection.mutable.HashMap[String, Option[Polygon.Poly]]]()
  private def cached[V](memo: GraphMemo[scala.collection.mutable.HashMap[String, V]], g: RGraph, id: String)(
      compute: => V): V =
    val m = memo(g)(scala.collection.mutable.HashMap.empty)
    m.synchronized(m.getOrElseUpdate(id, compute))

  private val PointsPerInch = 72.0
  private val Gap           = 4.0          // const.h GAP
  private val XPad          = 4 * Gap      // macros.h XPAD: d.x += 4*GAP
  private val YPad          = 2 * Gap      // macros.h YPAD: d.y += 2*GAP
  private val LineSpacing   = 1.20         // const.h LINESPACING
  private val Sqrt2         = 1.41421356237309504880 // arith.h SQRT2
  private val DefFontSize   = 14.0         // const.h DEFAULT_FONTSIZE
  private val DefFontName   = "Times-Roman"
  private val DefWidthIn    = 0.75         // node `width` default
  private val DefHeightIn   = 0.5          // node `height` default

  final case class Size(width: In, height: In) derives CanEqual

  /** Convenience accessors so call sites don't repeat the `× 72` (full pt)
    * or `× 36` (half-pt) conversion that drives the `dot` layout pipeline —
    * the `Pt` return preserves type safety down to the very last `.value`
    * at the Double boundary (e.g. JSON output, ellipse rx/ry attributes). */
  extension (s: Size)
    def widthPt: Pt      = s.width.toPt
    def heightPt: Pt     = s.height.toPt
    def halfWidthPt: Pt  = s.width.toPt / 2.0
    def halfHeightPt: Pt = s.height.toPt / 2.0

  private final case class ShapeKind(
      box:         Boolean, // sides==4, axis-aligned → exact fit (no ellipse pad)
      regular:     Boolean, // equalise final w/h
      plain:       Boolean, // shape=plain: zero min size, no padding
      supported:   Boolean,
      peripheries: Int = 1  // concentric outlines (doublecircle=2); each adds GAP
  )

  private def shapeOf(name: ShapeName): ShapeKind = name match
    case "ellipse" | "oval"            => ShapeKind(false, false, false, true)
    case "circle"                      => ShapeKind(false, true, false, true)
    case "doublecircle"                => ShapeKind(false, true, false, true, peripheries = 2)
    case "box" | "rect" | "rectangle"  => ShapeKind(true, false, false, true)
    case "square"                      => ShapeKind(true, true, false, true)
    case "plaintext" | "none"          => ShapeKind(true, false, false, true)
    case "plain"                       => ShapeKind(true, false, true, true)
    case "point"                       => ShapeKind(false, true, false, true)
    // special-corner shapes (note/tab/folder/box3d/component + SBOL bio) and
    // underline all size as a plain sides=4 box (poly_init isBox); only their
    // drawn outline differs (RoundCorners at render time).
    case n if RoundCorners.codeOf.contains(n) || n == "underline"
                                       => ShapeKind(true, false, false, true)
    // M-variants: Msquare = regular box, Mcircle = regular circle (Mdiamond is
    // a diamond, routed via Polygon.descOf). Diagonals are a render-only add-on.
    case "Msquare"                     => ShapeKind(true, true, false, true)
    case "Mcircle"                     => ShapeKind(false, true, false, true)
    case _                             => ShapeKind(true, false, false, false)

  /** `point_init` (shapes.c): shorthand for circle/style=filled/label="". The
    * diameter (inches) = `min(late_double(width, ∞, MIN_NODEWIDTH),
    * late_double(height, ∞, MIN_NODEHEIGHT))`, defaulting to DEF_POINT=0.05
    * when neither is set, else clamped to ≥ MIN_POINT (0.0003) if positive. */
  private def pointDiamIn(n: RNode): Double =
    def ld(key: String, minv: Double): Double =
      n.attrs.get(key).flatMap(_.toDoubleOption) match
        case Some(v) => math.max(minv, v)
        case None    => Double.MaxValue
    val w = ld("width", 0.01)   // MIN_NODEWIDTH
    val h = ld("height", 0.02)  // MIN_NODEHEIGHT
    val m = math.min(w, h)
    if w == Double.MaxValue && h == Double.MaxValue then 0.05 // DEF_POINT
    else if m > 0.0 then math.max(m, 0.0003) else m // MIN_POINT

  /** `point_init` vertices: the radius (points) of each drawn periphery,
    * innermost first. The first radius is half the diameter. Each next
    * periphery adds GAP. A point with `peripheries=0` gets one radius:
    * point_gencode then draws one ring. */
  def pointRadii(n: RNode): Vector[Double] =
    val peris = peripheriesOf(n)
    var p     = pointDiamIn(n) * PointsPerInch / 2.0
    val b     = Vector.newBuilder[Double]
    b += p
    var j = 1
    while j < peris do
      p += Gap; b += p; j += 1
    b.result()

  /** point_inside (shapes.c:3216): the test of a point (px, py) against the
    * outermost circle of point_init. With one periphery or more, this circle is
    * half of `penwidth` larger than the periphery. With `peripheries=0` it is the
    * drawn ring (587). The test does not read ND_rw (581). */
  def pointInside(n: RNode): (Double, Double) => Boolean =
    val ring   = pointRadii(n).last
    val radius = if peripheriesOf(n) >= 1 then ring + Polygon.attrPenwidth(n.attrs) / 2.0 else ring
    (px, py) => math.abs(px) <= radius && math.abs(py) <= radius && math.hypot(px, py) <= radius

  /** `point_init`: the final diameter (inches) = PS2INCH(2·P.x) of the
    * outermost periphery. */
  private def pointSizeIn(n: RNode): Double = 2.0 * pointRadii(n).last / PointsPerInch

  /** Number of concentric peripheries actually drawn — shape default, overridden
    * by an explicit `peripheries` attr (late_int, ≥ 0). Consumed by both the
    * size (each extra periphery adds GAP to the radius) and the svg draw. */
  def peripheriesOf(n: RNode): Int =
    val name = ShapeName.of(n)
    val base = Polygon.descOf(name).orElse(Polygon.boxDescOf(name)).map(_.peripheries)
      .getOrElse(shapeOf(name).peripheries)
    n.attrs.get("peripheries").flatMap(_.toIntOption).filter(_ >= 0).getOrElse(base)

  /** Effective polygon descriptor for a node: the builtin base
    * ([[Polygon.descOf]]) overlaid with the attributes `poly_init` reads —
    * `peripheries` and `orientation` for every polygon, and `sides`/`skew`/
    * `distortion` for the generic `polygon` shape (base `sides==0`). `regular`
    * OR-s in the `regular` attr. Mirrors `late_int`/`late_double` clamping. */
  def polyDescOf(n: RNode): Option[Polygon.Desc] =
    val name = ShapeName.of(n)
    Polygon.descOf(name).orElse(Polygon.boxDescOf(name)).map { base =>
      def ld(key: String, dflt: Double, lo: Double): Double =
        n.attrs.get(key).flatMap(_.toDoubleOption).map(math.max(lo, _)).getOrElse(dflt)
      def li(key: String, dflt: Int, lo: Int): Int =
        n.attrs.get(key).flatMap(_.toIntOption).map(math.max(lo, _)).getOrElse(dflt)
      val peripheries = li("peripheries", base.peripheries, 0)
      val orientation = base.orientation + ld("orientation", 0.0, -360.0)
      val regular     = base.regular || mapBool(n.attrs.get("regular"))
      if base.sides == 0 then
        base.copy(sides = li("sides", 4, 0), peripheries = peripheries, orientation = orientation,
                  distortion = ld("distortion", 0.0, -100.0), skew = ld("skew", 0.0, -100.0),
                  regular = regular)
      else base.copy(peripheries = peripheries, orientation = orientation, regular = regular)
    }

  /** The context of a label: the text for `\N` and `\G`
    * (strdup_and_subst_obj0, labels.c) and the charset (findCharset). The
    * port does not use the charset for an HTML-like label.
    * @param node      the name of the node for `\N`. None for the label of
    *                  an edge or a graph: then gv keeps `\N`. In a plain
    *                  label, make_simple_label then shows `N`.
    * @param graphName the text for `\G`: the name of the root graph, or of
    *                  the cluster for a cluster label.
    * @param latin1    true for `charset=latin1`: then make_label calls
    *                  latin1ToUTF8, else htmlEntityUTF8. */
  final case class LabelCtx(node: Option[String], graphName: String, latin1: Boolean)
  object LabelCtx:
    /** No graph: no names, charset UTF-8. */
    val Plain: LabelCtx = LabelCtx(None, "", latin1 = false)
    def of(g: RGraph, node: Option[String] = None): LabelCtx =
      LabelCtx(node, g.name.getOrElse(""), org.jpablo.graphexplorer.graphviz.html.Entities.isLatin1(g.rootAttrs.get("charset")))

  /** strdup_and_subst_obj0 (labels.c): `\N` and `\G` become their names.
    * With `escBackslash`, `\\` becomes `\`. Each other escape stays, with its
    * backslash. The port does not expand `\E`, `\T`, `\H` and `\L`: they
    * stay too. In a plain label, make_simple_label then shows `E`, `T`, `H`
    * and `L`. */
  private def substObj0(raw: String, ctx: LabelCtx, escBackslash: Boolean): String =
    if raw.indexOf('\\') < 0 then return raw
    val sb = new StringBuilder
    var i  = 0
    while i < raw.length do
      val c = raw.charAt(i)
      if c == '\\' && i + 1 < raw.length then
        raw.charAt(i + 1) match
          case 'N' if ctx.node.isDefined => sb.append(ctx.node.get)
          case 'G'                       => sb.append(ctx.graphName)
          case '\\' if escBackslash      => sb.append('\\')
          case other                     => sb.append('\\').append(other)
        i += 2
      else
        sb.append(c); i += 1
    sb.toString

  /** The text of a plain label after make_label (labels.c), before
    * make_simple_label splits it into lines: first strdup_and_subst_obj0,
    * then htmlEntityUTF8 (or latin1ToUTF8 for `charset=latin1`). Thus an
    * entity can make a line break (`&#92;n`), and `\N` gives a name with
    * its entities decoded. gv keeps this text in `lp->text`. The default
    * tooltip of an object is this text, with its `\n` escapes. The json
    * outputs write the RAW attribute, not this text. */
  def plainLabelText(raw: String, ctx: LabelCtx): String =
    import org.jpablo.graphexplorer.graphviz.html.Entities
    val t = substObj0(raw, ctx, escBackslash = false)
    if ctx.latin1 then Entities.latin1ToUTF8(t) else Entities.htmlEntityUTF8(t)

  /** The parsed content of an HTML-like label (make_html_label), or None when
    * the markup does not parse. size_html_txt (htmltable.c) sends the text of
    * each run through strdup_and_subst_obj (`escBackslash = 1`), after the
    * parse. Thus a name with `<` or `&` is literal text, and an entity can
    * make an escape (`&#92;N`). The port does not expand `\E`, `\T`, `\H` and
    * `\L`: they stay, with the backslash.
    *
    * The layout and the output read each HTML-like label only with this
    * function. Thus the size, the ports and the drawing of a label use the
    * same text. The json outputs write the RAW attribute, not this text. */
  def htmlLabel(raw: String, ctx: LabelCtx): Option[HtmlLabel] =
    HtmlParser.parse(raw).map(_.mapText(substObj0(_, ctx, escBackslash = true)))

  /** The lines of a plain label, without the justification. */
  private def labelLines(raw: String, ctx: LabelCtx): List[String] =
    labelLinesJust(raw, ctx).map(_._1)

  /** The lines of a plain label and the **justification** of each line
    * (make_label, then make_simple_label, labels.c). `\n` (or a newline
    * character) ⇒ `'n'` (centre), `\l` ⇒ `'l'` (left), `\r` ⇒ `'r'`
    * (right). Each other escape `\c` gives `c`, thus `\\` gives `\`. The
    * final line (terminated by end-of-string, not an escape) is centre. This
    * is what `emit_label`/`svg_textspan` need to stack + anchor plain labels.
    * Each plain label kind (node, record field, edge, xlabel, end label,
    * cluster, root graph) comes here. */
  def labelLinesJust(raw: String, ctx: LabelCtx): List[(String, Char)] =
    val text  = plainLabelText(raw, ctx)
    val lines = scala.collection.mutable.ListBuffer.empty[(String, Char)]
    val cur   = new StringBuilder
    var i     = 0
    while i < text.length do
      val c = text.charAt(i)
      if c == '\\' then
        // a lone `\` at the end gives nothing (make_simple_label copies the NUL)
        if i + 1 < text.length then
          text.charAt(i + 1) match
            case j @ ('n' | 'l' | 'r') => lines += ((cur.toString, j)); cur.clear()
            case other                 => cur.append(other)
        i += 2
      else if c == '\n' then
        // a newline character ends the line, centred
        lines += ((cur.toString, 'n')); cur.clear(); i += 1
      else
        cur.append(c); i += 1
    // a TRAILING escape produces NOTHING: `"x\n"` sizes and draws exactly
    // like `"x"` (gv's span builder emits no span after the final escape;
    // verified empirically against viz-js). Interior empties still count.
    if cur.nonEmpty || lines.isEmpty then lines += ((cur.toString, 'n'))
    lines.toList

  /** Per-line height in points (`make_label` `dimen.y` term): a non-empty
    * line is `fontSize*LINESPACING`, an empty one `(int)(fontSize*LINESPACING)`. */
  def lineHeightPt(line: String, fontSizePt: Double): Double =
    if line.isEmpty then (fontSizePt * LineSpacing).toInt.toDouble else fontSizePt * LineSpacing

  /** Widest rendered line width in points (`lp->space.x` for a plain label) —
    * drives `\l`/`\r` justification x-offset. */
  def labelBoxWidthPt(raw: String, fontSizePt: Double, fontName: String, ctx: LabelCtx): Double =
    labelLinesJust(raw, ctx).map { case (l, _) =>
      if l.isEmpty then 0.0 else fontSizePt * FontMetrics.estimateTextWidth1pt(fontName, l, false, false)
    }.maxOption.getOrElse(0.0)

  private def dbl(n: RNode, key: String, default: Double): Double =
    n.attrs.get(key).flatMap(_.toDoubleOption).getOrElse(default)

  /** Graphviz `mapbool`: true/yes/1(+) ⇒ true; false/no/0/absent ⇒ false. */
  private[graphviz] def mapBool(v: Option[String]): Boolean = v match
    case Some(s) =>
      s.toLowerCase match
        case "true" | "yes" => true
        case "false" | "no" => false
        case other          => other.toIntOption.exists(_ > 0)
    case None => false

  /** Label box height in **points** = Σ per-line height (`make_label`
    * `dimen.y`): `fontSizePt*LINESPACING` for a non-empty line,
    * `(int)(fontSizePt*LINESPACING)` for an empty one. Used to size edge
    * `label_vnode`s and the graph-label space. An HTML label is treated as
    * one line here (its table layout/width is a separate M6 deferral —
    * irrelevant to the rank-axis height, which is single-line). */
  def labelHeightPt(raw: String, fontSizePt: Double, ctx: LabelCtx): Double =
    labelLines(raw, ctx).map { l =>
      if l.isEmpty then (fontSizePt * LineSpacing).toInt.toDouble
      else fontSizePt * LineSpacing
    }.sum

  /** Label box **width** in points = widest line (`estimate_textspan_size`).
    * Drives the graph-label `lwidth` + the label-driven bbox widening. */
  def labelWidthPt(raw: String, fontSizePt: Double, fontName: String, ctx: LabelCtx): Double =
    labelLines(raw, ctx).map { l =>
      if l.isEmpty then 0.0 else fontSizePt * FontMetrics.estimateTextWidth1pt(fontName, l, false, false)
    }.maxOption.getOrElse(0.0)

  /** Label box (width, height) in points of a graph or cluster label
    * (`make_label` `dimen`, before PAD). An HTML-like label (`html` = true)
    * gets the size of its parsed content (`make_html_label`), as a node label
    * does. A markup that does not parse falls back to the plain-text size,
    * because Graphviz then also uses the raw string as a plain label. */
  def graphLabelDimPt(raw: String, html: Boolean, fontSizePt: Double, fontName: String,
                      ctx: LabelCtx, imgs: org.jpablo.graphexplorer.graphviz.html.ImageDim.Table)
      : (Double, Double) =
    def plain = (labelWidthPt(raw, fontSizePt, fontName, ctx),
                 labelHeightPt(raw, fontSizePt, ctx))
    if html then htmlLabel(raw, ctx).map(HtmlLayout.size(_, fontSizePt, fontName, imgs)).getOrElse(plain)
    else plain

  /** @return the node bounding box in inches, or `None` for shapes not yet
    *         ported (record/Mrecord/unknown).
    */
  /** Margin attr `"mx[,my]"` (inches) → points, else None ⇒ record PAD. */
  private def marginPt(n: RNode): Option[(Double, Double)] =
    n.attrs.get("margin").flatMap { s =>
      s.split(",").map(_.trim).flatMap(_.toDoubleOption) match
        case Array(mx, my) => Some((mx * PointsPerInch, my * PointsPerInch))
        case Array(mx)     => Some((mx * PointsPerInch, mx * PointsPerInch))
        case _             => None
    }

  /** Full record/Mrecord layout (boxes node-local, centre origin, y-up).
    * topLR = `!GD_realflip` (TB ⇒ horizontal top level). */
  def recordLayout(n: RNode, g: RGraph): Option[RecordLabel.Field] =
    cached(recordMemo, g, n.id)(recordLayoutImpl(n, g))
  private def recordLayoutImpl(n: RNode, g: RGraph): Option[RecordLabel.Field] =
    if !ShapeName.isRecord(n) then return None
    val fixed = n.attrs.getOrElse("fixedsize", "false").toLowerCase match
      case "true" | "shape" => true
      case _                => false
    val (_, _, root) = RecordLabel.layout(
      n.attrs.getOrElse("label", "\\N"), !Rank.flip(g),
      dbl(n, "fontsize", DefFontSize), n.attrs.getOrElse("fontname", DefFontName),
      dbl(n, "width", DefWidthIn), dbl(n, "height", DefHeightIn), fixed, marginPt(n),
      html = n.attrs.isHtml("label"), imgs = g.images,
      ctx = LabelCtx.of(g, Some(n.id))
    )
    Some(root)

  /** Shared `poly_init` front-end: label box (points) after PAD/margin, the
    * min node size, and whether the label is vertically centred. Identical for
    * ellipse/box/polygon — only the downstream inflation differs. */
  private final case class Metrics(dimenX: Double, dimenY: Double, minW: Double, minH: Double, valignCentered: Boolean)

  private def polyMetrics(n: RNode, g: RGraph, shape: ShapeKind): Metrics =
    val fontSize = dbl(n, "fontsize", DefFontSize)
    val fontName = n.attrs.getOrElse("fontname", DefFontName)

    val rawLabel = n.attrs.getOrElse("label", "\\N")
    // label="" ⇒ NO label box at all (dimen 0,0 — an empty-label plain node
    // is a genuine 0×0 point in gv); a non-empty label's EMPTY LINES still
    // count (int)(fontsize·LINESPACING) each.
    val lines    = if rawLabel.isEmpty then Nil else labelLines(rawLabel, LabelCtx.of(g, Some(n.id)))

    // estimate_textspan_size: width = fontsize * width@1pt; height per line =
    // fontsize*LINESPACING (non-empty) or (int)(fontsize*LINESPACING) (empty).
    // A plain label has no <b>/<i> flags, so it uses the regular widths. The
    // font name (for example `Times-Bold`) does not select the bold widths.
    val lineW = lines.map(l =>
      if l.isEmpty then 0.0 else fontSize * FontMetrics.estimateTextWidth1pt(fontName, l, false, false)
    )
    val lineH = lines.map(l =>
      if l.isEmpty then (fontSize * LineSpacing).toInt.toDouble else fontSize * LineSpacing
    )
    var dimenX = lineW.maxOption.getOrElse(0.0)
    var dimenY = lineH.sum

    // HTML-like label: `make_html_label` sizes the parsed content box, which
    // then feeds the SAME poly_init PAD + fit — so a plain-text HTML label
    // sizes byte-identically to the equivalent quoted label. A markup that
    // fails to parse falls back to the raw string (gv reverts to simple label).
    if n.attrs.isHtml("label") then
      htmlLabel(rawLabel, LabelCtx.of(g, Some(n.id))).foreach { lbl =>
        val (w, h) = HtmlLayout.size(lbl, fontSize, fontName, g.images)
        dimenX = w; dimenY = h
      }

    // padding (only when there is a label, and not shape=plain)
    if (dimenX > 0 || dimenY > 0) && !shape.plain then
      n.attrs.get("margin") match
        case Some(mm) =>
          val parts = mm.split(",").toList.flatMap(_.trim.toDoubleOption)
          parts match
            case mx :: my :: _ =>
              dimenX += 2 * PointsPerInch * math.max(mx, 0)
              dimenY += 2 * PointsPerInch * math.max(my, 0)
            case mx :: Nil =>
              dimenX += 2 * PointsPerInch * math.max(mx, 0)
              dimenY += 2 * PointsPerInch * math.max(mx, 0)
            case Nil =>
              dimenX += XPad; dimenY += YPad
        case None =>
          dimenX += XPad; dimenY += YPad

    // node `image=`: the bb grows to hold the image — `bb = max(labelbox,
    // drawnimage + 2)` (shapes.c poly_init, `imagesize += 2` fixed padding).
    // Applies before the shape fit, so an ellipse then inflates this bb by
    // SQRT2 to *contain* the image. Drawn size = (int)(natural × 72/96), as the
    // cell path. The image is placed later by `Svg` (gvrender_usershape).
    n.attrs.get("image").filter(_.nonEmpty).flatMap(g.images.get).foreach { dim =>
      val (dw, dh) = dim.drawn
      dimenX = math.max(dimenX, dw + 2.0)
      dimenY = math.max(dimenY, dh + 2.0)
    }

    val wAttr = dbl(n, "width", DefWidthIn)
    val hAttr = dbl(n, "height", DefHeightIn)
    var minW  = PointsPerInch * (if shape.plain then 0.0 else wAttr)
    var minH  = PointsPerInch * (if shape.plain then 0.0 else hAttr)
    if shape.regular && !shape.plain then
      // regular (poly_init:1963 + userSize): if the user set width and/or
      // height, the square = their MAX (absent attr counts 0; a present one
      // clamps to MIN_NODEWIDTH/HEIGHT); else min of the defaults.
      val uw  = n.attrs.get("width").flatMap(_.toDoubleOption).map(math.max(_, 0.01)).getOrElse(0.0)
      val uh  = n.attrs.get("height").flatMap(_.toDoubleOption).map(math.max(_, 0.02)).getOrElse(0.0)
      val usz = math.max(uw, uh)
      val s   = PointsPerInch * (if usz > 0.0 then usz else math.min(wAttr, hAttr))
      minW = s; minH = s

    val valignCentered = !n.attrs.get("labelloc").map(_.charAt(0)).exists(c => c == 't' || c == 'b')
    Metrics(dimenX, dimenY, minW, minH, valignCentered)

  /** `IS_PLAIN`: shape=plain has no padding and a zero minimum size. */
  private def isPlainShape(n: RNode): Boolean =
    ShapeName.of(n) == "plain"

  /** `fixedsize=true|shape` (poly_init: bb replaced by user width/height). */
  private def fixedSizeOf(n: RNode): Boolean =
    n.attrs.getOrElse("fixedsize", "false").toLowerCase match
      case "true" | "shape" => true
      case _                => false

  /** Convex builtin polygon geometry (final bb + centred y-up vertices), or
    * `None` for non-polygon shapes. Shares [[polyMetrics]] with [[nodeSize]] so
    * the size the layout uses and the vertices `Svg` draws stay consistent. */
  def polygon(n: RNode, g: RGraph): Option[Polygon.Poly] =
    cached(polyMemo, g, n.id)(polygonImpl(n, g))
  private def polygonImpl(n: RNode, g: RGraph): Option[Polygon.Poly] =
    polyDescOf(n).map { desc =>
      // poly_init:1951 — the `regular` ATTR ORs into the shape's flag.
      val reg   = desc.regular || mapBool(n.attrs.get("regular"))
      val shape = ShapeKind(box = false, regular = reg, plain = isPlainShape(n), supported = true)
      val m     = polyMetrics(n, g, shape)
      Polygon.init(m.dimenX, m.dimenY, m.minW, m.minH, m.valignCentered, reg, desc,
        fixed = fixedSizeOf(n), penwidth = Polygon.attrPenwidth(n.attrs))
    }

  /** `ND_label(n)->space.y` (poly_init:2146): the vertical space available
    * to the label = PADDED label dimen + the growth from the minimum
    * label-holding box to the final (pre-periphery) box (+ image spare).
    * Drives labelloc=t/b emission (emit_label valign 't'/'b' read space.y).
    * A polygon shape (the box family included) reads it from
    * [[Polygon.Poly]]; the other shapes use the box/ellipse fit. */
  def labelSpaceY(n: RNode, g: RGraph): Double =
    polygon(n, g) match
      case Some(p) =>
        // poly_init: space.y = dimen.y + (bb.y - min_bb.y), for every
        // polygon shape (triangle, hexagon, cylinder, the box family, …).
        val shape = ShapeKind(box = false, regular = false, plain = isPlainShape(n), supported = true)
        return polyMetrics(n, g, shape).dimenY + math.max(p.fitBbY - p.minBbY, 0.0)
      case None => ()
    val shapeName = ShapeName.of(n)
    val regAttr   = mapBool(n.attrs.get("regular"))
    val shape0    = shapeOf(shapeName)
    val shape     = if regAttr && !shape0.regular then shape0.copy(regular = true) else shape0
    val m         = polyMetrics(n, g, shape)
    if !shape.supported then return m.dimenY
    var bbX = m.dimenX
    var bbY = m.dimenY
    if !shape.box then
      val temp = bbY * Sqrt2
      if m.minH > temp && m.valignCentered then
        bbX *= math.sqrt(1.0 / (1.0 - sqr(bbY / m.minH)))
      else
        bbX *= Sqrt2
        bbY = temp
    val minBbY = bbY
    val finalY = n.attrs.getOrElse("fixedsize", "false").toLowerCase match
      case "shape" | "true" => m.minH
      case _                => math.max(m.minH, bbY)
    m.dimenY + math.max(finalY - minBbY, 0.0)

  def nodeSize(n: RNode, g: RGraph): Option[Size] =
    cached(sizeMemo, g, n.id)(nodeSizeImpl(n, g))
  private def nodeSizeImpl(n: RNode, g: RGraph): Option[Size] =
    val shapeName = ShapeName.of(n)
    if shapeName == "point" then
      val d = pointSizeIn(n) // circle: width == height == diameter, no label pad
      return Some(Size(In(d), In(d)))
    if ShapeName.isRecord(n) then
      val fixed = n.attrs.getOrElse("fixedsize", "false").toLowerCase match
        case "true" | "shape" => true
        case _                => false
      val (w, h, _) = RecordLabel.layout(
        n.attrs.getOrElse("label", "\\N"), !Rank.flip(g),
        dbl(n, "fontsize", DefFontSize), n.attrs.getOrElse("fontname", DefFontName),
        dbl(n, "width", DefWidthIn), dbl(n, "height", DefHeightIn), fixed, marginPt(n),
        html = n.attrs.isHtml("label"), imgs = g.images,
        ctx = LabelCtx.of(g, Some(n.id))
      )
      return Some(Size(w, h))
    // Convex builtin polygons (diamond/triangle/hexagon/…) route through
    // [[Polygon]] for their own inflation + vertex-derived final size; treat
    // them as non-box (rotated/distorted) with an optional `regular` override.
    val polyDesc  = polyDescOf(n)
    // poly_init:1951 — the `regular` ATTR ORs into the shape's flag.
    val regAttr   = mapBool(n.attrs.get("regular"))
    val shape0    =
      if polyDesc.isDefined then
        ShapeKind(box = false, regular = polyDesc.get.regular, plain = isPlainShape(n), supported = true)
      else shapeOf(shapeName)
    val shape     = if regAttr && !shape0.regular then shape0.copy(regular = true) else shape0
    if !shape.supported then return None

    val m = polyMetrics(n, g, shape)

    // Convex builtin polygon: Polygon.init does the SQRT2 + 1/cos(π/sides)
    // inflation and re-derives the final bb from the generated vertices
    // (including any concentric peripheries).
    polyDesc match
      case Some(desc) =>
        val p = Polygon.init(m.dimenX, m.dimenY, m.minW, m.minH, m.valignCentered, shape.regular, desc,
          fixed = fixedSizeOf(n), penwidth = Polygon.attrPenwidth(n.attrs))
        return Some(Size(In(p.bbX / PointsPerInch), In(p.bbY / PointsPerInch)))
      case None => ()

    var bbX = m.dimenX
    var bbY = m.dimenY

    if shape.box then
      () // axis-aligned box: label fit is exact
    else
      // smallest ellipse containing the label box, with the spare-height
      // optimisation Graphviz applies when valign is centred.
      val temp = bbY * Sqrt2
      if m.minH > temp && m.valignCentered then
        bbX *= math.sqrt(1.0 / (1.0 - sqr(bbY / m.minH)))
      else
        bbX *= Sqrt2
        bbY = temp

    n.attrs.getOrElse("fixedsize", "false").toLowerCase match
      case "shape" | "true" =>
        bbX = m.minW; bbY = m.minH
      case _ =>
        bbX = math.max(m.minW, bbX)
        bbY = math.max(m.minH, bbY)

    if shape.regular then
      val s = math.max(bbX, bbY)
      bbX = s; bbY = s

    // Peripheries (ellipse path, e.g. doublecircle): each extra concentric
    // ring adds GAP to the radius ⇒ 2*GAP to each dimension (poly_init ellipse
    // branch grows bb to 2*P where P += GAP per periphery).
    val peris = peripheriesOf(n)
    if peris > 1 then
      val grow = 2.0 * Gap * (peris - 1)
      bbX += grow; bbY += grow

    // NOTE: `nodeSize` is the *true* (rendered) size — the NodeSizeSpec/`dot`
    // oracle contract. Graphviz's `gv_nodesize(n, GD_flip)` w/h swap for
    // LR/RL is a layout-internal ND_lw/rw/ht mutation (restored by
    // `translate_drawing`); it must NOT be applied here. The LR layout-
    // orientation size belongs to a layout-size accessor (RankDir port —
    // tracked, PORT.md §5.2).
    Some(Size(In(bbX / PointsPerInch), In(bbY / PointsPerInch)))

  /** Layout-orientation size — `gv_nodesize(n, GD_flip)` (postproc.c). The
    * TB layout pipeline (Coord/XCoord/Spline) runs on this; for a flipped
    * graph (LR/RL) node w/h are **swapped** (`ND_ht = width`, `ND_lw =
    * ND_rw = height/2`), then `translate_drawing` rotates the result back
    * and `gv_nodesize(n, false)` restores the true size for drawing.
    *
    * `nodeSize` stays the **true** size (the `dot`-oracle contract gated by
    * NodeSizeSpec) — only the layout pipeline uses this swapped view, so
    * TB (`flip=false`) is byte-identical (`layoutSize == nodeSize`). */
  def layoutSize(n: RNode, g: RGraph): Option[Size] =
    nodeSize(n, g).map(s => if Rank.flip(g) then Size(s.height, s.width) else s)

  private inline def sqr(x: Double): Double = x * x

end NodeSize
