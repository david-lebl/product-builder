package mpbuilder.platform
package db

import kyo.*

/** Builds dynamic `WHERE` clauses for repository search filters. Every value is bound as a parameter; only
  * the column expressions (trusted constants from the adapter) are spliced into the SQL text.
  */
object SqlWhere:

  /** ` WHERE c1 AND c2 …`, or nothing when there are no conditions. */
  def apply(conditions: Seq[Sql.Fragment[Any]])(using Frame): Sql.Fragment[Any] =
    joined(conditions, " AND ").fold(Sql.Fragment.empty[Any])(Sql.Fragment.lit[Any](" WHERE ") ++ _)

  /** `(c1 OR c2 …)`; `conditions` must not be empty. */
  def anyOf(conditions: Seq[Sql.Fragment[Any]])(using Frame): Sql.Fragment[Any] =
    Sql.Fragment.lit[Any]("(") ++ joined(conditions, " OR ").getOrElse(Sql.Fragment.lit[Any]("FALSE")) ++
      Sql.Fragment.lit[Any](")")

  /** `strpos(lower(<expr>), needle) > 0`: a case-insensitive substring match against an already lower-cased
    * needle. Unlike `LIKE`/`ILIKE`, `%` and `_` in the needle need no escaping. A `NULL` expression never matches.
    */
  def contains(expr: String, lowerNeedle: String)(using Frame): Sql.Fragment[Any] =
    Sql.Fragment.lit[Any](s"strpos(lower($expr), ") ++ sql"$lowerNeedle" ++ Sql.Fragment.lit[Any](") > 0")

  /** [[contains]] against any of `exprs`. */
  def containsAny(lowerNeedle: String, exprs: String*)(using Frame): Sql.Fragment[Any] =
    anyOf(exprs.map(contains(_, lowerNeedle)))

  private def joined(conditions: Seq[Sql.Fragment[Any]], sep: String)(using Frame): Option[Sql.Fragment[Any]] =
    conditions.reduceLeftOption((a, b) => a ++ Sql.Fragment.lit[Any](sep) ++ b)
