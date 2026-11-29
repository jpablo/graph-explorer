# A diagram keeps hand positions in a layout file next to its source

Status: accepted (2026-11-26)

A person wants to put the nodes of a diagram at places of their choice. A diagram has one of two modes: automatic or manual. The layout stores the mode. In the manual mode, a node with a stored position stays exactly at that position, and a node with no stored position gets an automatic place around the pinned nodes. An automatic diagram draws exactly as before, with the same engine.

The positions are a **layout**. The layout is not in the source. A diagram with a file keeps its layout in a side file next to the file: `<dir>/<file name>.layout.json`, with the full name of the diagram file, also its extension. Thus `arch.dot` has `arch.dot.layout.json`, and `arch.dot`, `arch.gv` and `arch.mmd` in one folder have three side files. A diagram of the browser library keeps the text of that file in its library entry. Thus the stored text of a browser layout is the text of a layout file, as for a board (ADR 0003).

An older build used the name with no extension: `<dir>/<base name>.layout.json`, as the `<base name>.assets/` folder of the images. Two diagrams with one base name then had one side file: the positions of `arch.dot` showed in `arch.mmd`, and Arrange and a save of `arch.mmd` removed the side file of `arch.dot`. The shell reads an old side file only when the new name is absent and no other diagram file of the folder (`.dot`, `.gv`, `.mmd`, `.mermaid`) has the same base name. The next write of the layout then writes the new name and removes the old file, in the same command. When two diagrams have the base name of an old side file, neither reads it, because the file can belong to each of them. The old file stays, and a person can rename it to the side file of the correct diagram.

```json
{
  "version": 1,
  "manual": true,
  "nodes": {
    "api": { "x": 27, "y": 18 },
    "db":  { "x": 127.5, "y": -18.25 }
  },
  "arrows": {
    "api->db#1": { "points": [ { "x": 60, "y": 30 } ] }
  }
}
```

- The units are Graphviz points (1/72 inch). A node position is the center of the node. The y axis goes up, as in Graphviz.
- The key of a node is its id. The key of an arrow is `<source>[:<port>]-><target>[:<port>]#<n>`, where `n` counts the arrows with the same ends in the order of the source. The arrows hold the bend points (see "Bend points" below). The key does not use the DOT edge number, because a new arrow earlier in the file changes that number.
- A reader refuses a newer `version`. A reader keeps each key that it does not know, and a write gives it back.
- `"manual": true` stores the manual mode (`DiagramLayout.manual`). A write puts the key only when the mode is on. A file with no `"manual"` key has the flag off.
- A stored position also gives the manual mode (`DiagramLayout.isManual`). A file of an older build has positions and no flag, so it reads as manual. A file with no position and no flag reads as automatic. Only the manual mode stores a position, so the rule does not change the meaning of a file.
- The layout keeps an id that the graph does not have. The render ignores it. Thus a rename and its undo do not lose a position, and a person can cut a line of the source and paste it again, and the node keeps its place. An edit of the source never removes a position or a bend. Freeze replaces the positions of the drawn nodes, and Arrange removes all positions. A delete on the canvas removes the layout of what it deletes (see "A delete on the canvas").

## How a manual diagram draws

When the diagram is in the manual mode, Graphviz draws it with the `neato` engine, also when no node has a stored position. The text for the render gets `pos="x,y!"` on each node with a position, and the graph gets `layout=neato`, `inputscale=72`, `splines=true` and `overlap=true`. The source never gets these attributes.

