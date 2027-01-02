package org.jpablo.graphexplorer.viewer.state

/** The last value of the pure function `compute`, whose inputs are large immutable values.
  *
  * A call computes the value again only when an input is not the same object as at the last call. The comparison is by
  * reference, so it is cheap. An equal copy of an input costs one more computation, and it does not give a wrong value.
  *
  * `compute` gets its inputs only from the key, so it cannot depend on a value that the key does not have. Each input is
  * an `AnyRef`: a value class (`ElementIds`) gets a new box at each call, and then no two calls have the same input.
  */
private[state] final class LastValue[I <: NonEmptyTuple, A](compute: I => A)(using Tuple.Union[I] <:< AnyRef):

  private var last = Option.empty[(I, A)]

  def apply(inputs: I): A =
    last match
      case Some((seen, value)) if sameObjects(seen, inputs) => value
      case _ =>
        val value = compute(inputs)
        last = Some((inputs, value))
        value

  private def sameObjects(a: I, b: I): Boolean =
    a.productIterator.zip(b.productIterator).forall((x, y) => x.asInstanceOf[AnyRef] eq y.asInstanceOf[AnyRef])

end LastValue
