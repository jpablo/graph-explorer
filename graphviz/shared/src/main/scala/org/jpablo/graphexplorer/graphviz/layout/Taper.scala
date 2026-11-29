package org.jpablo.graphexplorer.graphviz.layout

/** `style=tapered` (lib/common/taper.c, gv 13.0.1). `taper` changes one
  * bezier into a polygon whose half-width follows a radius function along
  * the curve. emit.c `emit_edge_graphics` fills this polygon in place of
  * the edge path.
  *
  * The code is a 1:1 transcription. It keeps the C defect in `drawbevel`,
  * which uses `x` for the y coordinate of the bevel point.
  */
object Taper:

  /** The sample count for each bezier segment (BEZIERSUBDIVISION). */
  private val BezierSubdivision = 20
  private val CurrentMiterLimit = 10.0

  private def d2r(d: Double): Double = math.Pi * d / 180.0

  /** emit.c `taperfun`: the radius function for the `dir` attribute. A
    * `dir` that is empty or not known gives the default of the graph. */
  def radFunc(dir: Option[String], directed: Boolean): (Double, Double, Double) => Double =
    val forfunc  = (cur: Double, tot: Double, w: Double) => (1 - cur / tot) * w / 2.0
    val revfunc  = (cur: Double, tot: Double, w: Double) => cur / tot * w / 2.0
    val nonefunc = (_: Double, _: Double, w: Double) => w / 2.0
    val bothfunc = (cur: Double, tot: Double, w: Double) =>
      val fr = cur / tot
      if fr <= 0.5 then fr * w else (1 - fr) * w
    dir.filter(_.nonEmpty) match
      case Some("forward") => forfunc
      case Some("back")    => revfunc
      case Some("both")    => bothfunc
      case Some("none")    => nonefunc
      case _               => if directed then forfunc else nonefunc

  /** taper.c `myatan`: atan2 in [0, 2π), and 0 for the zero vector. */
  private def myatan(y: Double, x: Double): Double =
    if x == 0 && y == 0 then 0.0
    else
      val v = math.atan2(y, x)
      if v >= 0 then v else v + 2 * math.Pi

  /** taper.c `mymod`. */
  private def mymod(original: Double, modulus: Double): Double =
    if original < 0 || original >= modulus then
      val v = -math.floor(original / modulus)
      v * modulus + original
    else original

  /** utils.c `Bezier` (de Casteljau), the point only. */
  private def bezierPt(v: Array[(Double, Double)], t: Double): (Double, Double) =
    val tmp = v.clone()
    var i = 1
    while i <= 3 do
      var j = 0
      while j <= 3 - i do
        tmp(j) = ((1.0 - t) * tmp(j)._1 + t * tmp(j + 1)._1,
                  (1.0 - t) * tmp(j)._2 + t * tmp(j + 1)._2)
        j += 1
      i += 1
    tmp(0)

  /** taper.c `taper`: the polygon vertices for the bezier `bez` (gv
    * coordinates, y up) with the start width `initwid`. */
  def taper(bez: IndexedSeq[(Double, Double)], radfunc: (Double, Double, Double) => Double,
            initwid: Double): Vector[(Double, Double)] =
    // pathtolines: sample each bezier segment at BEZIERSUBDIVISION steps.
    val px = scala.collection.mutable.ArrayBuffer.empty[Double]
    val py = scala.collection.mutable.ArrayBuffer.empty[Double]
    val plen = scala.collection.mutable.ArrayBuffer.empty[Double]
    px += bez(0)._1; py += bez(0)._2; plen += 0.0
    var linelen0 = 0.0
    val v = Array.fill(4)((0.0, 0.0))
    v(3) = bez(0)
    var i = 0
    while i + 3 < bez.length do
      v(0) = v(3)
      var j = 1
      while j <= 3 do { v(j) = bez(i + j); j += 1 }
      var p0 = v(0)
      var step = 1
      while step <= BezierSubdivision do
        val p1 = bezierPt(v, step.toDouble / BezierSubdivision)
        val seglen = math.hypot(p0._1 - p1._1, p0._2 - p1._2)
        linelen0 += seglen
        px += p1._1; py += p1._2; plen += linelen0
        p0 = p1
        step += 1
      i += 3

    val pathcount = px.length
    val linelen   = plen(pathcount - 1)
    val dirA   = new Array[Double](pathcount)
    val loutA  = new Array[Double](pathcount)
    val bevelA = new Array[Boolean](pathcount)
    val dir2A  = new Array[Double](pathcount)

    // determine miter and bevel points and directions
    var k = 0
    while k < pathcount do
      val l = if k == 0 then pathcount - 1 else k - 1
      val n = (k + 1) % pathcount
      val x = px(k); val y = py(k)
      val dist = plen(k)
      val ndir = myatan(py(n) - y, px(n) - x)
      val ldir = myatan(py(l) - y, px(l) - x)
      var bevel = false
      var direction = 0.0
      var direction2 = 0.0
      var lineout = 0.0
      val linerad = radfunc(dist, linelen, initwid)
      if k == 0 || k == pathcount - 1 then
        lineout = linerad
        direction = if k == 0 then ndir + d2r(90) else ldir - d2r(90)
        direction2 = direction
      else
        var theta = ndir - ldir
        if theta < 0 then theta += d2r(360)
        val phi = d2r(90) - theta / 2
        lineout = if math.cos(phi) == 0 then 0.0 else linerad / math.cos(phi)
        direction = ndir + d2r(90) + phi
        if lineout > CurrentMiterLimit * linerad then
          bevel = true
          lineout = linerad
          direction = mymod(ldir - d2r(90), d2r(360))
          direction2 = mymod(ndir + d2r(90), d2r(360))
          if k == pathcount - 1 then bevel = false
        else direction2 = direction
      dirA(k) = direction; loutA(k) = lineout; bevelA(k) = bevel; dir2A(k) = direction2
      k += 1

    val out = Vector.newBuilder[(Double, Double)]
    // drawbevel: the C writes `x + lineout*sin(a2)` for the y coordinate.
    def drawbevel(x: Double, lineout: Double, forward: Boolean, dir: Double, dir2: Double): Unit =
      val a2 = if forward then dir2 else dir
      out += ((x + lineout * math.cos(a2), x + lineout * math.sin(a2)))
    // side 1
    var x = 0.0; var y = 0.0; var direction = 0.0; var lineout = 0.0
    k = 0
    while k < pathcount do
      x = px(k); y = py(k); direction = dirA(k); lineout = loutA(k)
      out += ((x + math.cos(direction) * lineout, y + math.sin(direction) * lineout))
      if bevelA(k) then drawbevel(x, lineout, true, direction, dir2A(k))
      k += 1
    // end circle as needed
    direction += d2r(180)
    out += ((x + math.cos(direction) * lineout, y + math.sin(direction) * lineout))
    // side 2
    k = pathcount - 2
    while k >= 0 do
      val cx = px(k); val cy = py(k)
      val d  = dirA(k) + d2r(180)
      val lo = loutA(k)
      val d2 = dir2A(k) + d2r(180)
      out += ((cx + math.cos(d2) * lo, cy + math.sin(d2) * lo))
      if bevelA(k) then drawbevel(cx, lo, false, d, d2)
      k -= 1
    out.result()

end Taper