- `neato` keeps each pinned node exactly at its place, also in a group. We checked this with viz-js 3.14 (Graphviz 13). `fdp` lays out a group as one unit. It moved the pinned nodes of a group, and it moved the pinned nodes around the group.
- `neato` draws each group as a tight box around its nodes, with no room for the label. The label then goes on the top nodes, and a node covers it. Thus the app changes each box in the SVG to the box that `dot` draws (`ClusterLabelRoom`):
  - The box gets a margin of 8 points around its nodes and around the box of each child group.
  - The box gets a band for the label, with the height of the label plus 8 points. The band is at the top, or at the bottom for `labelloc=b`. The label goes to the middle of the band. `labeljust=l` puts the label at the left, and `labeljust=r` puts it at the right. Else the label is at the center.
  - The box is at least as wide as the label plus two margins. A wider box grows by the same amount on each side.
  - The sheet of the drawing, the viewBox and the size of the SVG grow, so that they hold each box.
  - The nodes and the arrows do not move. The width and the height of a label come from Graphviz (`lwidth` and `lheight` of `json0`). The browser can draw the text a little wider than this estimate.
  - `neato` draws only the groups at the top level. It does not draw a group in a group.
- The box of a group comes from Graphviz (`bb` of `json0`). The outline of the box is the polygon or the path with that box. A shape of an HTML label (the background or a border of a table) is not the outline. A group with no outline (`peripheries=0` and no fill) still gets the margin and the label band.
- The label moves into its band with all its shapes: each text, each image, and each shape with its center in the box of the old label. Thus the cells and the background of an HTML table move with its text.
- An empty group (no node, also in its nested groups) draws no box. `dot` draws none, and `neato` draws a box with no size at the corner of the drawing. The box goes out of the SVG, and the box of its parent does not hold it. A nested pass does not copy the box of an empty group.
- `inputscale=72` reads a position in points. With no `inputscale`, Graphviz reads a position in inches.
- `overlap=true` (the default) turns off the overlap removal. The overlap removal (`overlap=false`) moved a pinned node in our check.
- Graphviz moves the box of the drawing to the origin. Thus the drawing of a pinned node is at its position plus one offset for the whole drawing. The app finds the offset from a pinned node when it reads places from a drawing.

The text for the render also drops the graph attributes of the source that move the pinned nodes or turn the drawing (`FreeLayout.droppedGraphAttributes`). The source keeps them, and an automatic diagram uses them. We checked each one with `neato` 14, with pins at (0,0), (200,100) and (100,300):

- `ratio` with a number, `fill` or `expand` scales the places: `ratio=2` puts the second pin at (227,169.19), not at (227,118). `ratio=auto` and `ratio=compress` do not move the pins, but they have no use with pins, so the render drops each value of `ratio`.
- `normalize` turns the layout, and `scale` scales it. `mode=hier` ignores the pins. `dimen` (and `dim`) above 2 give a `pos` with three numbers.
- `rotate=90`, `landscape` and `orientation=landscape` turn the SVG. The screen matrix of the drawing then has no scale on its x axis, and a drag divides by that scale.
- `size` does not move the pins. It scales the SVG, and the screen matrix holds that scale.

### A node with no stored position

With `overlap=true`, `neato` puts a node with no position near its neighbours, and it ignores the groups. Thus the node could go inside the box of a group that does not hold it, or under the larger box of `ClusterLabelRoom`. Thus the app computes a place for each drawn node with no position, and it stores that place (`FreePlacement.placeNew`, `GraphvizRenderer.drawGraph`):

- The search starts at the place of `neato`, on the grid of 9 points. It takes the nearest place on the grid where the node is outside the box of each group that does not hold it, inside the box of its innermost group (with no label band) when that group has a box, and where it does not touch an other node (see "Nodes that touch"). With the node, the box of each of its groups must cover no new node and no new box of a different group. The nodes get their places in the order of the source, and each place counts for the next node.
- When no place in 40 steps of the grid meets all the rules, the search drops the rule of the own box, and then the rules of the boxes. With no free place, the node goes to its start.
- The renderer then draws the diagram again, with the node pinned at its place. The drawing gives the places (`SvgWithPositions.placed`), and the state stores them. Thus the next render draws the same picture, and the node stays where it is drawn. The thumbnail uses the same function, so it shows the same places.
- The stored places are not a step of their own. They go into the step of the change that made the node: an edit of the source, a new node of the new-arrow control, a Show. Each snapshot of the history with the content of now gets them (`UndoOps.adoptComputedLayout`). Thus one undo removes the node and its place, and a redo gives back both. A load of the diagram is not a step, so the places go only into the content.
- During an undo or a redo, the content can be a mix of old and new values, and the graph waits for the paced parse of the text. The places of such a drawing go nowhere. The parse draws the diagram again, and that drawing gives the places.
- A computed place does not make a file dirty (`ManualLayoutOps.computedPlaces`, `Persistence.layoutDirty`): the next open computes the same place. Thus the open of a side file with a node that has no place keeps the view clean. The next save of a change of the layout writes the computed places too.
- The places go into the layout in a microtask after the render. Then the canvas has the view of the new drawing, and the next render keeps that view.
- A pinned node of a different group can be under a box. The app does not move a pinned node, because the person put it there.
- A collapsed group is a node of the drawing, but not of the graph. The renderer computes its place for the drawing, and the layout does not store it.

