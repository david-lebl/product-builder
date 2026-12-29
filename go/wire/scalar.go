package wire

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"slices"
	"strings"
)

// Trim removes the characters up to U+0020 from both ends, control characters included, as Java's String.trim does.
// Unicode spaces such as U+00A0 stay.
func Trim(s string) string { return strings.TrimFunc(s, func(r rune) bool { return r <= ' ' }) }

// NonBlank is the default identifier rule: trimmed, and "<name> must not be empty" when blank.
func NonBlank[T ~string](name, raw string) (T, error) {
	t := Trim(raw)
	if t == "" {
		return "", errors.New(name + " must not be empty")
	}
	return T(t), nil
}

// DecodeText implements UnmarshalText for a validated string type. UnmarshalText (not UnmarshalJSON) so the type also
// works as a map key.
func DecodeText[T ~string, R ~string](dst *T, name string, raw []byte, parse func(R) (T, error)) error {
	v, err := parse(R(raw))
	if err != nil {
		return fmt.Errorf("Invalid %s: %w", name, err)
	}
	*dst = v
	return nil
}

// DecodeEnum implements UnmarshalText for an enum written as its case name.
func DecodeEnum[T ~string](dst *T, name string, raw []byte, all []T) error {
	v := T(raw)
	if !slices.Contains(all, v) {
		return fmt.Errorf("Invalid %s: unknown value '%s'", name, raw)
	}
	*dst = v
	return nil
}

// ParseEnum finds an enum case by name.
func ParseEnum[T ~string](raw string, all []T) (T, bool) {
	v := T(raw)
	return v, slices.Contains(all, v)
}

// DecodeInt implements UnmarshalJSONFrom for a validated integer type.
func DecodeInt[T any, N int | int32 | int64](dec *jsontext.Decoder, dst *T, name string, parse func(N) (T, error)) error {
	var n N
	if err := json.UnmarshalDecode(dec, &n); err != nil {
		return err
	}
	v, err := parse(n)
	if err != nil {
		return fmt.Errorf("Invalid %s: %w", name, err)
	}
	*dst = v
	return nil
}

// NonEmpty is a slice that refuses to decode from an empty array.
type NonEmpty[T any] []T

func (NonEmpty[T]) nonEmpty() {}

func (s *NonEmpty[T]) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	var items []T
	if err := json.UnmarshalDecode(dec, &items); err != nil {
		return err
	}
	if len(items) == 0 {
		return errors.New("expected a non-empty array")
	}
	*s = items
	return nil
}
