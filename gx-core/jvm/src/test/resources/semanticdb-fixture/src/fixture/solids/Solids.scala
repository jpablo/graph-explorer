package fixture.solids

// The source of the SemanticDB test fixture (see ../../../README.md). sbt does
// not compile this file: it is a test resource.

import fixture.shapes.{Named, Square}

/** A class with a parent in a different package. */
class Cube extends Square

/** A class with two parents in a different package, and an inner class. */
class Sphere extends Named:
  class Pole extends Named
