package mpbuilder.ui.kit.components

/** Search in short texts: ignores case and diacritics, and tells what to highlight. */
object TextMatch:

  private val diacritics: Map[Char, Char] =
    List(
      "aáàâäãåā",
      "cčćç",
      "dď",
      "eéèêëěē",
      "iíìîïī",
      "lľĺł",
      "nňńñ",
      "oóòôöõő",
      "rřŕ",
      "sšś",
      "tť",
      "uúùûüůűū",
      "yýÿ",
      "zžźż",
      "2²",
      "3³"
    ).flatMap(group => group.tail.map(_ -> group.head)).toMap

  /** Lower-cases and strips diacritics **char-for-char**, so indices into the folded string map back 1:1. */
  def fold(s: String): String =
    s.map { ch =>
      val lc = Character.toLowerCase(ch)
      diacritics.getOrElse(lc, lc)
    }

  /** Splits `text` into (segment, isMatch) runs for every (diacritic/case-insensitive) occurrence of any term. */
  def highlightSegments(text: String, terms: List[String]): List[(String, Boolean)] =
    val folded  = fold(text)
    val needles = terms.map(fold).filter(_.nonEmpty).distinct
    val marks   = Array.fill(text.length)(false)
    needles.foreach { n =>
      var from = folded.indexOf(n)
      while from >= 0 do
        (from until (from + n.length)).foreach(marks(_) = true)
        from = folded.indexOf(n, from + 1)
    }
    if text.isEmpty then Nil
    else
      val out   = List.newBuilder[(String, Boolean)]
      var start = 0
      (1 to text.length).foreach { i =>
        if i == text.length || marks(i) != marks(start) then
          out += (text.substring(start, i) -> marks(start))
          start = i
      }
      out.result()

  /** The words of a query; all of them must match. */
  def terms(query: String): List[String] = query.trim.split("\\s+").toList.filter(_.nonEmpty)

  /** Whether `text` contains every word of `query`. */
  def matches(text: String, query: String): Boolean =
    val folded = fold(text)
    terms(fold(query)).forall(folded.contains)
end TextMatch
