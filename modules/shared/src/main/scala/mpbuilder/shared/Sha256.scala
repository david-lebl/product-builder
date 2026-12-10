package mpbuilder.shared

import zio.prelude.Validation

/** A lowercase hex SHA-256 digest (64 characters). */
opaque type Sha256Digest = String
object Sha256Digest:
  private val Pattern = "^[0-9a-f]{64}$".r

  def apply(raw: String): Validation[String, Sha256Digest] =
    val normalized = raw.trim.toLowerCase
    if Pattern.matches(normalized) then Validation.succeed(normalized)
    else Validation.fail(s"Invalid SHA-256 digest: '$raw'")

  def unsafe(raw: String): Sha256Digest = raw

  extension (d: Sha256Digest) def value: String = d

  given CanEqual[Sha256Digest, Sha256Digest] = CanEqual.derived

/** Pure, cross-platform (JVM + Scala.js) SHA-256 (FIPS 180-4).
  *
  * Scala.js has no `java.security.MessageDigest`, so blob checksums use this. [[Sha256.State]] is an immutable,
  * incremental hasher: streamed uploads fold their chunks into it (`state.update(bytes)`) without ever holding the
  * whole file.
  */
object Sha256:

  private val K: Array[Int] = Array(
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98,
    0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786,
    0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8,
    0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
    0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819,
    0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a,
    0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
    0xc67178f2
  )

  private val InitialHash: IArray[Int] =
    IArray(0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19)

  /** Immutable incremental SHA-256 state: the chaining value, the bytes of an incomplete block and the total length.
    * `update` never mutates the receiver (it works on private copies), so a `State` can be shared and folded freely.
    */
  final class State private[Sha256] (private[Sha256] val hash: IArray[Int], pending: IArray[Byte], val length: Long):

    def update(bytes: Array[Byte]): State = update(bytes, 0, bytes.length)

    def update(bytes: Array[Byte], offset: Int, len: Int): State =
      if len <= 0 then this
      else
        val h     = java.util.Arrays.copyOf(hash.asInstanceOf[Array[Int]], 8)
        val block = new Array[Byte](64)
        val w     = new Array[Int](64)
        var fill  = pending.length
        var i     = 0
        while i < fill do
          block(i) = pending(i)
          i += 1
        var pos = offset
        val end = offset + len
        while pos < end do
          val n = math.min(64 - fill, end - pos)
          System.arraycopy(bytes, pos, block, fill, n)
          fill += n
          pos += n
          if fill == 64 then
            compress(h, block, w)
            fill = 0
        State(IArray.unsafeFromArray(h), IArray.unsafeFromArray(java.util.Arrays.copyOf(block, fill)), length + len)

    /** The digest of every byte folded in so far (the state itself stays usable). */
    def digest: Sha256Digest =
      val bitLen  = length * 8L
      val padLen  = (if pending.length < 56 then 56 else 120) - pending.length
      val padding = new Array[Byte](padLen + 8)
      padding(0) = 0x80.toByte
      var i = 0
      while i < 8 do
        padding(padLen + 7 - i) = ((bitLen >>> (8 * i)) & 0xff).toByte
        i += 1
      val finalState = update(padding)
      val chars      = "0123456789abcdef"
      val sb         = new StringBuilder(64)
      finalState.hash.foreach { word =>
        var shift = 28
        while shift >= 0 do
          sb.append(chars.charAt((word >>> shift) & 0x0f))
          shift -= 4
      }
      Sha256Digest.unsafe(sb.toString)

  val empty: State = State(InitialHash, IArray.empty[Byte], 0L)

  def digest(input: Array[Byte]): Sha256Digest = empty.update(input).digest

  /** Hex digest of `input` (kept as plain `String` for non-blob callers such as migration checksums). */
  def hex(input: Array[Byte]): String = digest(input).value

  /** One SHA-256 compression round over `block` (64 bytes) into `h` (mutated; callers own both arrays). */
  private def compress(h: Array[Int], block: Array[Byte], w: Array[Int]): Unit =
    var j = 0
    while j < 16 do
      val b = j * 4
      w(j) =
        ((block(b) & 0xff) << 24) | ((block(b + 1) & 0xff) << 16) | ((block(b + 2) & 0xff) << 8) | (block(b + 3) & 0xff)
      j += 1
    while j < 64 do
      val s0 = Integer.rotateRight(w(j - 15), 7) ^ Integer.rotateRight(w(j - 15), 18) ^ (w(j - 15) >>> 3)
      val s1 = Integer.rotateRight(w(j - 2), 17) ^ Integer.rotateRight(w(j - 2), 19) ^ (w(j - 2) >>> 10)
      w(j) = w(j - 16) + s0 + w(j - 7) + s1
      j += 1

    var a = h(0); var b = h(1); var c = h(2); var d  = h(3)
    var e = h(4); var f = h(5); var g = h(6); var hh = h(7)
    var t = 0
    while t < 64 do
      val s1    = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25)
      val ch    = (e & f) ^ (~e & g)
      val temp1 = hh + s1 + ch + K(t) + w(t)
      val s0    = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22)
      val maj   = (a & b) ^ (a & c) ^ (b & c)
      val temp2 = s0 + maj
      hh = g; g = f; f = e; e = d + temp1
      d = c; c = b; b = a; a = temp1 + temp2
      t += 1

    h(0) += a; h(1) += b; h(2) += c; h(3) += d
    h(4) += e; h(5) += f; h(6) += g; h(7) += hh
