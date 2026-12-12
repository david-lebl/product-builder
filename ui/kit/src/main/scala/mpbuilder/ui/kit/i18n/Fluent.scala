package mpbuilder.ui.kit.i18n

/** The flat, interpolation-only subset of Fluent (`.ftl`) the UI bundles use.
  *
  * A bundle is `id = pattern` messages; indented continuation lines join the previous line with a single space;
  * comments (`#`) and blank lines end a message. Within a pattern only `{ $name }` placeholders are recognized — any
  * other brace stays literal text. A value-less message is absent, and a missing key renders as `‹key›`, never as a
  * silent fallback to another locale.
  */
object Fluent:

  /** One segment of a message pattern: literal text or a variable reference. */
  enum Part derives CanEqual:
    case Literal(text: String)
    case VarRef(name: String)

  /** A parsed message. A reference with no matching argument renders as `{$name}`, so it shows. */
  final case class Message(parts: Vector[Part]):
    def render(args: Map[String, String]): String =
      val sb = new StringBuilder
      parts.foreach {
        case Part.Literal(text) => sb.append(text)
        case Part.VarRef(name)  => sb.append(args.getOrElse(name, s"{$$$name}"))
      }
      sb.toString

  /** One locale's messages. */
  final case class Bundle(messages: Map[String, Message]):
    def format(key: String, args: Map[String, String]): String =
      messages.get(key).fold(s"$MissOpen$key$MissClose")(_.render(args))

  val MissOpen: String  = "‹"
  val MissClose: String = "›"

  private val KeyLine = "^([A-Za-z][A-Za-z0-9_-]*)[ \\t]*=[ \\t]*(.*)$".r

  /** Parses an FTL source; lines outside the subset end the current message and are reported in `ignored`. */
  def parse(ftl: String): (Bundle, List[String]) =
    var key: Option[String] = None
    var buf                 = ""
    val done                = Map.newBuilder[String, Message]
    val ignored             = List.newBuilder[String]
    def flush(): Unit       =
      key.foreach(k => if buf.trim.nonEmpty then done += k -> Message(parsePattern(buf)))
      key = None
      buf = ""
    ftl.linesIterator.zipWithIndex.foreach { (line, index) =>
      if line.isBlank || line.trim.startsWith("#") then flush()
      else
        line match
          case KeyLine(k, value) =>
            flush()
            key = Some(k)
            buf = value
          case _ if key.isDefined && (line.startsWith(" ") || line.startsWith("\t")) =>
            buf = s"$buf ${line.trim}"
          case _ =>
            flush()
            ignored += s"${index + 1}: ${line.trim}"
    }
    flush()
    (Bundle(done.result()), ignored.result())

  private def parsePattern(raw: String): Vector[Part] =
    @annotation.tailrec
    def loop(i: Int, acc: Vector[Part]): Vector[Part] =
      if i >= raw.length then acc
      else
        val open = raw.indexOf('{', i)
        if open < 0 then acc :+ Part.Literal(raw.substring(i))
        else
          val close = raw.indexOf('}', open)
          if close < 0 then acc :+ Part.Literal(raw.substring(i))
          else
            val inner = raw.substring(open + 1, close).trim
            if inner.startsWith("$") && isIdent(inner.drop(1)) then
              val lit = if open > i then Vector(Part.Literal(raw.substring(i, open))) else Vector.empty
              loop(close + 1, (acc ++ lit) :+ Part.VarRef(inner.drop(1)))
            else loop(open + 1, acc :+ Part.Literal(raw.substring(i, open + 1)))
    loop(0, Vector.empty)

  private def isIdent(s: String): Boolean =
    s.nonEmpty && s.head.isLetter && s.forall(c => c.isLetterOrDigit || c == '_' || c == '-')
end Fluent
