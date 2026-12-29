package ordering_test

import (
	"strings"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

func TestExpectedArtworkPages(t *testing.T) {
	booklet := func(b *ordering.Binding, keys ...shared.ComponentKey) ordering.ProductSnapshot {
		p := sampleProduct()
		main := p.Components[0]
		p.Components = nil
		for _, k := range keys {
			main.Key = k
			p.Components = append(p.Components, main)
		}
		p.Specs.Binding = b
		return p
	}
	oneSided := sampleProduct()
	ink := *oneSided.Components[0].Ink
	ink.Back = ordering.SideInkSnapshot{Process: ordering.InkProcess{V: ordering.InkNone{}}}
	oneSided.Components[0].Ink = &ink
	unprinted := sampleProduct()
	unprinted.Components[0].Ink = nil

	separate := &ordering.Binding{Method: ordering.SaddleStitch, TotalPages: 16}
	selfCover := &ordering.Binding{Method: ordering.SaddleStitch, TotalPages: 16, SelfCover: true}
	tiny := &ordering.Binding{Method: ordering.SaddleStitch, TotalPages: 4}
	for _, c := range []struct {
		name    string
		product ordering.ProductSnapshot
		key     shared.ComponentKey
		want    int
	}{
		{"both sides", sampleProduct(), shared.ComponentMain, 2},
		{"one side", oneSided, shared.ComponentMain, 1},
		{"unprinted", unprinted, shared.ComponentMain, 1},
		{"unknown component falls back to the first", sampleProduct(), "nope", 2},
		{"body without the cover", booklet(separate, shared.ComponentCover, shared.ComponentBody), shared.ComponentBody, 12},
		{"cover", booklet(separate, shared.ComponentCover, shared.ComponentBody), shared.ComponentCover, 2},
		{"self-cover body", booklet(selfCover, shared.ComponentBody), shared.ComponentBody, 16},
		{"at least one page", booklet(tiny, shared.ComponentBody), shared.ComponentBody, 1},
	} {
		if got := c.product.ExpectedArtworkPages(c.key); got != c.want {
			t.Errorf("%s: want %d, got %d", c.name, c.want, got)
		}
	}
}

func TestInkNotation(t *testing.T) {
	ink := ordering.InkSnapshot{
		Front: ordering.SideInkSnapshot{
			Process:     ordering.InkProcess{V: ordering.InkCMYK{}},
			SpotColors:  1,
			SpecialInks: []ordering.SpecialInk{ordering.SpecialClearSpotVarnish, ordering.SpecialWhite},
		},
		Back: ordering.SideInkSnapshot{Process: ordering.InkProcess{V: ordering.InkExtendedGamut{Channels: 7}}, SpotColors: -2},
	}
	equal(t, "5+W+V/7", ink.Notation())
	if !ink.IsDoubleSided() {
		t.Error("not double-sided")
	}
}

func TestNormalizeProductionNote(t *testing.T) {
	long := strings.Repeat("x", 999)
	for in, want := range map[string]*string{
		"  \n ":        nil,
		" logo first ": shared.Ptr("logo first"),
		long + "yz":    shared.Ptr(long + "y"),
		long + "😀z":    &long, // an emoji takes two UTF-16 units
	} {
		equal(t, want, ordering.NormalizeProductionNote(&in))
	}
	equal(t, (*string)(nil), ordering.NormalizeProductionNote(nil))
}
