package db

import (
	"fmt"
	"reflect"
	"slices"
	"strings"
	"unicode"
)

// The tables of this context are wide, and each column would have to be named in the SELECT, the INSERT, the VALUES and
// the UPDATE. These helpers derive the lists from the row struct: a field is the column with its snake_case name.

func rowFields[R any]() []reflect.StructField {
	return slices.DeleteFunc(reflect.VisibleFields(reflect.TypeFor[R]()), func(f reflect.StructField) bool { return f.Anonymous })
}

// columns is the column list of a row struct, for example "order_id, seq, note".
func columns[R any]() string {
	var names []string
	for _, f := range rowFields[R]() {
		names = append(names, snakeCase(f.Name))
	}
	return strings.Join(names, ", ")
}

func snakeCase(name string) string {
	var b strings.Builder
	for i, r := range name {
		if unicode.IsUpper(r) && i > 0 {
			b.WriteByte('_')
		}
		b.WriteRune(unicode.ToLower(r))
	}
	return b.String()
}

// insert is an INSERT statement for one row struct. Its parameters are [values].
func insert[R any](table string) string {
	n := len(rowFields[R]())
	params := make([]string, n)
	for i := range params {
		params[i] = fmt.Sprintf("$%d", i+1)
	}
	return fmt.Sprintf("INSERT INTO %s (%s) VALUES (%s)", table, columns[R](), strings.Join(params, ", "))
}

// upsert is [insert], but it overwrites all columns of a row with the same key.
func upsert[R any](table, key string) string {
	var set strings.Builder
	for _, f := range rowFields[R]() {
		c := snakeCase(f.Name)
		fmt.Fprintf(&set, "%s = EXCLUDED.%s, ", c, c)
	}
	return fmt.Sprintf("%s ON CONFLICT (%s) DO UPDATE SET %supdated_at = now()", insert[R](table), key, set.String())
}

func values[R any](row R) []any {
	v := reflect.ValueOf(row)
	var out []any
	for _, f := range rowFields[R]() {
		out = append(out, v.FieldByIndex(f.Index).Interface())
	}
	return out
}
