package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.layout.PortAnchor.{EdgePorts, GvPort}
import org.jpablo.graphexplorer.graphviz.layout.Spline.XY

/** The self arrows (loops) of one node: `makeSelfEdge` and its four routes in
  * `lib/common/splines.c`, and the groups that `dot_splines_` makes
  * (dotsplines.c:367).
  *
  * All the points and the sides are in the canonical frame. The ports are the
  * ones that `chkPort` gives: no step resolves the side of a loop port, so a
  * full-width cell has the sides LEFT and RIGHT.
  */
object SelfArrow:

  import RecordLabel.{Bottom, Left, Right, Top}

  /** The side of the node on which the loop goes. */
  enum Side derives CanEqual:
    case OnRight, OnLeft, OnTop, OnBottom

  /** The choice of `makeSelfEdge` (splines.c:1172). `selfRightSpace`
    * (splines.c:1146) has the same test for [[Side.OnRight]]. */
  def sideOf(ports: EdgePorts): Side =
    val (tail, head) = (ports.tail.side, ports.head.side)
    def has(bit: Int): Boolean = ((tail | head) & bit) != 0
    if !definesPort(ports) then Side.OnRight
    else if has(Left) then
      if has(Right) then Side.OnTop else Side.OnLeft
    else if tail != head || (tail & (Top | Bottom)) == 0 then Side.OnRight
    else if (tail & Top) != 0 then Side.OnTop
    else Side.OnBottom

  private def definesPort(ports: EdgePorts): Boolean = ports.tail.defined || ports.head.defined

  /** One loop: its index in the edges of the graph, and its ports. */
  final case class Arrow(edge: Int, ports: EdgePorts)

  /** The loops that get one call of `makeSelfEdge`. The first loop selects
    * the side. `main` is the main edge (`getmainedge`), an index in the edges
    * of the graph. It is the first loop of the node, and it can be in another
    * group. */
  final case class Group(main: Int, arrows: Vector[Arrow])

  /** The groups of the loops of a graph, in the order of the routes. `byNode`
    * has the loops of each node in the order of their statements.
    *
    * `edgecmp` puts all the loops with no port first (SELFNPEDGE >
    * SELFWPEDGE). Then it sorts by the main edge (`getmainedge`), and then by
    * the points of the ports. class2 merges the loops of a node into the first
    * one, so that loop is the main edge. A loop with no port compares the
    * ports of its main edge. Thus the first loop of a node, with its ports,
    * can be in the group of the loops with no port. This occurs only when no
    * loop of another node is between them in the order. */
  def groups(byNode: Iterable[Vector[Arrow]]): Vector[Group] =
    final case class Item(arrow: Arrow, main: Arrow):
      val hasPort  = definesPort(arrow.ports)
      val compared = if hasPort then arrow.ports else main.ports
    def comparePorts(a: Item, b: Item): Int =
      val c = PortAnchor.portcmp(a.compared.tail, b.compared.tail)
      if c != 0 then c else PortAnchor.portcmp(a.compared.head, b.compared.head)
    val order: Ordering[Item] = (a, b) =>
      val byType = a.hasPort.compare(b.hasPort)
      val byMain = a.main.edge.compare(b.main.edge)
      val byPort = comparePorts(a, b)
      if byType != 0 then byType
      else if byMain != 0 then byMain
      else if byPort != 0 then byPort
      else a.arrow.edge.compare(b.arrow.edge)
    val items = byNode.iterator.flatMap(loops => loops.map(Item(_, loops.head))).toVector.sorted(using order)
    items.foldLeft(Vector.empty[Vector[Item]]): (done, item) =>
      done.lastOption match
        case Some(group) if group.head.main.edge == item.main.edge && comparePorts(group.head, item) == 0 =>
          done.init :+ (group :+ item)
        case _ => done :+ Vector(item)
    .map(items => Group(items.head.main.edge, items.map(_.arrow)))

  /** `ND_coord`, `ND_lw`, `ND_rw` and `ND_ht / 2` of the node. `rw` does not
    * have the space of the loops. */
  final case class Node(center: XY, lw: Double, rw: Double, halfH: Double)

  /** The size of an edge label in the canonical frame. */
  final case class LabelSize(width: Double, height: Double)

  /** The seven control points of a loop before the clip, and the center of its
    * label. */
  final case class Loop(points: Vector[XY], label: Option[XY])

  /** `makeSelfEdge` for one group. `ports` are the ports of its first loop,
    * and `labels` has one element for each loop. */
  def route(node: Node, ports: EdgePorts, labels: Vector[Option[LabelSize]], sizex: Double, sizey: Double)
      : Vector[Loop] =
    sideOf(ports) match
      case Side.OnRight  => rightOrLeft(right = true, node, ports, labels, sizex, sizey)
      case Side.OnLeft   => rightOrLeft(right = false, node, ports, labels, sizex, sizey)
      case Side.OnTop    => topOrBottom(top = true, node, ports, labels, sizex, sizey)
      case Side.OnBottom => topOrBottom(top = false, node, ports, labels, sizex, sizey)

  /** `convert_sides_to_points` (splines.c:783). The first digit is the point
    * of the tail, and the second digit is the point of the head:
    * 1 = nw, 2 = n, 3 = ne, 4 = e, 5 = se, 6 = s, 7 = sw, 8 = w. The result is
    * 0 if a port has a different set of sides, for example no side. */
  private def pointPair(ports: EdgePorts): Int =
    val points = Vector(Top | Left, Top, Top | Right, Right, Bottom | Right, Bottom, Bottom | Left, Left)
    val t      = points.indexOf(ports.tail.side) + 1
    val h      = points.indexOf(ports.head.side) + 1
    if t == 0 || h == 0 then 0 else t * 10 + h

  private def portPoint(node: Node, port: GvPort): XY =
    XY(node.center.x + port.px, node.center.y + port.py)

  /** `selfRight` (splines.c:993) and `selfLeft` (splines.c:1063). `dx`, `tx`,
    * `hx` and `dy` grow from loop to loop, so each loop is around the loop
    * before it and its label. */
  private def rightOrLeft(right: Boolean, node: Node, ports: EdgePorts, labels: Vector[Option[LabelSize]],
                          stepx: Double, sizey: Double): Vector[Loop] =
    val np    = node.center
    val tp    = portPoint(node, ports.tail)
    val hp    = portPoint(node, ports.head)
    val dir   = if right then 1.0 else -1.0
    val stepy = math.max(sizey / 2.0 / labels.length, 2.0)
    val turn  = tp.y == hp.y && (pointPair(ports) match
      case 32 | 65 => right
      case 12 | 67 => !right
      case _       => false)
    val sgn = if (tp.y >= hp.y) != turn then 1.0 else -1.0
    var dx  = if right then node.rw else node.lw
    var dy  = 0.0
    // The distance from the port to the side of the node, in the order of the
    // C operations.
    val side = dx
    def toSide(p: XY): Double = if right then np.x + side - p.x else p.x + side - np.x
    var tx = math.min(dx, 3 * toSide(tp))
    var hx = math.min(dx, 3 * toSide(hp))
    labels.map: label =>
      dx += stepx; tx += stepx; hx += stepx
      dy += sgn * stepy
      val x = np.x + dir * dx
      val points = Vector(
        tp,
        XY(tp.x + dir * (tx / 3), tp.y + dy),
        XY(x, tp.y + dy),
        XY(x, (tp.y + hp.y) / 2),
        XY(x, hp.y - dy),
        XY(hp.x + dir * (hx / 3), hp.y - dy),
        hp
      )
      val center = label.map(l => XY(x + dir * (l.width / 2.0), np.y))
      label.foreach(l => if l.width > stepx then dx += l.width - stepx)
      Loop(points, center)

  /** `selfTop` (splines.c:887) and `selfBottom` (splines.c:818). `dy`, `ty`,
    * `hy` and `dx` grow from loop to loop. */
  private def topOrBottom(top: Boolean, node: Node, ports: EdgePorts, labels: Vector[Option[LabelSize]],
                          sizex: Double, stepy: Double): Vector[Loop] =
    val np    = node.center
    val tp    = portPoint(node, ports.tail)
    val hp    = portPoint(node, ports.head)
    val dir   = if top then 1.0 else -1.0
    val stepx = math.max(sizex / 2.0 / labels.length, 2.0)
    val pair  = pointPair(ports)
    val sgn   = if (tp.x >= hp.x) != (!top && pair == 67) then 1.0 else -1.0
    def tailToLeft: Double  = node.lw - (np.x - tp.x)
    def headToRight: Double = node.rw - (hp.x - np.x)
    var dx =
      if !top then 0.0
      else
        pair match
          case 15      => sgn * (headToRight + stepx)
          case 38      => sgn * (node.lw - (np.x - hp.x) + stepx)
          case 41 | 48 => sgn * (node.rw - (tp.x - np.x) + stepx)
          case 14 | 37 | 47 | 51 | 57 | 58 => sgn * ((tailToLeft + headToRight) / 3.0)
          case 73           => sgn * (tailToLeft + stepx)
          case 83           => sgn * tailToLeft
          case 84           => sgn * ((tailToLeft + headToRight) / 2.0 + stepx)
          case 74 | 75 | 85 => sgn * ((tailToLeft + headToRight) / 2.0 + 2 * stepx)
          case _            => 0.0
    var dy = node.halfH
    val side = dy
    def toSide(p: XY): Double = if top then np.y + side - p.y else p.y + side - np.y
    var ty = math.min(dy, 3 * toSide(tp))
    var hy = math.min(dy, 3 * toSide(hp))
    labels.map: label =>
      dy += stepy; ty += stepy; hy += stepy
      dx += sgn * stepx
      val y = np.y + dir * dy
      val points = Vector(
        tp,
        XY(tp.x + dx, tp.y + dir * (ty / 3)),
        XY(tp.x + dx, y),
        XY((tp.x + hp.x) / 2, y),
        XY(hp.x - dx, y),
        XY(hp.x - dx, hp.y + dir * (hy / 3)),
        hp
      )
      val center = label.map(l => XY(np.x, y + dir * (l.height / 2.0)))
      label.foreach(l => if l.height > stepy then dy += l.height - stepy)
      Loop(points, center)

end SelfArrow
