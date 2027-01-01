package org.jpablo.graphexplorer.graphviz.layout

/** One node on the path of a depth-first walk, and the position `i` in the list of its items. The C code calls itself
  * for each node of the path. Here the walk is a loop over a stack of frames, because a path can be as long as the
  * graph, and the call stack of a Web Worker is small.
  *
  * `items` can be a live list: a walk that changes the list sees the change, as in C.
  */
private[layout] final class DfsFrame[A, B](val node: A, val items: collection.IndexedSeq[B]):
  var i = 0
