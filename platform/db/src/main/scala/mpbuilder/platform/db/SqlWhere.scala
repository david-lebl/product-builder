package mpbuilder.platform
package db

import skunk.*
import skunk.codec.all.text
import skunk.implicits.*

/** Builds dynamic `WHERE` clauses for repository search filters over Skunk [[AppliedFragment]]s. Every value is
  * bound as a parameter; only the column expressions (trusted constants from the adapter) are spliced into the SQL text.
  */
object SqlWhere:

  /** ` WHERE c1 AND c2 …`, or empty when there are no conditions. */
  def apply(conditions: Seq[AppliedFragment]): AppliedFragment =
    joined(conditions, " AND ").fold(AppliedFragment.empty)(sql" WHERE "(Void) |+| _)

  /** `(c1 OR c2 …)`; returns `(FALSE)` when empty. */
  def anyOf(conditions: Seq[AppliedFragment]): AppliedFragment =
    val inner = joined(conditions, " OR ").getOrElse(sql"FALSE"(Void))
    sql"("(Void) |+| inner |+| sql")"(Void)

  /** `strpos(lower(<expr>), needle) > 0`: a case-insensitive substring match against an already lower-cased
    * needle. Unlike `LIKE`/`ILIKE`, `%` and `_` in the needle need no escaping. A `NULL` expression never matches.
    */
  def contains(expr: String, lowerNeedle: String): AppliedFragment =
    sql"strpos(lower(#$expr), $text) > 0"(lowerNeedle)

  /** [[contains]] against any of `exprs`. */
  def containsAny(lowerNeedle: String, exprs: String*): AppliedFragment =
    anyOf(exprs.map(contains(_, lowerNeedle)))

  private def joined(conditions: Seq[AppliedFragment], sep: String): Option[AppliedFragment] =
    conditions.reduceLeftOption((a, b) => a |+| sql"#$sep"(Void) |+| b)