### Nodes that touch

`neato` keeps a margin of 3.2 points around each node for the routes (0.8 of the default `sep`). When two nodes with this margin overlap, it writes "some nodes with margin (3.20,3.20) touch - falling back to straight line edges", and it draws each arrow of the drawing straight, also through other nodes. Two default nodes 54 points apart side by side touch.

- A drag of nodes or of a group, a nudge, a drop, a paste and a new node at a point never store a place where a moved node touches a node that does not move (`FreePlacement.freeShift`). The snap stays: the moved nodes go together, as one block, to the nearest free place on the grid. A new node has an estimate of its size (the default node, or `NodeInsertion.estimatedSize`).
- Nodes can still touch, for example with places from a file or a size that the estimate did not see. The renderer reads the warning of Graphviz, and it finds two nodes whose boxes touch. The canvas then shows one short message that names them. The message shows once for each such drawing, not on each render.
- We did not see the fallback with groups in one row and no nodes that touch (10 to 16 labelled groups, 63 to 126 points apart, with and without arrows between groups, in `neato` 14 and in viz-js 3.14).

A Mermaid flowchart in the manual mode also draws with Graphviz, from its graph. The renderer selector shows this: Auto says "Auto — Free layout (Graphviz)". A renderer that the person selects still wins. Mermaid then draws the diagram, and the positions stay with no effect. A Mermaid kind with no graph (a sequence diagram) has no positions.

## Freeze and Arrange

**Freeze** sets the manual mode. It also reads the place of each drawn node from the current drawing, and stores it. An empty diagram, or a diagram with no drawing yet, has no place to read. Freeze then sets only the mode, and it shows no error. `neato` places each later node with no position, and the diagram stays in the manual mode. Freeze stores no bend point: `neato` routes each arrow until the person changes the route. Graphviz gives the places in its `json0` output. Mermaid gives the place of a node in the `translate` transforms of its SVG, in pixels, and the app uses one pixel as one point. **Arrange** removes the manual mode, each position and each bend point, and the diagram goes back to the automatic layout. An automatic layout has no bend points. Each is one step of the undo history. The history holds the layout with the text, the hidden elements and the folded groups. The changes of one gesture are one step, so a later drag of a node is one step.

The Engine row of the Diagram panel shows the two commands. Its list has the engines of Graphviz and **Manual**. Manual is Freeze: it sets the stored mode, also on an empty diagram. The source does not get the word "manual". The row shows Manual while the diagram is in the manual mode. A different engine on a manual diagram is Arrange, and then the engine goes to the `layout` attribute when the source has a different engine. Both changes are one step of the undo history. A Mermaid flowchart has an Engine row with **Automatic** (Arrange) and **Manual** (Freeze). The palette commands "Freeze layout" and "Arrange" stay.

## The drag of a node or a group

In a free layout, a press on a node and a move of more than 4 pixels drags the node. A press on a node of the selection, or on a node in a selected group, drags all the selected nodes. A shorter move is a click. A drag on an arrow handle or on the empty canvas keeps its meaning.

