package db

import (
	"strconv"
	"strings"
)

// Where builds a dynamic WHERE clause with numbered parameters. Column expressions are trusted constants; every value
// is bound.
//
//	var w db.Where
//	if status != nil { w.And("status = ?", *status) }
//	w.AndContains(needle, "order_number", "customer_name")
//	rows, err := db.Rows[orderRow](ctx, q, "SELECT * FROM ordering.orders"+w.Sql()+" ORDER BY placed_at DESC", w.Args...)
type Where struct {
	conditions []string
	Args       []any
}

// And adds a condition; each ? is replaced by the next parameter.
func (w *Where) And(condition string, args ...any) {
	w.conditions = append(w.conditions, w.bind(condition, args...))
}

func (w *Where) bind(sql string, args ...any) string {
	var b strings.Builder
	parts := strings.Split(sql, "?")
	if len(parts)-1 != len(args) {
		panic("db.Where: placeholder count differs from argument count: " + sql)
	}
	for i, part := range parts {
		if i > 0 {
			w.Args = append(w.Args, args[i-1])
			b.WriteString("$" + strconv.Itoa(len(w.Args)))
		}
		b.WriteString(part)
	}
	return b.String()
}

// AndContains matches rows where any expression contains the needle, ignoring case. NULL never matches; % and _ have
// no special meaning.
func (w *Where) AndContains(needle string, exprs ...string) {
	if len(exprs) == 0 {
		w.And("(FALSE)")
		return
	}
	any := make([]string, len(exprs))
	for i, e := range exprs {
		any[i] = w.bind("strpos(lower("+e+"), ?) > 0", strings.ToLower(needle))
	}
	w.conditions = append(w.conditions, "("+strings.Join(any, " OR ")+")")
}

// Sql is " WHERE …", or "" without conditions.
func (w *Where) Sql() string {
	if len(w.conditions) == 0 {
		return ""
	}
	return " WHERE " + strings.Join(w.conditions, " AND ")
}
