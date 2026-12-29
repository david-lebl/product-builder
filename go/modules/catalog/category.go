package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// ComponentTemplate describes one physical part of a product and what may be selected for it.
type ComponentTemplate struct {
	Key                shared.ComponentKey    `json:"key"`
	Label              shared.LocalizedString `json:"label"`
	Required           bool                   `json:"required" wire:"default"`
	Printable          bool                   `json:"printable" wire:"default"`
	AllowedMaterialIds []shared.MaterialId    `json:"allowedMaterialIds"`
	AllowedFinishIds   []shared.FinishId      `json:"allowedFinishIds"`
	// AllowedPrintingMethodIds overrides the category's list unless it is nil. Empty allows every method.
	AllowedPrintingMethodIds []shared.PrintingMethodId `json:"allowedPrintingMethodIds,omitzero"`
}

func (t *ComponentTemplate) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ComponentTemplate
	v := plain{Required: true, Printable: true}
	err := json.UnmarshalDecode(dec, &v)
	*t = ComponentTemplate(v)
	return err
}

type SpecRequirements struct {
	RequiresFoldedDimensions bool `json:"requiresFoldedDimensions" wire:"default"`
	RequiresBinding          bool `json:"requiresBinding" wire:"default"`
	RequiresOrientation      bool `json:"requiresOrientation" wire:"default"`
}

type ComponentPreset struct {
	Key              shared.ComponentKey      `json:"key"`
	MaterialId       shared.MaterialId        `json:"materialId"`
	PrintingMethodId *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
	InkConfiguration *InkConfiguration        `json:"inkConfiguration,omitzero"`
	Finishes         []FinishSelection        `json:"finishes"`
}

// CategoryPreset is a ready-made configuration offered as a starting point.
type CategoryPreset struct {
	Id           PresetId                       `json:"id"`
	Name         shared.LocalizedString         `json:"name"`
	Description  *shared.LocalizedString        `json:"description,omitzero"`
	Components   wire.NonEmpty[ComponentPreset] `json:"components"`
	DefaultSpecs ProductSpecs                   `json:"defaultSpecs"`
}

type ProductCategory struct {
	Id               shared.CategoryId                `json:"id"`
	Name             shared.LocalizedString           `json:"name"`
	Components       wire.NonEmpty[ComponentTemplate] `json:"components"`
	SpecRequirements SpecRequirements                 `json:"specRequirements" wire:"default"`
	// AllowedPrintingMethodIds applies to components without their own list. Empty allows every method.
	AllowedPrintingMethodIds []shared.PrintingMethodId `json:"allowedPrintingMethodIds"`
	Presets                  []CategoryPreset          `json:"presets"`
	Description              *shared.LocalizedString   `json:"description,omitzero"`
	Enabled                  bool                      `json:"enabled" wire:"default"`
}

func (c *ProductCategory) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ProductCategory
	v := plain{Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*c = ProductCategory(v)
	return err
}

// TemplateFor returns the template with the given key, or nil. The template is shared; do not modify it.
func (c *ProductCategory) TemplateFor(key shared.ComponentKey) *ComponentTemplate {
	for i := range c.Components {
		if c.Components[i].Key == key {
			return &c.Components[i]
		}
	}
	return nil
}

type CatalogGroup string

const (
	GroupSheet       CatalogGroup = "Sheet"
	GroupLargeFormat CatalogGroup = "LargeFormat"
	GroupBound       CatalogGroup = "Bound"
	GroupSpecialty   CatalogGroup = "Specialty"
	GroupPromotional CatalogGroup = "Promotional"
)

var CatalogGroups = []CatalogGroup{GroupSheet, GroupLargeFormat, GroupBound, GroupSpecialty, GroupPromotional}

func (x *CatalogGroup) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "CatalogGroup", b, CatalogGroups)
}

// ShowcaseListing presents a category on the storefront.
type ShowcaseListing struct {
	CategoryId          shared.CategoryId      `json:"categoryId"`
	Group               CatalogGroup           `json:"group"`
	Tagline             shared.LocalizedString `json:"tagline"`
	DetailedDescription shared.LocalizedString `json:"detailedDescription"`
	SortOrder           int                    `json:"sortOrder" wire:"default"`
	ImageUrl            *string                `json:"imageUrl,omitzero"`
	Enabled             bool                   `json:"enabled" wire:"default"`
}

func (l *ShowcaseListing) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ShowcaseListing
	v := plain{Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*l = ShowcaseListing(v)
	return err
}

// ProductCatalog is one published version of the whole catalog. Every edit creates a new version, so a *ProductCatalog
// is shared between requests and must not be modified.
type ProductCatalog struct {
	Version         shared.Version                             `json:"version"`
	Categories      map[shared.CategoryId]ProductCategory      `json:"categories"`
	Materials       map[shared.MaterialId]Material             `json:"materials"`
	Finishes        map[shared.FinishId]Finish                 `json:"finishes"`
	PrintingMethods map[shared.PrintingMethodId]PrintingMethod `json:"printingMethods"`
	Showcases       map[shared.CategoryId]ShowcaseListing      `json:"showcases"`
}