A press on the box of a group (a Graphviz cluster) acts as a press on a node of the group. The box is its background, its border and its label, but not a node or an arrow in it. A click selects the group. A drag selects the group and moves all its nodes, also the nodes of its nested groups. A press on a group of the selection, or on a group in a selected group, drags all the selected nodes. The same snap, Alt and undo rules apply. Graphviz draws the border of a box with no fill, and an svg shape with no fill takes no pointer events inside it. Thus a press on the background of the drawing finds its group with a test of the geometry: the smallest drawn box that holds the point. During the drag, the box moves with its nodes, and the box of each nested group too. A box moves when the drag moves all the drawn nodes of its group. The next render draws each box around its nodes. `neato` draws only the top boxes, and `fdp` does not keep the pinned places. Thus the renderer draws the boxes of each depth of nested groups in one more `neato` pass, with each node pinned at its place and no arrows, and it puts those boxes into the main SVG after the boxes of their parents (`NestedGroupBoxes`). Then each box gets its margin and the room for its label. A drawing with no nested group needs no pass, and an automatic diagram does not change. A collapsed group is a node, and it drags as a node.

- During the drag, the app does not draw the diagram again. It moves the SVG of each node with a `translate`. An arrow between two moved nodes moves with them. An arrow with one moved end goes away, and a stand-in shows in its place. The stand-in is a copy of the arrow in the primary color, with a dashed line. It goes from the border of the source to the border of the target, and its head is at the target, in the direction of the arrow. Each move routes the stand-in with the code of the bend points (see "How an arrow with bend points draws"): the path goes through the stored bends, because a move of one end keeps the bends. An arrow with no bends goes straight. The head tip is the drawn tip of the Graphviz arrowhead, on the border. The stand-in has no label, no id and no hit area, so the selection and the hit tests do not see it. The release stores one move (`moveNodesBy`), and the next render routes the arrows. Thus a drag is one step of the undo history.
- The drag snaps the center of the pressed node to a grid of 9 points (1/8 inch), and the other nodes move by the same amount. The default node of Graphviz is 54 by 36 points, so its sides are also on the grid. During the drag, the canvas shows this grid under the drawing, in the units of the layout. The background of the canvas is a pattern in screen pixels, and it does not show the grid of the layout. ⌥ (Alt) drags with no snap.
- A drag turns Auto off, as a pan does. Then the next layout does not fit the view again, and the dropped node stays under the pointer.
- In an automatic diagram, a drag does not move the node, and it does not freeze the diagram. The canvas offers Freeze. Freeze and a drag in one gesture would draw the diagram again during the drag, with `neato` and new arrows.
- In a diagram that does not draw the free layout (an automatic diagram, a renderer that does not use the positions, a diagram with no graph), a drag from the label or the border of a group box acts as a drag on a node: it moves nothing, and the canvas offers Freeze, or it shows the same message as for a node. A click there selects the group, as before. A drag from the empty inside of the box keeps its old meaning: it draws a selection rectangle, and the canvas offers no Freeze. A group box covers a large part of a drawing, and a rectangle from inside a group selects a part of the group. A box with a fill has no empty inside: its inside is an element of the box.
- A locked diagram takes a drag. A lock protects the source, and the layout is not the source (see Save).
- Escape during a drag of nodes or of a bend stops the drag. Nothing moves, the look goes back, and the selection stays: the key does not go to the commands of the canvas. Escape with no drag keeps its meaning.
- A render during a drag (a paced parse, a `gx` command, a reload of the file, a late read of the side file) does not stop the drag. The action keeps the plan of the drag, and the state keeps the last move of the pointer. The new svg shows the drag again from the last move, and the release stores the whole move. When the new svg cannot show the drag (for example, the pressed node is gone), the drag stops with a message, and nothing moves.
- A lost release ends the drag as a release at the last move: a move of the pointer with no button, or a blur of the window (⌘-Tab, a context menu, a release outside of the webview). The drag stores the move that the person saw last, and one undo removes it. A cancel would lose the work of the person with no sign.
- ⇧ and an arrow key move the selected nodes by one step of the grid. As for a drag, Auto goes off. After the new layout, the canvas keeps the map from the layout to the screen, so the moved nodes move on the screen and the other nodes stay. Before this rule, the canvas kept the selected node still on the screen, and the rest of the drawing moved.

