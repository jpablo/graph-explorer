package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{REdge, RGraph}
import Spline.{ESpline, XY}

/** `compound=true` with `lhead` / `ltail` (lib/dotgen/compound.c, gv
  * 13.0.1). dot_layout runs `dot_compoundEdges` after dot_splines. It clips
  * each edge spline at the box of its head cluster and its tail cluster, and
  * moves the arrows to the clip points.
  *
  * All the coordinates are canonical: the frame of the spline router, before
  * the rankdir rotation. The graph bb does not change, because
  * clip_and_install grows it with the spline before this clip.
  */
object Compound:

  private final case class BB(llx: Double, lly: Double, urx: Double, ury: Double)

  /** dot_compoundEdges: the splines after the cluster clip. */
  def apply(g: RGraph, spl: Map[Int, ESpline]): Map[Int, ESpline] =
    if !NodeSize.mapBool(g.rootAttrs.get("compound")) then return spl
    val cls = Cluster.clusters(g)
    if cls.isEmpty then return spl
    val bbs = Cluster.bbs(g)
    // mkClustMap/fillMap: the first cluster with a name wins.
    val byName: Map[String, BB] =
      cls.indices.reverseIterator.map { i =>
        val b = bbs(i); cls(i).name -> BB(b.llx, b.lly, b.urx, b.ury)
      }.toMap
    val xs       = XCoord.xCoords(g)
    val (_, yOf) = Coord.rankY(g)
    val ranks    = Rank.assign(g)
    def center(id: String): Option[XY] =
      for x <- xs.get(id); r <- ranks.get(id) yield XY(x.value, yOf(r).value)
    spl.map { (ix, es) =>
      g.edges.lift(ix) match
        case Some(e) => ix -> makeCompoundEdge(g, e, es, byName, center)
        case None    => ix -> es
    }

  /** getCluster: an empty name, or a name with no cluster, gives None. */
  private def getCluster(name: Option[String], map: Map[String, BB]): Option[BB] =
    name.filter(_.nonEmpty).flatMap(map.get)

  /** INSIDE(p, b): on or in the box. */
  private def inBoxf(p: XY, bb: BB): Boolean =
    bb.llx <= p.x && p.x <= bb.urx && bb.lly <= p.y && p.y <= bb.ury

  private def mid(p: XY, q: XY): XY = XY((p.x + q.x) / 2.0, (p.y + q.y) / 2.0)

  /** boxIntersectf: the point where segment [pp,cp] crosses the box. The
    * `(int)` casts truncate toward zero, as in C. */
  private def boxIntersectf(pp: XY, cp: XY, bb: BB): XY =
    val ppx = pp.x; val ppy = pp.y; val cpx = cp.x; val cpy = cp.y
    if cp.x < bb.llx then
      val x = bb.llx
      val y = pp.y + ((x - ppx) * (ppy - cpy) / (ppx - cpx)).toInt
      if y >= bb.lly && y <= bb.ury then return XY(x, y)
    if cp.x > bb.urx then
      val x = bb.urx
      val y = pp.y + ((x - ppx) * (ppy - cpy) / (ppx - cpx)).toInt
      if y >= bb.lly && y <= bb.ury then return XY(x, y)
    if cp.y < bb.lly then
      val y = bb.lly
      val x = pp.x + ((y - ppy) * (ppx - cpx) / (ppy - cpy)).toInt
      if x >= bb.llx && x <= bb.urx then return XY(x, y)
    if cp.y > bb.ury then
      val y = bb.ury
      val x = pp.x + ((y - ppy) * (ppx - cpx) / (ppy - cpy)).toInt
      if x >= bb.llx && x <= bb.urx then return XY(x, y)
    // failure: gv reports an error and returns the point that it has.
    pp

  private def fcmp(a: Double, b: Double): Int = if a < b then -1 else if a > b then 1 else 0

  private def countVertCross(pts: Array[XY], xcoord: Double): Int =
    var sign = fcmp(pts(0).x, xcoord)
    var n = if sign == 0 then 1 else 0
    var i = 1
    while i <= 3 do
      val old = sign
      sign = fcmp(pts(i).x, xcoord)
      if sign != old && old != 0 then n += 1
      i += 1
    n

  private def countHorzCross(pts: Array[XY], ycoord: Double): Int =
    var sign = fcmp(pts(0).y, ycoord)
    var n = if sign == 0 then 1 else 0
    var i = 1
    while i <= 3 do
      val old = sign
      sign = fcmp(pts(i).y, ycoord)
      if sign != old && old != 0 then n += 1
      i += 1
    n

  /** utils.c `Bezier`: (point, Left, Right). */
  private def bezier(v: Array[XY], t: Double): (XY, Array[XY], Array[XY]) =
    val tri = Array.ofDim[XY](4, 4)
    var j = 0
    while j <= 3 do { tri(0)(j) = v(j); j += 1 }
    var i = 1
    while i <= 3 do
      j = 0
      while j <= 3 - i do
        tri(i)(j) = XY((1.0 - t) * tri(i - 1)(j).x + t * tri(i - 1)(j + 1).x,
                       (1.0 - t) * tri(i - 1)(j).y + t * tri(i - 1)(j + 1).y)
        j += 1
      i += 1
    (tri(3)(0), Array(tri(0)(0), tri(1)(0), tri(2)(0), tri(3)(0)),
     Array(tri(3)(0), tri(2)(1), tri(1)(2), tri(0)(3)))

  private def findVertical(pts: Array[XY], tmin: Double, tmax: Double,
                           xcoord: Double, ymin: Double, ymax: Double): Double =
    if tmin == tmax then tmin
    else
      val noCross = countVertCross(pts, xcoord)
      if noCross == 0 then -1.0
      else if noCross == 1 && math.abs(pts(3).x - xcoord) <= 0.005 then
        if ymin <= pts(3).y && pts(3).y <= ymax then tmax else -1.0
      else
        val (_, left, right) = bezier(pts, 0.5)
        val t = findVertical(left, tmin, (tmin + tmax) / 2.0, xcoord, ymin, ymax)
        if t >= 0.0 then t
        else findVertical(right, (tmin + tmax) / 2.0, tmax, xcoord, ymin, ymax)

  private def findHorizontal(pts: Array[XY], tmin: Double, tmax: Double,
                             ycoord: Double, xmin: Double, xmax: Double): Double =
    if tmin == tmax then tmin
    else
      val noCross = countHorzCross(pts, ycoord)
      if noCross == 0 then -1.0
      else if noCross == 1 && math.abs(pts(3).y - ycoord) <= 0.005 then
        if xmin <= pts(3).x && pts(3).x <= xmax then tmax else -1.0
      else
        val (_, left, right) = bezier(pts, 0.5)
        val t = findHorizontal(left, tmin, (tmin + tmax) / 2.0, ycoord, xmin, xmax)
        if t >= 0.0 then t
        else findHorizontal(right, (tmin + tmax) / 2.0, tmax, ycoord, xmin, xmax)

  /** splineIntersectf: cut the 4 points `pts` at the first box crossing.
    * The function changes `pts` and returns true only for a crossing. */
  private def splineIntersectf(pts: Array[XY], bb: BB): Boolean =
    var tmin = 2.0
    val orig = pts.clone()
    def cut(t: Double): Unit =
      if t >= 0 && t < tmin then
        val (_, left, _) = bezier(orig, t)
        System.arraycopy(left, 0, pts, 0, 4)
        tmin = t
    cut(findVertical(pts, 0.0, 1.0, bb.llx, bb.lly, bb.ury))
    cut(findVertical(pts, 0.0, math.min(1.0, tmin), bb.urx, bb.lly, bb.ury))
    cut(findHorizontal(pts, 0.0, math.min(1.0, tmin), bb.lly, bb.llx, bb.urx))
    cut(findHorizontal(pts, 0.0, math.min(1.0, tmin), bb.ury, bb.llx, bb.urx))
    tmin < 2.0

  /** arrows.c `inside` for the arrow clip: DIST2(p, c) <= r2. */
  private def inCircle(c: XY, r2: Double): XY => Boolean = p =>
    val dx = p.x - c.x; val dy = p.y - c.y
    dx * dx + dy * dy <= r2

  private def dist2(a: XY, b: XY): Double =
    val dx = a.x - b.x; val dy = a.y - b.y
    dx * dx + dy * dy

  /** arrows.c `arrowEndClip`: returns (endp, ep). */
  private def arrowEndClip(ps: Array[XY], startp: Int, endp0: Int, elen: Double): (Int, XY) =
    var endp = endp0
    val elen2 = elen * elen
    val ep = ps(endp + 3)
    if endp > startp && dist2(ps(endp), ps(endp + 3)) < elen2 then endp -= 3
    val sp = Array(ep, ps(endp + 2), ps(endp + 1), ps(endp))
    if elen > 0 then Spline.bezierClip(sp, true, inCircle(sp(0), elen2))
    ps(endp) = sp(3); ps(endp + 1) = sp(2); ps(endp + 2) = sp(1); ps(endp + 3) = sp(0)
    (endp, ep)

  /** arrows.c `arrowStartClip`: returns (startp, sp). */
  private def arrowStartClip(ps: Array[XY], startp0: Int, endp: Int, slen: Double): (Int, XY) =
    var startp = startp0
    val slen2 = slen * slen
    val spt = ps(startp)
    if endp > startp && dist2(ps(startp), ps(startp + 3)) < slen2 then startp += 3
    val sp = Array(ps(startp + 3), ps(startp + 2), ps(startp + 1), spt)
    if slen > 0 then Spline.bezierClip(sp, false, inCircle(sp(3), slen2))
    ps(startp) = sp(3); ps(startp + 1) = sp(2); ps(startp + 2) = sp(1); ps(startp + 3) = sp(0)
    (startp, spt)

  /** compound.c `makeCompoundEdge`. */
  private def makeCompoundEdge(g: RGraph, e: REdge, es: ESpline, map: Map[String, BB],
                               center: String => Option[XY]): ESpline =
    val lh = getCluster(e.attrs.get("lhead"), map)
    val lt = getCluster(e.attrs.get("ltail"), map)
    if lh.isEmpty && lt.isEmpty then return es
    val bez  = es.pts.toArray
    val size = bez.length
    if size < 4 then return es
    val (sflag, eflag) = Arrow.flags(g.directed, e.attrs.get("dir"),
      e.attrs.get("arrowhead"), e.attrs.get("arrowtail"))
    // arrow_length: E_penwidth and E_arrowsz as the attrs give them.
    // late_double(e, …, 1.0, 0.0) raises a value below 0 to 0.
    val pw  = math.max(0.0, e.attrs.get("penwidth").flatMap(_.toDoubleOption).getOrElse(1.0))
    val asz = math.max(0.0, e.attrs.get("arrowsize").flatMap(_.toDoubleOption).getOrElse(1.0))
    val hasS = es.sp.isDefined
    val hasE = es.ep.isDefined
    // new_spline allocates with zeros: an unset sp/ep is (0, 0).
    val bezSp = es.sp.getOrElse(XY(0, 0))
    val bezEp = es.ep.getOrElse(XY(0, 0))
    var nbEp: Option[XY] = None
    var nbSp: Option[XY] = None
    var starti = 0
    var endi   = 0
    val headC = center(e.head)
    val tailC = center(e.tail)

    // head cluster
    var fixed = false
    lh.foreach { bb =>
      if headC.exists(inBoxf(_, bb)) then
        if inBoxf(bez(0), bb) then
          if tailC.exists(inBoxf(_, bb)) then () // tail is inside head cluster
          else if !inBoxf(bezSp, bb) then
            val p = boxIntersectf(bez(0), bezSp, bb)
            bez(3) = p
            bez(1) = mid(p, bezSp)
            bez(0) = mid(bez(1), bezSp)
            bez(2) = mid(bez(1), p)
            if hasE then
              val (ne, ep) = arrowEndClip(bez, starti, 0, Arrow.arrowLength(eflag, pw, asz).value)
              endi = ne; nbEp = Some(ep)
            endi += 3
            fixed = true
        else
          endi = 0
          var found = false
          while !found && endi < size - 1 do
            val seg = Array(bez(endi), bez(endi + 1), bez(endi + 2), bez(endi + 3))
            if splineIntersectf(seg, bb) then
              System.arraycopy(seg, 0, bez, endi, 4)
              found = true
            else endi += 3
          if endi == size - 1 then // no intersection
            nbEp = Some(boxIntersectf(bezEp, bez(endi), bb))
          else
            if hasE then
              val (ne, ep) = arrowEndClip(bez, starti, endi, Arrow.arrowLength(eflag, pw, asz).value)
              endi = ne; nbEp = Some(ep)
            endi += 3
          fixed = true
    }
    if !fixed then
      endi = size - 1
      if hasE then nbEp = es.ep

    // tail cluster
    fixed = false
    lt.foreach { bb =>
      if tailC.exists(inBoxf(_, bb)) then
        if inBoxf(bez(endi), bb) then
          if headC.exists(inBoxf(_, bb)) then () // head is inside tail cluster
          else if hasE && nbEp.exists(p => !inBoxf(p, bb)) then
            val nep = nbEp.get
            val p = boxIntersectf(bez(endi), nep, bb)
            starti = endi - 3
            bez(starti) = p
            bez(starti + 2) = mid(p, nep)
            bez(starti + 3) = mid(bez(starti + 2), nep)
            bez(starti + 1) = mid(bez(starti + 2), p)
            if hasS then
              val (ns, sp) = arrowStartClip(bez, starti, endi - 3, Arrow.arrowLength(sflag, pw, asz).value)
              starti = ns; nbSp = Some(sp)
            fixed = true
        else
          starti = endi
          var found = false
          while !found && starti > 0 do
            val pts = Array(bez(starti), bez(starti - 1), bez(starti - 2), bez(starti - 3))
            if splineIntersectf(pts, bb) then
              var i = 0
              while i < 4 do { bez(starti - i) = pts(i); i += 1 }
              found = true
            else starti -= 3
          if starti == 0 && hasS then
            nbSp = Some(boxIntersectf(bezSp, bez(starti), bb))
          else if starti != 0 then
            starti -= 3
            if hasS then
              val (ns, sp) = arrowStartClip(bez, starti, endi - 3, Arrow.arrowLength(sflag, pw, asz).value)
              starti = ns; nbSp = Some(sp)
          fixed = true
    }
    if !fixed then
      if hasS then nbSp = es.sp

    ESpline(bez.slice(starti, endi + 1).toVector, if hasE then nbEp else None, if hasS then nbSp else None)

end Compound
