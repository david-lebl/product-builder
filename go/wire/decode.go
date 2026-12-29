package wire

import (
	"bytes"
	"encoding"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"reflect"
	"slices"
	"strconv"
	"strings"
	"sync"
)

// Decode reads untrusted JSON (request bodies). encoding/json leaves an absent or null field at its zero value; the
// platform's format refuses it, unless the field is
//
//   - tagged omitzero (an optional value, normally a pointer),
//   - a slice or map (absent means empty; [NonEmpty] is required), or
//   - tagged `wire:"default"` (the type fills it in itself, see CONVENTIONS.md).
//
// Fields of type int, and types over it, are limited to 32 bits like Scala's Int; use int64 for Long.
//
// Unknown fields are ignored. For trusted JSON (database columns, embedded data) call json.Unmarshal.
func Decode[T any](data []byte) (T, error) {
	var v T
	if err := json.Unmarshal(data, &v); err != nil {
		return v, err
	}
	dec := jsontext.NewDecoder(bytes.NewReader(data))
	if dec.PeekKind() == 'n' {
		return v, errNull // a pointer T would be nil
	}
	return v, checkRequired(dec, reflect.TypeFor[T]())
}

var errNull = errors.New("expected '{', got null")

// MissingField is the error for an absent or null required field.
type MissingField struct {
	Name string
	// LastRead is the member the decoder read last: the null itself, or the last one present in the object that lacks
	// the field.
	LastRead jsontext.Pointer
}

func (e MissingField) Error() string { return fmt.Sprintf("missing required field %q", e.Name) }

type shape int

const (
	shapeSkip shape = iota
	shapeStruct
	shapeElem // slices, maps, pointers
	shapeSum
	shapeInt32
)

type plan struct {
	shape  shape
	fields []field
	elem   reflect.Type
	cases  map[string]reflect.Type
}

type field struct {
	name     string
	typ      reflect.Type
	required bool
	nullable bool // null means absent
}

var plans sync.Map // reflect.Type → *plan

var (
	nonEmpty        = reflect.TypeFor[interface{ nonEmpty() }]()
	textUnmarshaler = reflect.TypeFor[encoding.TextUnmarshaler]()
	jsonUnmarshaler = reflect.TypeFor[json.UnmarshalerFrom]()
)

func planOf(t reflect.Type) *plan {
	if p, ok := plans.Load(t); ok {
		return p.(*plan)
	}
	p := buildPlan(t)
	plans.Store(t, p)
	return p
}

func buildPlan(t reflect.Type) *plan {
	if s, ok := reflect.Zero(t).Interface().(interface{ sumInterface() reflect.Type }); ok && t.Kind() == reflect.Struct {
		return &plan{shape: shapeSum, cases: sumCases[s.sumInterface()]}
	}
	if reflect.PointerTo(t).Implements(textUnmarshaler) {
		return &plan{}
	}
	switch t.Kind() {
	case reflect.Int:
		return &plan{shape: shapeInt32}
	case reflect.Pointer, reflect.Map:
		return &plan{shape: shapeElem, elem: t.Elem()}
	case reflect.Slice:
		if t.Elem().Kind() == reflect.Uint8 {
			return &plan{}
		}
		return &plan{shape: shapeElem, elem: t.Elem()}
	case reflect.Struct:
		fields := collectFields(t, nil)
		// A custom decoder over unexported state has nothing to check.
		if len(fields) == 0 && reflect.PointerTo(t).Implements(jsonUnmarshaler) {
			return &plan{}
		}
		if len(fields) > 64 {
			panic(fmt.Sprintf("wire: %v has more than 64 fields", t))
		}
		return &plan{shape: shapeStruct, fields: fields}
	}
	return &plan{}
}

func collectFields(t reflect.Type, out []field) []field {
	for f := range t.Fields() {
		tag, tagged := f.Tag.Lookup("json")
		if f.Anonymous && !tagged && f.Type.Kind() == reflect.Struct {
			out = collectFields(f.Type, out)
			continue
		}
		if !f.IsExported() || tag == "-" {
			continue
		}
		name, options, _ := strings.Cut(tag, ",")
		if name == "" {
			name = f.Name
		}
		k := f.Type.Kind()
		nullable := strings.Contains(options, "omitzero") ||
			k == reflect.Pointer || k == reflect.Map || k == reflect.Slice && !f.Type.Implements(nonEmpty)
		out = append(out, field{
			name: name, typ: f.Type, nullable: nullable, required: !nullable && f.Tag.Get("wire") != "default",
		})
	}
	return out
}

func checkRequired(dec *jsontext.Decoder, t reflect.Type) error {
	p := planOf(t)
	kind := dec.PeekKind()
	switch {
	case kind == 'n' && (p.shape == shapeStruct || p.shape == shapeSum):
		return errNull
	case t.Kind() == reflect.Pointer && p.shape == shapeElem && kind != 'n':
		return checkRequired(dec, p.elem)
	case p.shape == shapeInt32:
		tok, err := dec.ReadToken()
		if err != nil {
			return err
		}
		if _, err := strconv.ParseInt(tok.String(), 10, 32); err != nil && tok.Kind() == '0' {
			return errors.New("value is too large for int")
		}
		return nil
	case p.shape == shapeSkip, kind != '{' && kind != '[':
		return dec.SkipValue()
	case p.shape == shapeElem:
		if _, err := dec.ReadToken(); err != nil {
			return err
		}
		for dec.PeekKind() != ']' && dec.PeekKind() != '}' {
			if kind == '{' {
				if _, err := dec.ReadToken(); err != nil {
					return err
				}
			}
			if dec.PeekKind() == 'n' && p.elem.Kind() != reflect.Pointer {
				return MissingField{Name: "null", LastRead: dec.StackPointer()}
			}
			if err := checkRequired(dec, p.elem); err != nil {
				return err
			}
		}
		_, err := dec.ReadToken()
		return err
	case p.shape == shapeSum:
		if _, err := dec.ReadToken(); err != nil {
			return err
		}
		name, err := dec.ReadToken()
		if err != nil {
			return err
		}
		if err := checkRequired(dec, p.cases[name.String()]); err != nil {
			return err
		}
		_, err = dec.ReadToken()
		return err
	}
	if kind != '{' {
		return dec.SkipValue()
	}
	if _, err := dec.ReadToken(); err != nil {
		return err
	}
	var seen uint64 // by field index; no request type comes near 64 fields
	for dec.PeekKind() != '}' {
		tok, err := dec.ReadToken()
		if err != nil {
			return err
		}
		name := tok.String()
		i := slices.IndexFunc(p.fields, func(f field) bool { return f.name == name })
		if i < 0 {
			if err := dec.SkipValue(); err != nil {
				return err
			}
			continue
		}
		f := p.fields[i]
		if dec.PeekKind() == 'n' && !f.nullable {
			return MissingField{Name: name, LastRead: dec.StackPointer()}
		}
		seen |= 1 << i
		if err := checkRequired(dec, f.typ); err != nil {
			return err
		}
	}
	for i, f := range p.fields {
		if f.required && seen&(1<<i) == 0 {
			return MissingField{Name: f.name, LastRead: dec.StackPointer()}
		}
	}
	_, err := dec.ReadToken()
	return err
}