## A new node at a place

In a free layout, a new node goes to a place that the person chooses. The center of the node goes to the point, on the grid of 9 points, because the size of the node is known only after the render. In an automatic diagram, the layout places a new node, as before, and the app stores no position.

- A drop puts the new nodes at the drop point: the point of the DOM drop event, or the point of the Tauri drop on the desktop. The first node goes to the point. The next nodes go below it in one column, with one grid step or more between two boxes. The app estimates the height of each node from its item: the size of an image, or the lines of a label.
- A paste and New node (`n`, `N`, and the buttons of the toolbar) put the new node at the pointer when the pointer is over the canvas. Else the node goes to the center of the visible part of the canvas. With the label dialog, the place is the place at the time of the key or the click.
- A double-click on the empty canvas adds a node at that point, as New node does. In an automatic diagram, this double-click does nothing.
- A new node from the new-arrow control of a node gets the place that the app computes (see "A node with no stored position"), in the step of the new node.
- The new nodes and their places are one change, so they are one step of the history. The new node goes out of the layout and out of the source with one undo. As for a drag, Auto goes off.
- After a new layout of a free layout, the canvas keeps the screen scale, and a pinned node keeps its screen place. Else a larger drawing gets a smaller scale (the svg shows its whole viewBox), and the nodes move on the screen.
- An empty drawing is a small sheet, and the svg stretches it to the size of the canvas, so its scale has no use. Thus a place in an empty drawing uses the natural scale (one point is 4/3 CSS px) from the origin of the drawing group. The first drawing with a node gets the natural scale, and its pinned node goes to the point of the person. With no pinned node, the drawing goes to the center of the canvas. A drawing that is larger than the canvas at the natural scale gets the fit. The fit of Auto also stops at the natural scale, in each diagram (automatic or manual). The natural scale of a Graphviz drawing is 4/3 CSS px for one point, and of a Mermaid drawing 1 px for one unit. A drawing that fits goes to the center of the space inside the margins of a fit: 32 px at the top, the left and the right, and 56 px at the bottom, above the zoom toolbar. The Fit buttons keep the full fit, with no limit of the zoom.

## A delete on the canvas

A canvas edit that deletes nodes or arrows also changes the layout, in the same step of the history (`FreeLayout.afterRemoval`). Thus one undo puts back the elements and their layout. The edits are Delete selection (Delete and Backspace, also from the command palette and the menus), Delete hidden, Combine into record and Split record.

- The place of each deleted node goes. Else a new node with the same id gets the old place: a new node gets the first free letter id, so the next node after the delete of `c` is `c` again.
- The bends of each deleted arrow go. Else a new arrow with the same ends gets the old bends.
- Each arrow that stays gets its bends under its new key. The key counts the arrows with the same ends (`#n`). Thus after the delete of the first of two arrows from `a` to `b`, the second arrow is `a->b#1`, and it keeps its own bends.
- The mode does not change. A manual layout with no position left stays manual.
- A refused edit (a locked diagram, or an edit that would remove content of the file) changes nothing, also not the layout.
- An edit of the source does not change the layout. A person can cut a line of the source and paste it again, and expect the node to keep its place.

## Bend points

In a free layout, a person can give an arrow a route of their choice. The route goes through **bend points**. The layout keeps the bend points of an arrow under `arrows`, by the key of the arrow, in the frame of the layout (points, the y axis up). An arrow with no bend point keeps the route of `neato`.

### How an arrow with bend points draws

`neato` uses the `pos` of an arrow only in its `-n2` mode. In that mode, `neato` does no layout at all, and each node must have a position. viz-js does not give that mode: it gives only `yInvert` and `reduce`. Thus `neato` routes each arrow, and the app draws the path of an arrow with bend points again in the SVG (`BendRender`):

