package wire

import (
	"bytes"
	"encoding"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"reflect"
	"strings"
	"sync"
)

// Decode reads untrusted JSON (request bodies). encoding/json leaves an absent or null field at its zero value; the
// platform's format refuses it, unless the field is
//
//   - tagged omitzero (an optional value, normally a pointer),
//   - a slice or map (absent means empty), or
//   - tagged `wire:"default"` (the type fills it in itself, see CONVENTIONS.md).
//
// Unknown fields are ignored. For trusted JSON (database columns, embedded data) call json.Unmarshal.
func Decode[T any](data []byte) (T, error) {
	var v T
	if err := json.Unmarshal(data, &v); err != nil {
		return v, err
	}
	err := checkRequired(jsontext.NewDecoder(bytes.NewReader(data)), reflect.TypeFor[T]())
	return v, err
}

// MissingField is the error for an absent or null required field.
type MissingField struct {
	Name string
	Path string
}

func (e MissingField) Error() string { return fmt.Sprintf("missing required field %q", e.Name) }

type shape int

const (
	shapeSkip shape = iota
	shapeStruct
	shapeElem // slices, maps, pointers
	shapeSum
)

type plan struct {
	shape  shape
	fields map[string]field
	elem   reflect.Type
	cases  map[string]reflect.Type
}

type field struct {
	typ      reflect.Type
	required bool
}

var plans sync.Map // reflect.Type → *plan

var (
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
	case reflect.Pointer, reflect.Map:
		return &plan{shape: shapeElem, elem: t.Elem()}
	case reflect.Slice:
		if t.Elem().Kind() == reflect.Uint8 {
			return &plan{}
		}
		return &plan{shape: shapeElem, elem: t.Elem()}
	case reflect.Struct:
		fields := map[string]field{}
		collectFields(t, fields)
		// A custom decoder over unexported state has nothing to check.
		if len(fields) == 0 && reflect.PointerTo(t).Implements(jsonUnmarshaler) {
			return &plan{}
		}
		return &plan{shape: shapeStruct, fields: fields}
	}
	return &plan{}
}

func collectFields(t reflect.Type, out map[string]field) {
	for f := range t.Fields() {
		tag, tagged := f.Tag.Lookup("json")
		if f.Anonymous && !tagged && f.Type.Kind() == reflect.Struct {
			collectFields(f.Type, out)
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
		optional := strings.Contains(options, "omitzero") || k == reflect.Pointer || k == reflect.Slice || k == reflect.Map || f.Tag.Get("wire") == "default"
		out[name] = field{typ: f.Type, required: !optional}
	}
}

func checkRequired(dec *jsontext.Decoder, t reflect.Type) error {
	p := planOf(t)
	kind := dec.PeekKind()
	switch {
	case p.shape == shapeSkip, kind != '{' && kind != '[':
		return dec.SkipValue()
	case p.shape == shapeElem:
		if t.Kind() == reflect.Pointer {
			return checkRequired(dec, p.elem)
		}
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
				return MissingField{Name: "null", Path: string(dec.StackPointer())}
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
	seen := make(map[string]bool, len(p.fields))
	for dec.PeekKind() != '}' {
		tok, err := dec.ReadToken()
		if err != nil {
			return err
		}
		name := tok.String()
		f, known := p.fields[name]
		if !known {
			if err := dec.SkipValue(); err != nil {
				return err
			}
			continue
		}
		if dec.PeekKind() != 'n' {
			seen[name] = true
		}
		if err := checkRequired(dec, f.typ); err != nil {
			return err
		}
	}
	if err := missing(t, p, seen, dec); err != nil {
		return err
	}
	_, err := dec.ReadToken()
	return err
}

// missing reports the first absent required field in declaration order.
func missing(t reflect.Type, p *plan, seen map[string]bool, dec *jsontext.Decoder) error {
	for _, name := range fieldOrder(t) {
		if p.fields[name].required && !seen[name] {
			return MissingField{Name: name, Path: string(dec.StackPointer())}
		}
	}
	return nil
}

func fieldOrder(t reflect.Type) (names []string) {
	for f := range t.Fields() {
		tag, tagged := f.Tag.Lookup("json")
		if f.Anonymous && !tagged && f.Type.Kind() == reflect.Struct {
			names = append(names, fieldOrder(f.Type)...)
			continue
		}
		name, _, _ := strings.Cut(tag, ",")
		if name == "" {
			name = f.Name
		}
		names = append(names, name)
	}
	return names
}
