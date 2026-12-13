package mpbuilder.platform
package db

import doobie.*
import doobie.implicits.*

/** Builds dynamic `WHERE` clauses for repository search filters. Every value is bound as a parameter; only
  * the column expressions (trusted constants from the adapter) are spliced into the SQL text.
  */
object SqlWhere:

  /** ` WHERE c1 AND c2 …`, or nothing when there are no conditions. */
  def apply(conditions: Seq[Fragment]): Fragment =
    joined(conditions, " AND ").fold(Fragment.empty)(Fragment.const0(" WHERE ") ++ _)

  /** `(c1 OR c2 …)`; `conditions` must not be empty. */
  def anyOf(conditions: Seq[Fragment]): Fragment =
    Fragment.const0("(") ++ joined(conditions, " OR ").getOrElse(Fragment.const0("FALSE")) ++ Fragment.const0(")")

  /** `strpos(lower(<expr>), needle) > 0`: a case-insensitive substring match against an already lower-cased
    * needle. Unlike `LIKE`/`ILIKE`, `%` and `_` in the needle need no escaping. A `NULL` expression never matches.
    */
  def contains(expr: String, lowerNeedle: String): Fragment =
    Fragment.const0(s"strpos(lower($expr), ") ++ fr0"$lowerNeedle" ++ Fragment.const0(") > 0")

  /** [[contains]] against any of `exprs`. */
  def containsAny(lowerNeedle: String, exprs: String*): Fragment =
    anyOf(exprs.map(contains(_, lowerNeedle)))

  private def joined(conditions: Seq[Fragment], sep: String): Option[Fragment] =
    conditions.reduceLeftOption((a, b) => a ++ Fragment.const0(sep) ++ b)