- The path is a smooth curve through the bend points, in their order. The curve is a uniform Catmull-Rom spline, as cubic Bézier segments: at an inner point `Pi`, the control points are `Pi ± (Pi+1 − Pi−1) / 6`. At an end, a mirror point continues the curve, so the curve leaves the end straight toward the next point.
- The path starts where the ray from the center of the source to the first bend leaves the source shape. The arrowhead tip is where the ray from the center of the target to the last bend meets the target shape. The shape is the largest ellipse, polygon or path of the node in the SVG. Graphviz draws some shapes as a path, for example a rounded box or a cylinder. For a path, the shape is the convex hull of the points of the path. A node with no such shape uses its box from Graphviz. The drag of a bend and the render use the same shapes.
- The path stops at the base of the arrowhead, at the length of the arrowhead of `neato`. The arrowhead keeps its shape. It turns and moves from its old tip and direction to the new tip and direction. A tail decoration does the same at the start.
- Each path of a color list (`color="red:blue"`) gets the new route. Only the shapes near a tip are decorations: each point of such a shape is less than about 1.6 lengths of the decoration from the tip.
- Each label (the main label, `xlabel`, `headlabel` and `taillabel`) moves as one group: its texts, its images and the shapes of an HTML label. The elements of one label touch each other. The anchor of a label comes from the nearest label center of Graphviz (`lp` and `xlp` for the middle of the path, `head_lp` and `tail_lp` for the tips). The label keeps its place relative to its anchor: its distance along the path, and its side and its distance across the path. When the new path goes through the label, the label moves away from the path, on its side.
- The first reroute marks each part of the arrow in the SVG (`data-gx-part`) and the place of each label (`data-gx-label-<n>`). Each later reroute reads the marks. Thus a label keeps its anchor during a drag, also when it moves near an other part.
- A self loop with one bend has two rays from the center of the node: the tail leaves 30 degrees to one side of the bend, and the head comes back 30 degrees to the other side. The curve goes through the bend. With one ray for the two ends, the curve went out to the bend and back on itself.
- The positions of the arrow change to the new ends, so that the end controls of a selected arrow are at the new ends.

The canvas uses the same code for the look of a drag. Thus a drag shows the final path with no new render. A Mermaid flowchart in a free layout draws with Graphviz, so it uses the same path.

### The gestures

The gestures apply only in a free layout that Graphviz draws, and only to the selected arrow.

- The selected arrow shows a small circle (a handle) on each bend point.
- A drag of a handle moves its bend. A drag on the path of the selected arrow adds a bend at the place of the press, and the drag moves it. The new bend goes between the two points of the nearest part of the arrow. A move of less than 4 pixels is a click.
- The bend snaps to the grid of 9 points. ⌥ (Alt) drags with no snap. During the drag, the path follows the pointer with no new render. The release stores the bends: one step of the history.
- The render draws a bend only with an offset from the drawing to the layout, and a pinned node gives that offset. Thus the first bend of a drawing with no pinned node also pins the drawn nodes, as Freeze does, in the same step. The canvas gave the bend in the frame of the drawing, and the pins are in that frame too. After the first render of a free layout, each drawn node has a place (see "A node with no stored position"), so this case is rare.
- A click on a handle (a press and a release with no drag) selects its bend point. One point at most is selected, and the arrow stays selected. The handle of the selected point is filled with the control color. Delete or Backspace removes the selected point only, in one step of the history, and the arrow stays. With no selected point, Delete and Backspace delete the selection, as before.
- The selected point clears on Escape, on a press elsewhere on the canvas, on a change of the selection, and when the point does not exist any more (after a render or an undo). Escape with a selected point clears only the point. A second Escape clears the selection.
- A double-click on a handle removes its bend: the second press comes less than 500 ms after the first. The removal of the last bend gives the route of `neato` again.
- Each handle has a tooltip that tells these gestures: "Drag to move. Click, then Delete, to remove. Double-click to remove."
- **Reset arrow route** ("Straighten" in the strip of a selected arrow, and the command palette) removes all the bends of the selected arrows, in one step. It has no shortcut.
- A press on an arrow that is not selected selects it, as before. The end controls of a selected arrow still move an end to a different node. A drag of a bend turns Auto off, as a drag of a node does. A locked diagram takes a change of a bend, for the same reason.

