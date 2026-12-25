package mpbuilder.rustfixtures

import zio.{Chunk, NonEmptyChunk}

import scala.deriving.Mirror
import scala.util.control.NoStackTrace

/** Generates small sample values of a type, **one or more per case** of every enum / sealed trait, so the golden
  * fixtures cover each wire shape even where the showcase scenario never produces it.
  *
  * Products take up to [[Sample.MaxPerProduct]] variants, cycling through their fields' variants (so `Option` fields
  * are `Some` in one sample and `None` in the next, collections non-empty then empty). Recursive types are bounded:
  * a type may nest itself at most once (deeper attempts fail and the case is skipped).
  */
trait Sample[A]:
  def gen(): List[A]

object Sample extends LowPrioritySamples:

  val MaxPerProduct = 3
  val MaxPerCase    = 2
  val MaxElements   = 2

  /** A case or product that cannot be built here (too deep, or rejected by its constructor). */
  final class NoSample(msg: String) extends RuntimeException(msg) with NoStackTrace

  /** Skipped cases, for the report: `Type.Case: reason`. */
  val skipped: scala.collection.mutable.LinkedHashSet[String] = scala.collection.mutable.LinkedHashSet.empty

  def of[A](values: A*): Sample[A] = () => values.toList

  /** Guards against unbounded recursion: an instance may be active at most twice on the stack. */
  private abstract class Guarded[A](label: String) extends Sample[A]:
    private var active = 0
    protected def compute(): List[A]
    final def gen(): List[A] =
      if active >= 2 then throw new NoSample(s"$label: recursion bound")
      active += 1
      try compute()
      finally active -= 1

  // ── Derivation ─────────────────────────────────────────────────────────────

  inline def derived[A](using inline m: Mirror.Of[A]): Sample[A] =
    inline m match
      case s: Mirror.SumOf[A] =>
        sumOf[A](
          scala.compiletime.constValue[s.MirroredLabel],
          scala.compiletime.constValueTuple[s.MirroredElemLabels].toList.map(_.toString),
          scala.compiletime.summonInline[Samples[s.MirroredElemTypes]].instances.asInstanceOf[List[() => Sample[A]]]
        )
      case p: Mirror.ProductOf[A] =>
        productOf[A](
          scala.compiletime.constValue[p.MirroredLabel],
          scala.compiletime.summonInline[Samples[p.MirroredElemTypes]].instances,
          p
        )

  private def sumOf[A](label: String, cases: List[String], elems: List[() => Sample[A]]): Sample[A] =
    new Guarded[A](label):
      private lazy val resolved        = elems.map(_())
      protected def compute(): List[A] =
        val all = resolved.zip(cases).flatMap { (s, c) =>
          try s.gen().take(MaxPerCase)
          catch
            case e: NoSample =>
              skipped += s"$label.$c: ${e.getMessage}"
              Nil
        }
        if all.isEmpty then throw new NoSample(s"$label: no case could be built") else all

  private def productOf[A](label: String, elems: List[() => Sample[?]], m: Mirror.ProductOf[A]): Sample[A] =
    new Guarded[A](label):
      private lazy val resolved        = elems.map(_())
      protected def compute(): List[A] =
        val fields = resolved.map(_.gen())
        if fields.exists(_.isEmpty) then throw new NoSample(s"$label: a field has no sample")
        val n     = if fields.isEmpty then 1 else fields.map(_.size).max.min(MaxPerProduct)
        val built = (0 until n).toList.flatMap { i =>
          val values = fields.map(f => f(i % f.size).asInstanceOf[AnyRef]).toArray
          try Some(m.fromProduct(Tuple.fromArray(values)))
          catch
            case e: NoSample         => throw e
            case e: RuntimeException =>
              skipped += s"$label: constructor rejected sample #$i (${e.getMessage})"
              None
        }
        if built.isEmpty then throw new NoSample(s"$label: constructor rejected every sample") else built

  // ── Collections ────────────────────────────────────────────────────────────

  given listSample[A](using s: => Sample[A]): Sample[List[A]] = () => List(s.gen().take(MaxElements), Nil)

  given vectorSample[A](using s: => Sample[A]): Sample[Vector[A]] = () =>
    List(s.gen().take(MaxElements).toVector, Vector.empty)

  given seqSample[A](using s: => Sample[A]): Sample[Seq[A]] = () => List(s.gen().take(MaxElements), Nil)

  given chunkSample[A](using s: => Sample[A]): Sample[Chunk[A]] = () =>
    List(Chunk.fromIterable(s.gen().take(MaxElements)), Chunk.empty)

  given setSample[A](using s: => Sample[A]): Sample[Set[A]] = () => List(s.gen().take(MaxElements).toSet, Set.empty)

  given optionSample[A](using s: => Sample[A]): Sample[Option[A]] = () =>
    try
      s.gen().take(MaxElements) match
        case Nil       => List(None)
        case a :: rest => (Some(a) :: None :: rest.map(Some(_)))
    catch case _: NoSample => List(None)

  given mapSample[K, V](using k: => Sample[K], v: => Sample[V]): Sample[Map[K, V]] = () =>
    val keys   = k.gen().distinct.take(MaxElements)
    val values = v.gen()
    List(keys.zipWithIndex.map((key, i) => key -> values(i % values.size)).toMap, Map.empty)

  given nonEmptyChunkSample[A](using s: => Sample[A]): Sample[NonEmptyChunk[A]] = () =>
    s.gen().take(MaxElements) match
      case Nil       => throw new NoSample("NonEmptyChunk: no element")
      case a :: rest => List(NonEmptyChunk(a, rest*), NonEmptyChunk.single(a))

  // ── Primitives ─────────────────────────────────────────────────────────────

  given Sample[String]            = of("Příliš žluťoučký kůň \"úpěl\"", "plain text")
  given Sample[Int]               = of(2, 1)
  given Sample[Long]              = of(1024L, 7L)
  given Sample[Double]            = of(12.5, 0.25)
  given Sample[Boolean]           = of(true, false)
  given Sample[BigDecimal]        = of(BigDecimal("12.50"), BigDecimal("0.0425"), BigDecimal("100"), BigDecimal("-3.5"))
  given Sample[java.time.Instant] =
    of(java.time.Instant.parse("2025-06-15T12:00:00Z"), java.time.Instant.parse("2025-06-15T12:34:56.789Z"))
  given Sample[java.time.LocalDate] = of(java.time.LocalDate.parse("2025-06-15"))
  given Sample[java.time.LocalTime] = of(java.time.LocalTime.parse("08:00"), java.time.LocalTime.parse("17:30:15"))
  given Sample[java.time.DayOfWeek] = of(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.FRIDAY)
end Sample

/** Derives a [[Sample]] for any case class / enum / sealed trait lacking an explicit given (lowest priority). */
trait LowPrioritySamples:
  inline given autoDerived[A](using m: Mirror.Of[A]): Sample[A] = Sample.derived[A]

/** The element samples of a product's fields / a sum's cases (resolved by implicit search, not inline recursion). */
trait Samples[T <: Tuple]:
  def instances: List[() => Sample[?]]

object Samples:
  given emptySamples: Samples[EmptyTuple] = new Samples[EmptyTuple]:
    def instances: List[() => Sample[?]] = Nil

  given consSamples[H, T <: Tuple](using h: => Sample[H], t: Samples[T]): Samples[H *: T] = new Samples[H *: T]:
    def instances: List[() => Sample[?]] = (() => h) :: t.instances
