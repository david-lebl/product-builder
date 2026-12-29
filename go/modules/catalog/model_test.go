package catalog_test

import (
	"testing"

	. "mpbuilder/modules/catalog"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestInkNotation(t *testing.T) {
	for _, c := range []struct {
		ink         InkConfiguration
		want        string
		doubleSided bool
	}{
		{Cmyk4W_0, "4+W/0", false},
		{Cmyk4_0, "4/0", false},
		{Cmyk4_1, "4/1", true},
		{Cmyk4_4, "4/4", true},
		{InkConfiguration{
			Front: SideInk{
				Process: ProcessInk{V: InkCMYK{}}, SpotColors: 2,
				SpecialInks: []SpecialInk{SpecialFluorescent, SpecialWhite, SpecialMetallicGold},
			},
			Back: SideInk{Process: ProcessInk{V: InkExtendedGamut{Channels: 7}}, SpotColors: -1},
		}, "6+W+Au+Fl/7", true},
	} {
		if got := c.ink.Notation(); got != c.want {
			t.Errorf("got %s, want %s", got, c.want)
		}
		if c.ink.IsDoubleSided() != c.doubleSided || c.ink.IsSingleSided() == c.doubleSided {
			t.Errorf("%s: double-sided %v", c.want, c.ink.IsDoubleSided())
		}
	}
	testkit.Equal(t, []SpecialInk{SpecialWhite}, Cmyk4W_0.AllSpecialInks())
}

func TestEveryFinishTypeHasACategory(t *testing.T) {
	for _, f := range FinishTypes {
		f.Category() // panics when missing
	}
}

func TestDefaultsOfMissingFields(t *testing.T) {
	specs := decode[ProductSpecs](t, `{"dimensions":{"Flat2D":{"size":{"width":"90","height":"50"}}},"quantity":100}`)
	testkit.Equal(t, NewProductSpecs(Flat2D{Size: shared.Dim(90, 50)}, 100), specs)

	finish := decode[Finish](t, `{"id":"f","name":{"En":"F"},"finishType":"Varnish","sidePolicy":{"NotApplicable":{}}}`)
	if !finish.Enabled || finish.ParamSchema.CaseName() != "NoParams" {
		t.Error(finish)
	}
	template := decode[ComponentTemplate](t, `{"key":"main","label":{"En":"M"},"allowedMaterialIds":["m"]}`)
	if !template.Required || !template.Printable || template.AllowedPrintingMethodIds != nil {
		t.Error(template)
	}
	// An empty override allows every method; an absent one inherits the category's list.
	template = decode[ComponentTemplate](t, `{"key":"main","label":{"En":"M"},"allowedPrintingMethodIds":[]}`)
	if template.AllowedPrintingMethodIds == nil {
		t.Error("the empty override was lost")
	}
}

func TestRepeatedSpecialInksCountOnce(t *testing.T) {
	side := decode[SideInk](t, `{"process":{"CMYK":{}},"specialInks":["White","White"]}`)
	if side.TotalChannels() != 5 {
		t.Error(side.TotalChannels())
	}
}

func TestRefusedValues(t *testing.T) {
	refuse[ProcessInk](t, `"CMYK"`)
	refuse[ProcessInk](t, `{"Rgb":{}}`)
	refuse[RuleId](t, `"  "`)
	refuse[Material](t, `{"id":"m","name":{"En":"M"},"family":"Paper","surfaceCoating":"Uncoated",
		"weight":{"Grammage":{"weight":90}},"stockFormats":[]}`)
	refuse[ProductSpecs](t, `{"quantity":100}`)
}

func decode[A any](t *testing.T, raw string) A {
	t.Helper()
	v, err := wire.Decode[A]([]byte(raw))
	if err != nil {
		t.Fatal(err)
	}
	return v
}

func refuse[A any](t *testing.T, raw string) {
	t.Helper()
	if v, err := wire.Decode[A]([]byte(raw)); err == nil {
		t.Errorf("%s decoded as %v", raw, v)
	}
}
