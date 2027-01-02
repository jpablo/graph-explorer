package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.SvgMods
import org.jpablo.graphexplorer.viewer.components.selection.{NodeElement, SelectableElement}
import org.jpablo.graphexplorer.viewer.domUtils.DOMPoint
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir.*
import org.jpablo.graphexplorer.viewer.models.ArrowDirection
import org.jpablo.graphexplorer.viewer.models.ClientSize
import org.jpablo.graphexplorer.viewer.utils.BBox
import scala.scalajs.js

def NewArrowControl(
    elem:       NodeElement,
    getRankdir: () => Rankdir,
    direction:  ArrowDirection,
    clientSize: ClientSize,
    screenCtm:  Option[dom.SVGMatrix] = None,
    /** Which of the node's SIDE edges a count badge already straddles.
      * CountBadges puts the successor count on the right and the predecessor
      * count on the left whatever the rankdir, so under LR/RL a control lands
      * on exactly the edge a badge occupies — it takes the lane outside the
      * badge rather than sitting on top of it.
      */
    occupiedSides: (left: Boolean, right: Boolean) = (left = false, right = false),
    /** The own box of the node (with no marks of the selection) in the frame of the parent, and the user units per
      * client px of the parent, when a caller measured them before (see `MountMeasure`). Then the control reads no
      * geometry. */
    measured: Option[(BBox, Double)] = None,
    svgMods:  SvgMods*
): ReactiveSvgElement[dom.svg.G] =
  // The disk in its own units: the outer side of its stroke (see `style.scss`) is the side of the design box.
  val designBox   = 16.0
  val strokeWidth = 1.25
  val center      = designBox / 2
  val radius      = (designBox - strokeWidth) / 2

  lazy val fallbackBBox: BBox =
    SelectableElement.ownBoxFromMarks(elem.ref).getOrElse:
      val r = elem.ref.asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect]
      BBox(r.x, r.y, r.width, r.height)
  lazy val elemCtm      = Option(elem.ref.asInstanceOf[js.Dynamic].getScreenCTM().asInstanceOf[dom.SVGMatrix])
  lazy val rootCtm      = screenCtm.orElse(elemCtm)
  val (bboxX, bboxY, bboxWidth, bboxHeight) =
    measured.map((b, _) => (b.x, b.y, b.width, b.height)).getOrElse:
      (rootCtm, elemCtm) match
        case (Some(rootMatrix), Some(elemMatrix)) =>
          val inv = rootMatrix.inverse()
          def toParent(x: Double, y: Double): DOMPoint =
            new DOMPoint(x, y).matrixTransform(elemMatrix).matrixTransform(inv)

          val p1   = toParent(fallbackBBox.x, fallbackBBox.y)
          val p2   = toParent(fallbackBBox.x + fallbackBBox.width, fallbackBBox.y)
          val p3   = toParent(fallbackBBox.x, fallbackBBox.y + fallbackBBox.height)
          val p4   = toParent(fallbackBBox.x + fallbackBBox.width, fallbackBBox.y + fallbackBBox.height)
          val minX = List(p1.x, p2.x, p3.x, p4.x).min
          val minY = List(p1.y, p2.y, p3.y, p4.y).min
          val maxX = List(p1.x, p2.x, p3.x, p4.x).max
          val maxY = List(p1.y, p2.y, p3.y, p4.y).max
          (minX, minY, maxX - minX, maxY - minY)
        case _ =>
          (fallbackBBox.x, fallbackBBox.y, fallbackBBox.width, fallbackBBox.height)
  // Determine clientSize based on viewport width
  val currentClientSize = clientSize match
    case ClientSize.Small => 32.0
    case ClientSize.Normal => 16.0

  // User units per CLIENT pixel, taken from the frame the control is APPENDED
  // to — the same frame ScreenConstant.refit reads when the zoom moves.
  val userPerPx =
    measured.map(_._2).getOrElse(rootCtm.map(m => 1.0 / math.abs(m.a)).filter(_.isFinite).getOrElse(1.0))

  // The air between the control and the thing next to it, proportional to the control itself (a bigger touch target on a
  // small screen wants more room).
  val airPx = currentClientSize / 4.0

  // The OUTER LANE: a count badge is centred ON the edge it marks, reaching
  // half its diameter past it, so a control sharing that edge starts beyond
  // the badge's rim — the two read as a sequence ([node][4]→( → )) instead of
  // two overlapping circles.
  val badgeReachPx = CountBadges.clientDiameter / 2.0 + 3.0

  // From the edge of the node to the control: first the mark of the selection, or the badge, then air.
  val edgeGapPx = SelectionCasing.RingWidths.maxReachPx + airPx

  // Get the rankdir value from graph attributes
  val rankdir = getRankdir()

  val nodeCenterX = bboxX + bboxWidth / 2
  val nodeCenterY = bboxY + bboxHeight / 2

  def sideGapPx(occupied: Boolean): Double =
    if occupied then math.max(SelectionCasing.RingWidths.maxReachPx, badgeReachPx) + airPx else edgeGapPx

  // Each candidate is an ANCHOR on the node's edge (user units — it does not
  // move with zoom) plus an offset in SCREEN px, which is the whole of the
  // control's zoom-dependence. Only the sides take a lane: badges never sit on
  // the top or bottom edge, so TB/BT keep their usual spacing.
  val size = currentClientSize
  def at(ax: Double, ay: Double, oxPx: Double, oyPx: Double) =
    ScreenConstant.Anchored(ax, ay, oxPx, oyPx, sizePx = size, designBox = designBox)

  val posAbove = at(nodeCenterX, bboxY, -size / 2, -size - edgeGapPx)
  val posBelow = at(nodeCenterX, bboxY + bboxHeight, -size / 2, edgeGapPx)
  val posLeft  = at(bboxX, nodeCenterY, -size - sideGapPx(occupiedSides.left), -size / 2)
  val posRight = at(bboxX + bboxWidth, nodeCenterY, sideGapPx(occupiedSides.right), -size / 2)

  // Determine position based on rankdir and direction
  val anchored = (rankdir, direction) match
    case (TB, ArrowDirection.forward)  => posBelow
    case (TB, ArrowDirection.backward) => posAbove
    case (LR, ArrowDirection.forward)  => posRight
    case (LR, ArrowDirection.backward) => posLeft
    case (BT, ArrowDirection.forward)  => posAbove
    case (BT, ArrowDirection.backward) => posBelow
    case (RL, ArrowDirection.forward)  => posLeft
    case (RL, ArrowDirection.backward) => posRight

  // Determine rotation based only on rankdir (direction of graph flow)
  // The base arrow icon points downwards (rotation 0)
  val rotation = rankdir match
    case TB => 0   // Flow is Down
    case LR => 270 // Flow is Right
    case BT => 180 // Flow is Up
    case RL => 90  // Flow is Left

  val arrowGroup =
    svg.g(
      // Apply rotation to the arrow icon itself
      svg.transform := s"rotate($rotation, $center, $center)",
      svg.path(
        svg.d := "M8.5 4.5a.5.5 0 0 0-1 0v5.793L5.354 8.146a.5.5 0 1 0-.708.708l3 3a.5.5 0 0 0 .708 0l3-3a.5.5 0 0 0-.708-.708L8.5 10.293z"
      )
    )

  svg.g(
    svg.cls           := ArrowControlHover.controlClass,
    svg.pointerEvents := "all",
    svg.circle(
      svg.r           := radius.toString,
      svg.cx          := center.toString,
      svg.cy          := center.toString,
      svg.strokeWidth := strokeWidth.toString
    ),
    arrowGroup,
    ScreenConstant.mods(anchored, userPerPx),
    svgMods
  )
