package org.jpablo.graphexplorer.graphviz.output

import org.jpablo.graphexplorer.graphviz.layout.Spline
import scala.annotation.tailrec

/** Multi-colour fills: the colour lists of `style=striped`, `style=wedged`
  * and the gradient fills (`fillcolor="a:b"`, `style=radial`). Also the
  * colour lists with weights of an arrow (`color="a;0.3:b"`).
  *
  * This is a transcription of these Graphviz 13.0.1 functions:
  *   - lib/common/emit.c: getSegLen, parseSegs, wedgedEllipse, stripedBox,
  *     findStopColor, approxLen, splitBSpline, multicolor
  *   - lib/common/ellipse.c: initEllipse, estimateError, genEllipticPath,
  *     ellipticWedge
  *   - lib/common/utils.c: get_gradient_points, late_int
  *
  * All points are in graph coordinates (y goes up). The SVG writer negates y.
  */
object MultiFill:

  type XY = (Double, Double)

  /** colorseg_t (emit.c): a colour of a list and its part of the whole. */
  final case class ColorSeg(color: Option[String], t: Double, hasFraction: Boolean)

  /** The tokens of `s` for the separator ':', as tok/tok_next
    * (util/tokenize.h) give them. The first token can be empty. A run of
    * separators after a token is one separator. A separator at the end gives
    * one last empty token. */
  private[output] def colonTokens(s: String): Vector[String] =
    val b = Vector.newBuilder[String]
    var start = 0
    var end   = s.indexOf(':', start) match { case -1 => s.length; case k => k }
    b += s.substring(start, end)
    var done = false
    while !done do
      if end == s.length then done = true
      else
        start = end
        while start < s.length && s.charAt(start) == ':' do start += 1
        end = s.indexOf(':', start) match { case -1 => s.length; case k => k }
        b += s.substring(start, end)
    b.result()

  /** The value and the length of the longest prefix of `s` that C `strtod`
    * reads (decimal form only). The length is 0 if `strtod` reads nothing. */
  private def strtodPrefix(s: String): (Double, Int) =
    var i = 0
    while i < s.length && " \t\n\r\f\u000b".indexOf(s.charAt(i)) >= 0 do i += 1
    val numStart = i
    if i < s.length && (s.charAt(i) == '+' || s.charAt(i) == '-') then i += 1
    val digStart = i
    while i < s.length && s.charAt(i).isDigit do i += 1
    var nDig = i - digStart
    if i < s.length && s.charAt(i) == '.' then
      i += 1
      val f = i
      while i < s.length && s.charAt(i).isDigit do i += 1
      nDig += i - f
    if nDig == 0 then return (0.0, 0)
    var mantEnd = i
    if i < s.length && (s.charAt(i) == 'e' || s.charAt(i) == 'E') then
      var k = i + 1
      if k < s.length && (s.charAt(k) == '+' || s.charAt(k) == '-') then k += 1
      val e0 = k
      while k < s.length && s.charAt(k).isDigit do k += 1
      if k > e0 then mantEnd = k
    val txt = s.substring(numStart, mantEnd)
    (txt.toDoubleOption.getOrElse(0.0), mantEnd)

  /** getSegLen (emit.c): the colour part of a token and its length. The
    * length is 0 when the token has no ';', and -1 when the text after the
    * ';' is not a non-negative number. */
  private def getSegLen(tok: String): (String, Double) =
    val p = tok.indexOf(';')
    if p < 0 then (tok, 0.0)
    else
      val (v, len) = strtodPrefix(tok.substring(p + 1))
      (tok.substring(0, p), if len > 0 && v >= 0 then v else -1.0)

  private val Eps = 1e-5
  private def aeq0(x: Double): Boolean = x < Eps && x > -Eps

  /** parseSegs (emit.c). The result is `None` for the return values 1 and 2
    * (an illegal length: the caller draws nothing). Else it is the segments
    * and the return value (0, or 3 for a total larger than 1).
    *
    * Graphviz keeps a static `doWarn` flag: only the first bad list of a
    * process gets the return value 3 or 2. The port acts as a new process
    * for each graph, so the flag is always set. */
  def parseSegs(clrs: String): Option[(Vector[ColorSeg], Int)] =
    val segs = scala.collection.mutable.ArrayBuffer.empty[ColorSeg]
    var left = 1.0
    var rval = 0
    val it = colonTokens(clrs).iterator
    var stop = false
    while !stop && it.hasNext do
      val (color, v0) = getSegLen(it.next())
      if v0 < 0 then return None
      var v = v0
      val del = v - left
      if del > 0 then
        if rval != 3 && !aeq0(del) then rval = 3
        v = left
      left -= v
      segs += ColorSeg(Option(color).filter(_.nonEmpty), v, v > 0)
      if aeq0(left) then
        left = 0
        stop = true
    // distribute the remainder into the segments with t == 0; if none, add
    // it to the last segment
    if left > 0 then
      val nseg = segs.count(_.t <= 0)
      if nseg > 0 then
        val delta = left / nseg.toDouble
        for i <- segs.indices if segs(i).t <= 0 do segs(i) = segs(i).copy(t = delta)
      else if segs.nonEmpty then
        segs(segs.length - 1) = segs.last.copy(t = segs.last.t + left)
    // terminate at the last positive segment
    while segs.nonEmpty && !(segs.last.t > 0) do segs.remove(segs.length - 1)
    Some((segs.toVector, rval))

  /** findStopColor (emit.c): the two colours and the fraction of a gradient
    * fill. `None` when the list does not give a gradient. The second colour
    * is `None` when its segment has no colour (the caller uses black). */
  def findStopColor(colorlist: String): Option[(String, Option[String], Double)] =
    parseSegs(colorlist) match
      case Some((segs, 0)) if segs.length >= 2 && segs.head.color.isDefined =>
        val frac =
          if segs(0).hasFraction then segs(0).t
          else if segs(1).hasFraction then 1 - segs(1).t
          else 0.0
        Some((segs(0).color.get, segs(1).color, frac))
      case _ => None

  /** multicolor (shapes.c): the list has a ':'. */
  def multicolor(f: String): Boolean = f.indexOf(':') >= 0

  /** late_int (utils.c) of an attribute value: C `strtol` base 10, the
    * default for an empty or bad value, and the floor `minimum`. */
  def lateInt(v: Option[String], default: Int, minimum: Int): Int =
    v match
      case None => default
      case Some(p) if p.isEmpty => default
      case Some(p) =>
        var i = 0
        while i < p.length && " \t\n\r\f\u000b".indexOf(p.charAt(i)) >= 0 do i += 1
        var neg = false
        if i < p.length && (p.charAt(i) == '+' || p.charAt(i) == '-') then
          neg = p.charAt(i) == '-'; i += 1
        val d0 = i
        var rv = BigInt(0)
        while i < p.length && p.charAt(i).isDigit do
          rv = rv * 10 + (p.charAt(i) - '0'); i += 1
        if i == d0 then default
        else
          val r = if neg then -rv else rv
          if r > Int.MaxValue then default
          else if r < minimum then minimum
          else r.toInt

  /** stripedBox (emit.c): the stripe polygons (colour, 4 points) of a box.
    * `af` holds the 4 corners. With `rotate`, af is the node box of
    * poly_init (TR, TL, BL, BR); without it, af starts at LL and goes
    * counter-clockwise (the cluster box). `None` when parseSegs fails. */
  def stripes(af: IndexedSeq[XY], clrs: String, rotate: Boolean): Option[Vector[(String, Vector[XY])]] =
    parseSegs(clrs).map { (segs, _) =>
      val pts =
        if rotate then Array(af(2), af(3), af(0), af(1))
        else Array(af(0), af(1), af(2), af(3))
      val lastx  = pts(1)._1
      val xdelta = pts(1)._1 - pts(0)._1
      def setX(i: Int, x: Double): Unit = pts(i) = (x, pts(i)._2)
      setX(1, pts(0)._1); setX(2, pts(0)._1)
      val out = Vector.newBuilder[(String, Vector[XY])]
      var i = 0
      var stop = false
      while !stop && i < segs.length do
        val s = segs(i)
        if s.color.isEmpty then stop = true
        else if s.t > 0 then
          val x1 = if i + 1 == segs.length then lastx else pts(0)._1 + xdelta * s.t
          setX(1, x1); setX(2, x1)
          out += ((s.color.get, pts.toVector))
          setX(0, x1); setX(3, x1)
        i += 1
      out.result()
    }

  /** wedgedEllipse (emit.c): the wedge paths (colour, bezier points) of an
    * ellipse with the centre `ctr` and the semi-axes `sx`, `sy`. `None` when
    * parseSegs fails. */
  def wedges(ctr: XY, sx: Double, sy: Double, clrs: String): Option[Vector[(String, Vector[XY])]] =
    parseSegs(clrs).map { (segs, _) =>
      val out = Vector.newBuilder[(String, Vector[XY])]
      var angle0 = 0.0
      var i = 0
      var stop = false
      while !stop && i < segs.length do
        val s = segs(i)
        if s.color.isEmpty then stop = true
        else if s.t > 0 then
          val angle1 =
            if i + 1 == segs.length then 2 * math.Pi
            else angle0 + 2 * math.Pi * s.t
          out += ((s.color.get, ellipticWedge(ctr, sx, sy, angle0, angle1)))
          angle0 = angle1
        i += 1
      out.result()
    }

  // ── the line of an arrow (emit.c) ─────────────────────────────────────────

  /** splitBSpline (emit.c): the two parts of `bz` at the fraction `t` of the
    * length of its control polygon. `bz` has 3n + 1 points, with n >= 1. */
  private def splitBSpline(bz: Vector[Spline.XY], t: Double): (Vector[Spline.XY], Vector[Spline.XY]) =
    val cnt = (bz.length - 1) / 3
    def dist(p: Spline.XY, q: Spline.XY): Double =
      val dx = p.x - q.x; val dy = p.y - q.y
      math.sqrt(dx * dx + dy * dy)
    def approxLen(k: Int): Double =
      dist(bz(k), bz(k + 1)) + dist(bz(k + 1), bz(k + 2)) + dist(bz(k + 2), bz(k + 3))
    // the cubic segment that contains the split, and the parameter in it
    val (i, r) =
      if cnt == 1 then (0, t)
      else
        val lens = Vector.tabulate(cnt)(k => approxLen(3 * k))
        val sums = lens.scanLeft(0.0)(_ + _).tail
        val len  = t * sums.last
        // C has no limit for the index. Here the last segment is the limit.
        val i    = sums.indexWhere(_ >= len) match { case -1 => cnt - 1; case k => k }
        val last = lens(i)
        // C divides by 0 when all the points are equal. Here each value of
        // the parameter gives the same points.
        (i, if last > 0 then (len - (sums(i) - last)) / last else 0.0)
    val (_, l, rt) = Spline.bezier(bz.toArray, 3 * i, r)
    (bz.take(3 * i) ++ l, rt.toVector ++ bz.drop(3 * i + 4))

  /** The loop of multicolor (emit.c) for one bezier of an arrow: the pieces
    * (colour, bezier points) of its line, from the tail to the head. An empty
    * colour stops the line, and a segment with the length 0 gives no piece.
    * `bz` has 3n + 1 points. If n is 0, the result has no pieces. */
  def splitLine(bz: Vector[Spline.XY], segs: Vector[ColorSeg]): Vector[(String, Vector[Spline.XY])] =
    @tailrec
    def loop(rest: Vector[Spline.XY], left0: Double, segs: List[ColorSeg],
             out: Vector[(String, Vector[Spline.XY])]): Vector[(String, Vector[Spline.XY])] =
      segs match
        case ColorSeg(Some(color), t, _) :: more =>
          if aeq0(t) then loop(rest, left0, more, out)
          else
            val left = left0 - t
            if out.nonEmpty && aeq0(left) then out :+ (color, rest)
            else
              val (l, r) = splitBSpline(rest, if out.isEmpty then t else t / (left + t))
              val drawn  = out :+ (color, l)
              if aeq0(left) then drawn else loop(r, left, more, drawn)
        case _ => out
    if bz.length < 4 then Vector.empty else loop(bz, 1.0, segs.toList, Vector.empty)

  // ── ellipse.c ─────────────────────────────────────────────────────────────

  private val TwoPi = 2 * math.Pi

  // coefficients for the error estimate of cubic Bezier curves, 0 < b/a < 1/4
  private val coeffs3Low: Array[Array[Array[Double]]] = Array(
    Array(
      Array(3.85268, -21.229, -0.330434, 0.0127842),
      Array(-1.61486, 0.706564, 0.225945, 0.263682),
      Array(-0.910164, 0.388383, 0.00551445, 0.00671814),
      Array(-0.630184, 0.192402, 0.0098871, 0.0102527)),
    Array(
      Array(-0.162211, 9.94329, 0.13723, 0.0124084),
      Array(-0.253135, 0.00187735, 0.0230286, 0.01264),
      Array(-0.0695069, -0.0437594, 0.0120636, 0.0163087),
      Array(-0.0328856, -0.00926032, -0.00173573, 0.00527385)))

  // coefficients for the error estimate of cubic Bezier curves, 1/4 <= b/a <= 1
  private val coeffs3High: Array[Array[Array[Double]]] = Array(
    Array(
      Array(0.0899116, -19.2349, -4.11711, 0.183362),
      Array(0.138148, -1.45804, 1.32044, 1.38474),
      Array(0.230903, -0.450262, 0.219963, 0.414038),
      Array(0.0590565, -0.101062, 0.0430592, 0.0204699)),
    Array(
      Array(0.0164649, 9.89394, 0.0919496, 0.00760802),
      Array(0.0191603, -0.0322058, 0.0134667, -0.0825018),
      Array(0.0156192, -0.017535, 0.00326508, -0.228157),
      Array(-0.0236752, 0.0405821, -0.0173086, 0.176187)))

  private val safety3: Array[Double] = Array(0.001, 4.98, 0.207, 0.0067)

  private def rationalFunction(x: Double, c: Array[Double]): Double =
    (x * (x * c(0) + c(1)) + c(2)) / (x + c(3))

  /** estimateError (ellipse.c): an upper bound of the error of one cubic
    * Bezier curve for the arc from etaA to etaB. */
  private def estimateError(a: Double, b: Double, etaA: Double, etaB: Double): Double =
    val eta  = 0.5 * (etaA + etaB)
    val x    = b / a
    val dEta = etaB - etaA
    val cos2 = math.cos(2 * eta)
    val cos4 = math.cos(4 * eta)
    val cos6 = math.cos(6 * eta)
    val coeffs = if x < 0.25 then coeffs3Low else coeffs3High
    val c0 = rationalFunction(x, coeffs(0)(0)) +
      cos2 * rationalFunction(x, coeffs(0)(1)) +
      cos4 * rationalFunction(x, coeffs(0)(2)) +
      cos6 * rationalFunction(x, coeffs(0)(3))
    val c1 = rationalFunction(x, coeffs(1)(0)) +
      cos2 * rationalFunction(x, coeffs(1)(1)) +
      cos4 * rationalFunction(x, coeffs(1)(2)) +
      cos6 * rationalFunction(x, coeffs(1)(3))
    rationalFunction(x, safety3) * a * math.exp(c0 + c1 * dEta)

  /** ellipticWedge (ellipse.c): initEllipse + genEllipticPath. The closed
    * bezier path of a wedge: the centre, a line to the arc start, the arc,
    * and a line back to the centre. Each line is a degenerate cubic. */
  def ellipticWedge(ctr: XY, a: Double, b: Double, lambda1: Double, lambda2: Double): Vector[XY] =
    val (cx, cy) = ctr
    // initEllipse
    val eta1 = math.atan2(math.sin(lambda1) / b, math.cos(lambda1) / a)
    var eta2 = math.atan2(math.sin(lambda2) / b, math.cos(lambda2) / a)
    eta2 -= TwoPi * math.floor((eta2 - eta1) / TwoPi)
    if lambda2 - lambda1 > math.Pi && eta2 - eta1 < math.Pi then eta2 += TwoPi
    // genEllipticPath: find the number of Bezier curves. Note that n is
    // doubled one more time after the search ends, as in C.
    val Threshold = 0.00001
    var found = false
    var n = 1
    while !found && n < 1024 do
      val diffEta = (eta2 - eta1) / n
      if diffEta <= 0.5 * math.Pi then
        var etaOne = eta1
        found = true
        var i = 0
        while found && i < n do
          val etaA = etaOne
          etaOne += diffEta
          found = estimateError(a, b, etaA, etaOne) <= Threshold
          i += 1
      n = n << 1
    val dEta = (eta2 - eta1) / n
    var etaB = eta1
    var xB    = cx + a * math.cos(etaB)
    var yB    = cy + b * math.sin(etaB)
    var xBDot = -(a * math.sin(etaB))
    var yBDot = b * math.cos(etaB)
    val path = Vector.newBuilder[XY]
    var cur: XY = (cx, cy)
    path += cur // moveTo
    def lineTo(x: Double, y: Double): Unit =
      path += cur; path += ((x, y)); path += ((x, y)); cur = (x, y)
    lineTo(xB, yB)
    val t     = math.tan(0.5 * dEta)
    val alpha = math.sin(dEta) * (math.sqrt(4 + 3 * t * t) - 1) / 3
    var i = 0
    while i < n do
      val xA = xB; val yA = yB
      val xADot = xBDot; val yADot = yBDot
      etaB += dEta
      val cosEtaB = math.cos(etaB)
      val sinEtaB = math.sin(etaB)
      xB = cx + a * cosEtaB
      yB = cy + b * sinEtaB
      xBDot = -(a * sinEtaB)
      yBDot = b * cosEtaB
      path += ((xA + alpha * xADot, yA + alpha * yADot))
      path += ((xB - alpha * xBDot, yB - alpha * yBDot))
      path += ((xB, yB))
      cur = (xB, yB)
      i += 1
    lineTo(cx, cy) // endPath
    path.result()

  /** get_gradient_points (utils.c) for a linear gradient, without the RHS
    * flag: the two points of the gradient line, in SVG coordinates (y is
    * negated). With 2 points, `a` is the centre and the corner of an
    * ellipse. `angle` is in radians. */
  def linearGradientPoints(a: IndexedSeq[XY], angle: Double): (XY, XY) =
    var (minX, minY, maxX, maxY) = (0.0, 0.0, 0.0, 0.0)
    if a.length == 2 then
      val rx = a(1)._1 - a(0)._1
      val ry = a(1)._2 - a(0)._2
      minX = a(0)._1 - rx; maxX = a(0)._1 + rx
      minY = a(0)._2 - ry; maxY = a(0)._2 + ry
    else
      minX = a(0)._1; maxX = a(0)._1
      minY = a(0)._2; maxY = a(0)._2
      // The MIN and MAX macros of C skip a NaN after the first point, but
      // `math.min` does not. A rounded box with a side of length 0 has a NaN.
      a.foreach { (x, y) =>
        if x < minX then minX = x
        if y < minY then minY = y
        if x > maxX then maxX = x
        if y > maxY then maxY = y
      }
    val centerX = minX + (maxX - minX) / 2
    val centerY = minY + (maxY - minY) / 2
    val halfX = maxX - centerX
    val sina  = math.sin(angle)
    val cosa  = math.cos(angle)
    val g0y = -centerY + (maxY - centerY) * sina
    val g1y = -centerY - (centerY - minY) * sina
    ((centerX - halfX * cosa, g0y), (centerX + halfX * cosa, g1y))

end MultiFill
