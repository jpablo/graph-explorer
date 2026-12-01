package org.jpablo.graphexplorer.viewer.formats.svg

import org.jpablo.graphexplorer.viewer.formats.svg.PathCommand.*

/** Points along an svg path, equally spaced by arc length, from the `d` text alone.
  *
  * The result is close to the points of the browser's `getTotalLength` and `getPointAtLength`, in the same space: the
  * user space of the path. A call of these two DOM methods after a change of the DOM makes the browser compute the
  * style and the layout of the page. This object reads no DOM.
  *
  * Each curve becomes a fine polyline for the length. A sample is then a point ON the curve, at the parameter that the
  * polyline gives for its length.
  *
  * The object knows the commands M, L, H, V, C, S, Q, T and Z, absolute and relative. An arc (A) gives `None`: the
  * caller then asks the browser.
  */
object PathSampling:

  /** The steps of the polyline for each curve segment. */
  private val CurveSteps = 16

  /** A part of the polyline: its length, and the point at a fraction of its length. */
  private final class Piece(val length: Double, val at: Double => (Double, Double))

  /** The result of [[samples]]. */
  enum Result derives CanEqual:
    /** The points, from the start to the end of the path. */
    case Points(points: Vector[(Double, Double)])

    /** The path has no length. */
    case NoLength

    /** The text does not parse, or it has a command that this object does not know. */
    case Unknown

  /** `samples + 1` points along the path `d`, equally spaced by arc length, from the start to the end. */
  def samples(d: String, samples: Int): Result =
    SVGPathParser.parse(d).toOption.flatMap(pieces) match
      case None => Result.Unknown
      case Some(ps) =>
        val total = ps.iterator.map(_.length).sum
        if !(total > 0) || samples < 1 then Result.NoLength
        else Result.Points(resample(ps, total, samples))

  /** The points of [[samples]], or `None` when the path has no length or is [[Result.Unknown]]. */
  def sample(d: String, samples: Int): Option[Vector[(Double, Double)]] =
    this.samples(d, samples) match
      case Result.Points(points) => Some(points)
      case _                     => None

  /** The length of the path `d`, or `None` as for [[sample]]. A path with no length gives `Some(0)`. */
  def length(d: String): Option[Double] =
    SVGPathParser.parse(d).toOption.flatMap(pieces).map(_.iterator.map(_.length).sum)

  /** The points at the lengths `total * k / samples`, for k from 0 to `samples`. */
  private def resample(ps: Vector[Piece], total: Double, samples: Int): Vector[(Double, Double)] =
    val out   = Vector.newBuilder[(Double, Double)]
    var i     = 0
    var start = 0.0 // the length of the path at the start of the piece i
    var k     = 0
    while k <= samples do
      val target = if k == samples then total else total * k / samples
      // The pieces are in order, and the targets grow, so the walk goes forward only.
      while i < ps.length - 1 && start + ps(i).length < target do
        start += ps(i).length
        i += 1
      val p = ps(i)
      val f = if p.length > 0 then ((target - start) / p.length).max(0.0).min(1.0) else 1.0
      out += p.at(f)
      k += 1
    out.result()

  /** The pieces of the path, in order. A move adds no piece: the browser does not count the jump in the length. */
  private def pieces(commands: List[PathCommand]): Option[Vector[Piece]] =
    val out = Vector.newBuilder[Piece]
    // The current point, the start of the subpath, and the last control point of a curve (for S and T).
    var cx, cy     = 0.0
    var sx, sy     = 0.0
    var lastCubic  = Option.empty[(Double, Double)]
    var lastQuad   = Option.empty[(Double, Double)]
    var known      = true

    def line(x: Double, y: Double): Unit =
      val (x0, y0) = (cx, cy)
      val len      = math.hypot(x - x0, y - y0)
      out += Piece(len, f => (x0 + (x - x0) * f, y0 + (y - y0) * f))
      cx = x
      cy = y

    def cubic(x1: Double, y1: Double, x2: Double, y2: Double, x: Double, y: Double): Unit =
      val (x0, y0) = (cx, cy)
      def at(t: Double): (Double, Double) =
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        val e = t * t * t
        (a * x0 + b * x1 + c * x2 + e * x, a * y0 + b * y1 + c * y2 + e * y)
      curve(at)
      lastCubic = Some((x2, y2))
      cx = x
      cy = y

    def quad(x1: Double, y1: Double, x: Double, y: Double): Unit =
      val (x0, y0) = (cx, cy)
      def at(t: Double): (Double, Double) =
        val u = 1 - t
        (u * u * x0 + 2 * u * t * x1 + t * t * x, u * u * y0 + 2 * u * t * y1 + t * t * y)
      curve(at)
      lastQuad = Some((x1, y1))
      cx = x
      cy = y

    /** The polyline of a curve: one piece for each step. A point of a piece is a point of the curve. */
    def curve(at: Double => (Double, Double)): Unit =
      var prev = at(0.0)
      var s    = 1
      while s <= CurveSteps do
        val t0  = (s - 1).toDouble / CurveSteps
        val t1  = s.toDouble / CurveSteps
        val end = at(t1)
        val len = math.hypot(end._1 - prev._1, end._2 - prev._2)
        out += Piece(len, f => at(t0 + (t1 - t0) * f))
        prev = end
        s += 1

    /** The reflection of the control point `c` about the current point, or the current point with no `c`. */
    def reflected(c: Option[(Double, Double)]): (Double, Double) =
      c.fold((cx, cy))((x, y) => (2 * cx - x, 2 * cy - y))

    commands.foreach: command =>
      // S and T use the control point of the command just before. Any other command forgets it.
      val keepCubic = lastCubic
      val keepQuad  = lastQuad
      lastCubic = None
      lastQuad = None
      def ox(abs: Boolean) = if abs then 0.0 else cx
      def oy(abs: Boolean) = if abs then 0.0 else cy
      command match
        case MoveTo(abs, first :: rest) =>
          cx = first.x + ox(abs)
          cy = first.y + oy(abs)
          sx = cx
          sy = cy
          // The other pairs of a move are lines.
          rest.foreach(p => line(p.x + ox(abs), p.y + oy(abs)))
        case MoveTo(_, Nil) => known = false
        case ClosePath() =>
          line(sx, sy)
        case LineTo(abs, points) =>
          points.foreach(p => line(p.x + ox(abs), p.y + oy(abs)))
        case HorizontalLineTo(abs, values) =>
          values.foreach(v => line(v + ox(abs), cy))
        case VerticalLineTo(abs, values) =>
          values.foreach(v => line(cx, v + oy(abs)))
        case CurveTo(abs, points) =>
          points.foreach: (p1, p2, p) =>
            val (dx, dy) = (ox(abs), oy(abs))
            cubic(p1.x + dx, p1.y + dy, p2.x + dx, p2.y + dy, p.x + dx, p.y + dy)
        case SmoothCurveTo(abs, points) =>
          var prev = keepCubic
          points.foreach: (p2, p) =>
            val (dx, dy)   = (ox(abs), oy(abs))
            val (x1, y1)   = reflected(prev)
            cubic(x1, y1, p2.x + dx, p2.y + dy, p.x + dx, p.y + dy)
            prev = lastCubic
        case QuadraticBezierCurveTo(abs, points) =>
          points.foreach: (p1, p) =>
            val (dx, dy) = (ox(abs), oy(abs))
            quad(p1.x + dx, p1.y + dy, p.x + dx, p.y + dy)
        case SmoothQuadraticBezierCurveTo(abs, points) =>
          var prev = keepQuad
          points.foreach: p =>
            val (dx, dy) = (ox(abs), oy(abs))
            val (x1, y1) = reflected(prev)
            quad(x1, y1, p.x + dx, p.y + dy)
            prev = lastQuad
        case EllipticalArc(_, _) => known = false
    Option.when(known)(out.result())
