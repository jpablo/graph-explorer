package org.jpablo.graphexplorer.library

import org.jpablo.graphexplorer.viewer.models.DiagramId

/** The library of the test page. */
object LibraryFixture:

  /** Remove each diagram and each board. The storage of the test page keeps the objects of the earlier tests.
    *
    * An earlier test can also clear the storage and not tell the library. The two lists then still show the old objects.
    * A removal writes a list, and the library reads it again. Thus the last removal is of an object that does not exist.
    */
  def clear(): Unit =
    val absent = "absent"
    (Library.indexNow().diagrams.map(_.id) :+ DiagramId(absent)).foreach(Library.deleteDiagram)
    (BrowserBoards.indexNow().boards.map(_.id) :+ absent).foreach(Library.deleteBoard)
