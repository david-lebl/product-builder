//! SQL fragment helpers (Scala `SqlWhere.scala`: `Frags` + `SqlWhere`): raw text, concatenation and dynamic `WHERE`
//! clauses for repository search filters, rendered into a sqlx [`QueryBuilder`]. Every value is bound as a
//! parameter; only the column expressions (trusted constants from the adapter) are spliced into the SQL.

use std::ops::{Add, AddAssign};

use sqlx::{Encode, Postgres, QueryBuilder, Type};

type BindFn<'a> = Box<dyn FnOnce(&mut QueryBuilder<'a, Postgres>) + Send + 'a>;

enum Part<'a> {
    Sql(String),
    Bind(BindFn<'a>),
}

/// A piece of SQL with bound parameters (Magnum `Frag`). Combine with `+`, render with [`Frag::push_to`] or
/// [`Frag::into_builder`]:
/// ```ignore
/// let mut conditions = vec![Frag::lit("status = ") + Frag::bind(status)];
/// if let Some(needle) = needle { conditions.push(SqlWhere::contains_any(&needle, &["order_number", "customer_name"])) }
/// let mut qb = (Frag::lit("SELECT * FROM ordering.orders") + SqlWhere::all(conditions)
///     + Frag::lit(" ORDER BY placed_at DESC")).into_builder();
/// let rows = qb.build_query_as::<OrderRow>().fetch_all(c).await?;
/// ```
#[derive(Default)]
pub struct Frag<'a> {
    parts: Vec<Part<'a>>,
}

impl<'a> Frag<'a> {
    /// Trusted SQL text without parameters.
    pub fn lit(sql: impl Into<String>) -> Self {
        Frag {
            parts: vec![Part::Sql(sql.into())],
        }
    }

    pub fn empty() -> Self {
        Frag { parts: Vec::new() }
    }

    /// One bound parameter (`$n`).
    pub fn bind<T>(value: T) -> Self
    where
        T: 'a + Encode<'a, Postgres> + Type<Postgres> + Send,
    {
        Frag {
            parts: vec![Part::Bind(Box::new(
                move |qb: &mut QueryBuilder<'a, Postgres>| {
                    qb.push_bind(value);
                },
            ))],
        }
    }

    pub fn is_empty(&self) -> bool {
        self.parts
            .iter()
            .all(|p| matches!(p, Part::Sql(s) if s.is_empty()))
    }

    /// Appends this fragment to `qb` (text pushed, parameters bound in order).
    pub fn push_to(self, qb: &mut QueryBuilder<'a, Postgres>) {
        for part in self.parts {
            match part {
                Part::Sql(sql) => {
                    qb.push(sql);
                }
                Part::Bind(bind) => bind(qb),
            }
        }
    }

    /// A new query builder holding this fragment.
    pub fn into_builder(self) -> QueryBuilder<'a, Postgres> {
        let mut qb = QueryBuilder::new("");
        self.push_to(&mut qb);
        qb
    }

    /// `a ++ sep ++ b ++ sep ++ …`, or `None` when there are no fragments.
    pub fn joined(fragments: impl IntoIterator<Item = Frag<'a>>, sep: &str) -> Option<Frag<'a>> {
        fragments.into_iter().reduce(|a, b| a + Frag::lit(sep) + b)
    }
}

impl<'a> Add for Frag<'a> {
    type Output = Frag<'a>;
    fn add(mut self, rhs: Frag<'a>) -> Frag<'a> {
        self.parts.extend(rhs.parts);
        self
    }
}

impl<'a> AddAssign for Frag<'a> {
    fn add_assign(&mut self, rhs: Frag<'a>) {
        self.parts.extend(rhs.parts);
    }
}

/// Dynamic `WHERE` clauses (Scala `SqlWhere`).
pub struct SqlWhere;

impl SqlWhere {
    /// ` WHERE c1 AND c2 …`, or nothing when there are no conditions (Scala `SqlWhere(conditions)`).
    pub fn all<'a>(conditions: impl IntoIterator<Item = Frag<'a>>) -> Frag<'a> {
        match Frag::joined(conditions, " AND ") {
            Some(joined) => Frag::lit(" WHERE ") + joined,
            None => Frag::empty(),
        }
    }

    /// `(c1 OR c2 …)`; `(FALSE)` when there are no conditions.
    pub fn any_of<'a>(conditions: impl IntoIterator<Item = Frag<'a>>) -> Frag<'a> {
        Frag::lit("(")
            + Frag::joined(conditions, " OR ").unwrap_or_else(|| Frag::lit("FALSE"))
            + Frag::lit(")")
    }

    /// `strpos(lower(<expr>), needle) > 0`: a case-insensitive substring match against an already lower-cased
    /// needle. Unlike `LIKE`/`ILIKE`, `%` and `_` in the needle need no escaping. A `NULL` expression never matches.
    pub fn contains<'a>(expr: &str, lower_needle: &str) -> Frag<'a> {
        Frag::lit(format!("strpos(lower({expr}), "))
            + Frag::bind(lower_needle.to_string())
            + Frag::lit(") > 0")
    }

    /// [`SqlWhere::contains`] against any of `exprs`.
    pub fn contains_any<'a>(lower_needle: &str, exprs: &[&str]) -> Frag<'a> {
        SqlWhere::any_of(exprs.iter().map(|e| SqlWhere::contains(e, lower_needle)))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn renders_where_clauses_with_numbered_parameters() {
        let conditions = vec![
            Frag::lit("status = ") + Frag::bind("Accepted".to_string()),
            SqlWhere::contains_any("jan", &["customer_name", "customer_email"]),
        ];
        let qb =
            (Frag::lit("SELECT id FROM t") + SqlWhere::all(conditions) + Frag::lit(" ORDER BY id"))
                .into_builder();
        assert_eq!(
            qb.sql(),
            "SELECT id FROM t WHERE status = $1 AND (strpos(lower(customer_name), $2) > 0 OR strpos(lower(customer_email), $3) > 0) ORDER BY id"
        );
        assert_eq!(SqlWhere::all(Vec::new()).into_builder().sql(), "");
        assert_eq!(SqlWhere::any_of(Vec::new()).into_builder().sql(), "(FALSE)");
    }
}
