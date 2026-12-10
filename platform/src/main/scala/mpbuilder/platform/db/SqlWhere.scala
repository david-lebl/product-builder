package mpbuilder.platform
package db

import com.augustnagro.magnum.*

/** SQL fragment helpers: raw text, concatenation and dynamic `WHERE` clauses for repository search filters. Every value
  * is bound as a parameter; only the column expressions (trusted constants from the adapter) are spliced into the SQL.
  */
object Frags:

  /** Trusted SQL text without parameters. */
  def lit(sql: String): Frag = Frag(sql, Nil, FragWriter.empty)

  val empty: Frag = lit("")

  extension (a: Frag)
    def ++(b: Frag): Frag =
      Frag(a.sqlString + b.sqlString, a.params ++ b.params, (ps, pos) => b.writer.write(ps, a.writer.write(ps, pos)))

object SqlWhere:
  import Frags.*

  /** ` WHERE c1 AND c2 …`, or nothing when there are no conditions. */
  def apply(conditions: Seq[Frag]): Frag =
    joined(conditions, " AND ").fold(Frags.empty)(lit(" WHERE ") ++ _)

  /** `(c1 OR c2 …)`; `conditions` must not be empty. */
  def anyOf(conditions: Seq[Frag]): Frag =
    lit("(") ++ joined(conditions, " OR ").getOrElse(lit("FALSE")) ++ lit(")")

  /** `strpos(lower(<expr>), needle) > 0`: a case-insensitive substring match against an already lower-cased
    * needle. Unlike `LIKE`/`ILIKE`, `%` and `_` in the needle need no escaping. A `NULL` expression never matches.
    */
  def contains(expr: String, lowerNeedle: String): Frag =
    lit(s"strpos(lower($expr), ") ++ sql"$lowerNeedle" ++ lit(") > 0")

  /** [[contains]] against any of `exprs`. */
  def containsAny(lowerNeedle: String, exprs: String*): Frag =
    anyOf(exprs.map(contains(_, lowerNeedle)))

  private def joined(conditions: Seq[Frag], sep: String): Option[Frag] =
    conditions.reduceLeftOption((a, b) => a ++ lit(sep) ++ b)
