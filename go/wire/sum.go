// Package wire implements the parts of the platform's JSON format that encoding/json/v2 has no notation for: wrapped
// sum types, validated scalars, and required fields. Everything else is plain struct tags.
package wire

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"reflect"
)

// Sum is a wrapped sum type: the case V is written as {"CaseName":{…fields…}}.
//
// I is a sealed interface; its cases are registered once with [Register]. Consumers switch on V:
//
//	switch s := shopper.V.(type) {
//	case shared.Guest: …
//	case shared.Customer: …
//	}
type Sum[I any] struct{ V I }

// Of wraps a case.
func Of[I any](v I) Sum[I] { return Sum[I]{V: v} }

// OptOf wraps a case for an optional field.
func OptOf[I any](v I) *Sum[I] { return &Sum[I]{V: v} }

// CaseDef describes one case of the sum over I.
type CaseDef[I any] struct {
	name   string
	typ    reflect.Type
	decode func(*jsontext.Decoder) (I, error)
}

// Case declares that the struct type C is written under name.
func Case[C, I any](name string) CaseDef[I] {
	return CaseDef[I]{name: name, typ: reflect.TypeFor[C](), decode: func(dec *jsontext.Decoder) (I, error) {
		var c C
		err := json.UnmarshalDecode(dec, &c)
		i, _ := any(c).(I)
		return i, err
	}}
}

type sumDef[I any] struct {
	names  map[reflect.Type]string
	decode map[string]func(*jsontext.Decoder) (I, error)
}

// One registry per interface type, written only during package initialisation and read without locking after it.
var (
	sumDefs  = map[reflect.Type]any{}
	sumCases = map[reflect.Type]map[string]reflect.Type{}
)

// Register declares every case of the sum over I. Call it from a package-level var:
//
//	var _ = wire.Register(wire.Case[Guest, ShopperCase]("Guest"), wire.Case[Customer, ShopperCase]("Customer"))
func Register[I any](cases ...CaseDef[I]) struct{} {
	key := reflect.TypeFor[I]()
	if _, dup := sumDefs[key]; dup {
		panic(fmt.Sprintf("wire: %v registered twice", key))
	}
	def := &sumDef[I]{names: map[reflect.Type]string{}, decode: map[string]func(*jsontext.Decoder) (I, error){}}
	types := map[string]reflect.Type{}
	for _, c := range cases {
		if !c.typ.Implements(key) {
			panic(fmt.Sprintf("wire: %v does not implement %v", c.typ, key))
		}
		if _, dup := def.decode[c.name]; dup {
			panic(fmt.Sprintf("wire: case %q of %v registered twice", c.name, key))
		}
		def.names[c.typ] = c.name
		def.decode[c.name] = c.decode
		types[c.name] = c.typ
	}
	sumDefs[key] = def
	sumCases[key] = types
	return struct{}{}
}

func defOf[I any]() *sumDef[I] {
	def, ok := sumDefs[reflect.TypeFor[I]()].(*sumDef[I])
	if !ok {
		panic(fmt.Sprintf("wire: %v is not registered", reflect.TypeFor[I]()))
	}
	return def
}

// CaseName is the wire name of a case (its Scala name).
func CaseName[I any](v I) string { return defOf[I]().names[reflect.TypeOf(v)] }

// CaseName is the wire name of the held case.
func (s Sum[I]) CaseName() string { return CaseName(s.V) }

func (s Sum[I]) sumInterface() reflect.Type { return reflect.TypeFor[I]() }

func (s Sum[I]) MarshalJSONTo(enc *jsontext.Encoder) error {
	name, ok := defOf[I]().names[reflect.TypeOf(s.V)]
	if !ok {
		return fmt.Errorf("wire: %T is not a registered case of %v", s.V, reflect.TypeFor[I]())
	}
	if err := enc.WriteToken(jsontext.BeginObject); err != nil {
		return err
	}
	if err := enc.WriteToken(jsontext.String(name)); err != nil {
		return err
	}
	if err := json.MarshalEncode(enc, s.V); err != nil {
		return err
	}
	return enc.WriteToken(jsontext.EndObject)
}

func (s *Sum[I]) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	if k := dec.PeekKind(); k != '{' {
		if err := dec.SkipValue(); err != nil {
			return err
		}
		return fmt.Errorf("expected '{'")
	}
	if _, err := dec.ReadToken(); err != nil {
		return err
	}
	if dec.PeekKind() == '}' {
		return fmt.Errorf("illegal discriminator: missing case name")
	}
	tok, err := dec.ReadToken()
	if err != nil {
		return err
	}
	name := tok.String()
	decode, ok := defOf[I]().decode[name]
	if !ok {
		return fmt.Errorf("illegal discriminator %q", name)
	}
	if s.V, err = decode(dec); err != nil {
		return err
	}
	if dec.PeekKind() != '}' {
		return fmt.Errorf("expected '}' after case %q", name)
	}
	_, err = dec.ReadToken()
	return err
}