### Node moves

When a move takes both ends of an arrow (a drag or a nudge of a selection), the bends of the arrow move by the same amount. The arrow then keeps its shape, as it does during the drag of the nodes. When a move takes one end only, the bends stay where the person put them. This rule is simple, and a person can predict it.

### Considered options for the render

- **The bend points in the text for `neato`.** `neato` reads the `pos` of an arrow only with `-n2`, and viz-js does not give it. Also, `-n2` needs a position for each node, and a free layout places the nodes with no position.
- **A second render with all positions.** The app reads the places of all nodes from the first render, and gives `pos` to each node and each arrow for a second render. This needs `-n2` too, and it doubles the time of each render.
- **A path through the bends in the SVG** (chosen). The path is ours, so it is the same in the drag and in the render. The cost: the arrow does not go around the other nodes, and the box of the drawing does not include a bend outside the nodes.

## Save

On the desktop, a change of the layout stays in memory until a save, as an edit of the source does, and the window shows the diagram as unsaved. ⌘S writes the source and the side file. The side file write is a compare-and-swap on the hash of the bytes that the app read (`write_layout`), and an empty layout removes the side file. A save with no change of the layout does not write the side file. Thus a side file that this build cannot read (a newer version, or a JSON error) stops only a save that changes the layout, with a message, and a save of the source alone succeeds.

A different tool can change or remove the side file while the view is open. The compare-and-swap of the save then fails, and the app reads the side file again: its text and its revision. The view shows a choice under the toolbar, with the look of the choice for a change of the source:

- **Keep my layout** writes the layout of the view over the side file, with the revision of the second read as the base. A side file that this build cannot read gets the layout of the person too, because the person chose it.
- **Use the file** takes the layout on disk, and the unsaved changes of the layout go. A side file that a different tool removed gives no layout (the automatic layout). This is one step of the history, as "Load the file" is for the source: an undo gives back the layout of the person, and the view is then unsaved again. After the choice, the layout of the view is the layout on disk, so the view is clean for the layout.
- Discard, in the question before the view closes, also takes the layout of the second read.
- Until the person chooses, each save gives the conflict again.

A rename of the diagram in the app (`rename_document`) moves its side file in the same command, with the same bytes, to the side file of the new name. An old side file of the diagram moves to the new name too. Thus the view keeps the revision of the side file, and a later save has no conflict. A side file at the new name refuses the rename before a change (`LAYOUT_EXISTS`), and the person sees why. When the side file does not move, the diagram goes back to its old name. An empty layout is automatic, with no position and no unknown key. A manual layout with no position keeps its side file, so that the mode stays. The shell writes the side file only next to a watched diagram, with a name that comes from the diagram file, with no link at that name, and with an atomic rename. A read of the side file (`read_layout`) needs no watch, because the home page reads the layout of each diagram for its thumbnail and does not open the file. The read has the access policy of `read_document`, and the same rules for the name and for a link. For the same reason, a read of an image next to the diagram (`local_image`) needs no watch. It has the access policy of `read_document`, and the shell still gives only an image file inside the folder of the diagram. A locked diagram still saves its layout, because the layout is not the source: a tool can make the file again, and the positions of the person stay. A layout file is not a diagram: `gx add` refuses it. The library holds entries by path, so the side file does not show in `gx ls`.

## Considered options

