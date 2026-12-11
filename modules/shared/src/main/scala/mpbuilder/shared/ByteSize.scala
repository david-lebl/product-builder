package mpbuilder.shared

/** A non-negative number of bytes (upload limits, part sizes, stored object sizes). */
opaque type ByteSize = Long

object ByteSize:

  val Zero: ByteSize = 0L

  /** Negative values are clamped to [[Zero]]. */
  def fromBytes(value: Long): ByteSize = if value <= 0 then Zero else value

  private def ofUnit(value: Long, unit: Long): ByteSize =
    if value <= 0 then Zero
    else if value > Long.MaxValue / unit then Long.MaxValue
    else value * unit

  private val binaryUnits: List[(Long, String)] =
    List((1L << 40) -> "tib", (1L << 30) -> "gib", (1L << 20) -> "mib", (1L << 10) -> "kib")

  extension (self: ByteSize)
    def toBytes: Long = self

    infix def >=(that: ByteSize): Boolean = self >= that
    infix def <=(that: ByteSize): Boolean = self <= that
    infix def >(that: ByteSize): Boolean  = self > that
    infix def <(that: ByteSize): Boolean  = self < that

    infix def +(that: ByteSize): ByteSize =
      val sum = self + that
      if sum >= 0 then sum else Long.MaxValue

    infix def -(that: ByteSize): ByteSize = fromBytes(self - that)

    def max(that: ByteSize): ByteSize = math.max(self, that)
    def min(that: ByteSize): ByteSize = math.min(self, that)

    /** The coarsest lossless binary unit: `"64.mib"`, `"1.gib"`, `"1000.bytes"`, `"ByteSize.Zero"`. */
    def show: String =
      if self == 0L then "ByteSize.Zero"
      else
        binaryUnits.find((unit, _) => self % unit == 0) match
          case Some((unit, name)) => s"${self / unit}.$name"
          case None               => s"$self.bytes"

  given Ordering[ByteSize]           = Ordering.Long
  given CanEqual[ByteSize, ByteSize] = CanEqual.derived

  private[shared] def unit(value: Long, unitBytes: Long): ByteSize = ofUnit(value, unitBytes)

/** `5.mib`, `64.kib`, `100.bytes`. */
extension (value: Long)
  def bytes: ByteSize = ByteSize.fromBytes(value)
  def kib: ByteSize   = ByteSize.unit(value, 1L << 10)
  def mib: ByteSize   = ByteSize.unit(value, 1L << 20)
  def gib: ByteSize   = ByteSize.unit(value, 1L << 30)

extension (value: Int)
  def bytes: ByteSize = ByteSize.fromBytes(value.toLong)
  def kib: ByteSize   = ByteSize.unit(value.toLong, 1L << 10)
  def mib: ByteSize   = ByteSize.unit(value.toLong, 1L << 20)
  def gib: ByteSize   = ByteSize.unit(value.toLong, 1L << 30)
