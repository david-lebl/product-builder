// Package config reads typed settings from environment variables and reports every invalid variable in one pass.
//
//	r := config.FromProcess()
//	c := HttpConfig{
//		Host: config.Default(r, "HOST", "0.0.0.0", config.String),
//		Port: config.Default(r, "PORT", 8080, config.Int),
//	}
//	r.Check(c.Port < 65536, "Invalid PORT '%d'", c.Port)
//	if err := r.Err(); err != nil { … }
package config

import (
	"errors"
	"fmt"
	"os"
	"slices"
	"strings"
)

// Reader looks variables up and collects what is wrong with them. A blank value counts as unset, matching
// docker-compose's `VAR: ${VAR:-}` convention.
type Reader struct {
	env  map[string]string
	errs []string
}

func New(env map[string]string) *Reader { return &Reader{env: env} }

func FromProcess() *Reader {
	env := map[string]string{}
	for _, entry := range os.Environ() {
		key, value, _ := strings.Cut(entry, "=")
		env[key] = value
	}
	return New(env)
}

// Fail records an error.
func (r *Reader) Fail(format string, args ...any) {
	r.errs = append(r.errs, fmt.Sprintf(format, args...))
}

// Check records an error unless ok. A value that failed to parse has already been reported and reads as the fallback
// (or nil), so the check does not report it a second time.
func (r *Reader) Check(ok bool, format string, args ...any) {
	if !ok {
		r.Fail(format, args...)
	}
}

// Err is every recorded error, joined by "; ", or nil.
func (r *Reader) Err() error {
	if len(r.errs) == 0 {
		return nil
	}
	return errors.New(strings.Join(r.errs, "; "))
}

func (r *Reader) lookup(key string) (string, bool) {
	raw := strings.TrimSpace(r.env[key])
	return raw, raw != ""
}

// Optional is nil when the variable is unset or invalid. parse is one of this package's parsers or a domain type's
// constructor; the text of its error is not shown.
func Optional[A any](r *Reader, key string, parse func(string) (A, error)) *A {
	raw, ok := r.lookup(key)
	if !ok {
		return nil
	}
	v, err := parse(raw)
	if err != nil {
		r.Fail("Invalid %s '%s'", key, raw)
		return nil
	}
	return &v
}

func Default[A any](r *Reader, key string, fallback A, parse func(string) (A, error)) A {
	if v := Optional(r, key, parse); v != nil {
		return *v
	}
	return fallback
}

// Required records "<key> is not set (<hint>)" for an unset variable and returns the zero value then.
func Required[A any](r *Reader, key, hint string, parse func(string) (A, error)) A {
	if _, ok := r.lookup(key); !ok {
		if hint != "" {
			hint = " (" + hint + ")"
		}
		r.Fail("%s is not set%s", key, hint)
	}
	var none A
	return Default(r, key, none, parse)
}

// Csv is a comma-separated list, its items trimmed and the blank ones dropped.
func (r *Reader) Csv(key string) []string {
	var items []string
	for item := range strings.SplitSeq(r.env[key], ",") {
		if item = strings.TrimSpace(item); item != "" {
			items = append(items, item)
		}
	}
	return items
}

// OneOf is a case-insensitive choice, returned as spelled in choices. It is "" when the value is unknown, so a switch
// that reads the chosen mode's own variables reads none.
func (r *Reader) OneOf(key, fallback string, choices ...string) string {
	raw := Default(r, key, fallback, String)
	i := slices.IndexFunc(choices, func(c string) bool { return strings.EqualFold(c, raw) })
	if i < 0 {
		r.Fail("Unknown %s '%s' (expected one of: %s)", key, raw, strings.Join(choices, ", "))
		return ""
	}
	return choices[i]
}