- **`pos` attributes in the source.** One file holds all of the diagram, and Graphviz reads it with no help. But a Mermaid source has no `pos`, a canvas edit of a DOT file must then write each position into the text of the person, and a tool that makes the file again removes the positions. The source then also has the engine attributes, and the diagram draws differently in other tools.
- **Nudges of the `dot` layout.** The app keeps `dot`, and it moves each node by a stored offset after the layout. The look of the automatic layout stays. But the arrows do not follow a moved node, and an offset has no meaning after an edit that changes the ranks.
- **An ambient model with no mode.** A stored position made the diagram manual, and a diagram with no position was automatic. This needs no switch. But an empty diagram, or a diagram with no drawing yet, has no position, so Manual did nothing on it and showed an error. A person expects Manual to switch to the manual mode. Thus the layout now stores the mode (2026-11-27), and a position still gives the mode for an older file.
- **The layout in the library metadata on the desktop.** The metadata already holds the hidden elements. But the positions are the work of the person, and that work must be a file that the person owns, next to the diagram (ADR 0003 has the same rule for a board). A rename or a move of a file outside the app also loses its metadata.

## Consequences

- An arrow with bend points does not go around the other nodes, and Fit does not see a bend outside the box of the nodes.
- A bend point of an arrow with a port ends on the shape of the node, not on the port.
- A diagram with a file can have one more file next to it. A rename of the diagram in the app moves the side file. A rename or a move by a different tool (Finder, `mv`) does not, and the diagram then opens with no layout.
- The app reads the side file through the shell when the view opens, and the read ends after the open. The view holds its first drawing until the read ends, also when the read finds no side file or fails. Thus the first drawing of a diagram with a layout shows its stored positions, with no automatic layout before them. A shell that does not reply in one second does not stop the drawing: the view then draws the automatic layout, and the late read moves the nodes. The late read is not a step of the history. Each snapshot of the history that still holds the layout of the open gets the read layout too, also after edits of the source before the read. Thus no undo or redo brings back the empty layout from before the read. The read is the source of the layout and of its revision. The view does not take the copy of the side file that the home page keeps for the thumbnails, because that copy can be older than the file.
- The app does not follow a change of the side file by a different tool while the view is open. A save then finds the change, and the view shows the choice of "Save".
- The thumbnail of a diagram draws as the view draws it, in the manual mode and in the automatic mode. The card parses the source, and it draws `toVisibleGraph` of the graph: the theme of the view, with no hidden element and with the collapsed groups. The renderer comes from the rule of the view (`DiagramLanguages.rendererFor`). Thus a Mermaid flowchart in the manual mode draws with Graphviz, and a selected renderer wins. Graphviz draws with the function of the view (`GraphvizRenderer.drawGraph`), with the positions and the bends of a manual layout. Mermaid draws its source when nothing is hidden or collapsed, as in the view. A kind of diagram with no graph draws from its source. The cache key holds the source, the hidden elements, the collapsed groups, the selected renderer, the manual layout, and a version mark. Thus a card from an older build draws again one time. The version mark is `thumb-v3` since the nested group boxes, the computed places, the empty groups and the labels of bent arrows. A DOT card now has two layouts of Graphviz on its first draw: one for the parse and one for the drawing. On the desktop, the home page reads the side file each time that it reads the file. An image with a path relative to the diagram (in `<base name>.assets/`) comes from the shell (`local_image`), as in the view. The card waits for the answers of the shell before it draws, and the cache key holds each loaded image (its path, its URL and its size). Thus no cache keeps a drawing with no image for an image that loads. An image that the shell refuses draws as the view draws it then. The cache keeps the relative image paths of each source, so a card from the cache asks the shell for its images and does not parse its source again.
- The API is on the viewer state: `placeNodes` and `moveNodesBy` for a drag (part 2), `layoutPointAt`, `newNodePlaceNow` and `setGraphWithPlaces` for a new node at a point (part 3), and `activeBends`, `setArrowBends`, `removeBend`, `resetArrowRoutes`, `selectBend`, `deleteSelectedBend` and `clearSelectedBend` for bend points (part 4), with `DiagramLayout.arrows` by the key of `FreeLayout.arrowKeys`.
