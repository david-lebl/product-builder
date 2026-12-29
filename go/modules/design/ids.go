// Package design holds the Design Studio: customer-authored design documents, their photo assets, the snapshots frozen
// at checkout, and the manufacturing PDFs generated from them.
//
// Document geometry is in millimetres with the origin at the top-left corner of the trim box; font sizes are in points;
// rotation is in degrees clockwise around the element's centre; later elements of a page lie on top.
package design

import (
	"fmt"
	"regexp"
	"strings"
	"unicode"
	"unicode/utf16"

	"mpbuilder/wire"
)

// trim strips what Java's String.trim does; other Unicode spaces count as content.
func trim(s string) string { return strings.TrimFunc(s, func(r rune) bool { return r <= ' ' }) }

// textLength counts UTF-16 units, the length the browser editor limits.
func textLength(s string) (n int) {
	for _, r := range s {
		n += utf16.RuneLen(r)
	}
	return n
}

func newToken[T ~string](name, raw string) (T, error) {
	t := trim(raw)
	switch {
	case t == "":
		return "", fmt.Errorf("%s must not be empty", name)
	case textLength(t) > 64:
		return "", fmt.Errorf("%s must be at most 64 characters", name)
	case strings.ContainsFunc(t, notInToken):
		return "", fmt.Errorf("%s may only contain letters, digits, '-', '_' and '.'", name)
	}
	return T(t), nil
}

func notInToken(r rune) bool {
	letterOrDigit := (unicode.IsLetter(r) || unicode.IsDigit(r)) && utf16.RuneLen(r) == 1
	return !letterOrDigit && r != '-' && r != '_' && r != '.'
}

type ElementId string

func NewElementId(raw string) (ElementId, error) { return newToken[ElementId]("ElementId", raw) }

func (x *ElementId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ElementId", b, NewElementId)
}

type PageId string

func NewPageId(raw string) (PageId, error) { return newToken[PageId]("PageId", raw) }

func (x *PageId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "PageId", b, NewPageId) }

// AssetId identifies an image. It is derived from the content when that is known (see [AssetIdOf]), so a photo uploaded
// twice is stored once.
type AssetId string

func NewAssetId(raw string) (AssetId, error) { return newToken[AssetId]("AssetId", raw) }

func (x *AssetId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "AssetId", b, NewAssetId) }

type ProductionProfileId string

func NewProductionProfileId(raw string) (ProductionProfileId, error) {
	return newToken[ProductionProfileId]("ProductionProfileId", raw)
}

func (x *ProductionProfileId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ProductionProfileId", b, NewProductionProfileId)
}

type ProductionOutputId string

func NewProductionOutputId(raw string) (ProductionOutputId, error) {
	return newToken[ProductionOutputId]("ProductionOutputId", raw)
}

func (x *ProductionOutputId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ProductionOutputId", b, NewProductionOutputId)
}

// Color is an sRGB colour written as lower-case #rrggbb.
type Color string

const (
	Black Color = "#000000"
	White Color = "#ffffff"
	Ink   Color = "#1f2937"
)

var colorPattern = regexp.MustCompile(`^#(?:[0-9a-f]{3}|[0-9a-f]{6})$`)

// NewColor also accepts upper case and the short form #abc.
func NewColor(raw string) (Color, error) {
	v := strings.ToLower(trim(raw))
	if !colorPattern.MatchString(v) {
		return "", fmt.Errorf("Invalid colour '%s' (expected #rrggbb)", raw)
	}
	if len(v) == 4 {
		v = string([]byte{'#', v[1], v[1], v[2], v[2], v[3], v[3]})
	}
	return Color(v), nil
}

func (x *Color) UnmarshalText(b []byte) error { return wire.DecodeText(x, "DesignColor", b, NewColor) }
