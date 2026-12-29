package catalog

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type RuleSeverity string

const (
	SeverityError   RuleSeverity = "Error"   // blocks the configuration
	SeverityWarning RuleSeverity = "Warning" // advice for the customer and prepress
)

var RuleSeverities = []RuleSeverity{SeverityError, SeverityWarning}

func (x *RuleSeverity) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "RuleSeverity", b, RuleSeverities)
}

type RuleScope = wire.Sum[RuleScopeCase]

type RuleScopeCase interface{ ruleScope() }

type (
	ScopeGlobal   struct{}
	ScopeCategory struct {
		CategoryId shared.CategoryId `json:"categoryId"`
	}
)

func (ScopeGlobal) ruleScope()   {}
func (ScopeCategory) ruleScope() {}

var _ = wire.Register(
	wire.Case[ScopeGlobal, RuleScopeCase]("Global"),
	wire.Case[ScopeCategory, RuleScopeCase]("Category"),
)

type DimensionPredicate = wire.Sum[DimensionPredicateCase]

type DimensionPredicateCase interface{ dimensionPredicate() }

type (
	MinSize struct {
		MinWidth  shared.PositiveMm `json:"minWidth"`
		MinHeight shared.PositiveMm `json:"minHeight"`
	}
	MaxSize struct {
		MaxWidth  shared.PositiveMm `json:"maxWidth"`
		MaxHeight shared.PositiveMm `json:"maxHeight"`
	}
	IsSquare struct{}
	// AllowedExactSizes also accepts the rotated sizes.
	AllowedExactSizes struct {
		Sizes []shared.Dimension2D `json:"sizes"`
	}
)

func (MinSize) dimensionPredicate()           {}
func (MaxSize) dimensionPredicate()           {}
func (IsSquare) dimensionPredicate()          {}
func (AllowedExactSizes) dimensionPredicate() {}

var _ = wire.Register(
	wire.Case[MinSize, DimensionPredicateCase]("MinSize"),
	wire.Case[MaxSize, DimensionPredicateCase]("MaxSize"),
	wire.Case[IsSquare, DimensionPredicateCase]("IsSquare"),
	wire.Case[AllowedExactSizes, DimensionPredicateCase]("AllowedExactSizes"),
)

type QuantityPredicate = wire.Sum[QuantityPredicateCase]

type QuantityPredicateCase interface{ quantityPredicate() }

type (
	MinQuantity struct {
		Min int `json:"min"`
	}
	MaxQuantity struct {
		Max int `json:"max"`
	}
)

func (MinQuantity) quantityPredicate() {}
func (MaxQuantity) quantityPredicate() {}

var _ = wire.Register(
	wire.Case[MinQuantity, QuantityPredicateCase]("MinQuantity"),
	wire.Case[MaxQuantity, QuantityPredicateCase]("MaxQuantity"),
)

// BindingPredicate holds for products without a binding, except [MethodIn], which requires one.
type BindingPredicate = wire.Sum[BindingPredicateCase]

type BindingPredicateCase interface{ bindingPredicate() }

type (
	AllowedMethods struct {
		Methods []BindingMethod `json:"methods"`
	}
	MethodIn struct {
		Methods []BindingMethod `json:"methods"`
	}
	MinPages struct {
		Min int `json:"min"`
	}
	MaxPages struct {
		Max int `json:"max"`
	}
	PagesDivisibleBy struct {
		Divisor int `json:"divisor"`
	}
)

func (AllowedMethods) bindingPredicate()   {}
func (MethodIn) bindingPredicate()         {}
func (MinPages) bindingPredicate()         {}
func (MaxPages) bindingPredicate()         {}
func (PagesDivisibleBy) bindingPredicate() {}

var _ = wire.Register(
	wire.Case[AllowedMethods, BindingPredicateCase]("AllowedMethods"),
	wire.Case[MethodIn, BindingPredicateCase]("MethodIn"),
	wire.Case[MinPages, BindingPredicateCase]("MinPages"),
	wire.Case[MaxPages, BindingPredicateCase]("MaxPages"),
	wire.Case[PagesDivisibleBy, BindingPredicateCase]("PagesDivisibleBy"),
)

// FoldPredicate: [AllowedFolds] holds for products without a fold, [FoldIs] requires one.
type FoldPredicate = wire.Sum[FoldPredicateCase]

type FoldPredicateCase interface{ foldPredicate() }

type (
	AllowedFolds struct {
		Folds []FoldType `json:"folds"`
	}
	FoldIs struct {
		Fold FoldType `json:"fold"`
	}
)

func (AllowedFolds) foldPredicate() {}
func (FoldIs) foldPredicate()       {}

var _ = wire.Register(
	wire.Case[AllowedFolds, FoldPredicateCase]("AllowedFolds"),
	wire.Case[FoldIs, FoldPredicateCase]("FoldIs"),
)

// ConfigPredicate is evaluated against a whole product configuration.
type ConfigPredicate = wire.Sum[ConfigPredicateCase]

type ConfigPredicateCase interface{ configPredicate() }

type (
	Always           struct{}
	ForAllComponents struct {
		Predicate ComponentPredicate `json:"predicate"`
	}
	ExistsComponent struct {
		Predicate ComponentPredicate `json:"predicate"`
	}
	// ForComponent fails when the configuration has no such component.
	ForComponent struct {
		Key       shared.ComponentKey `json:"key"`
		Predicate ComponentPredicate  `json:"predicate"`
	}
	DimensionCheck struct {
		Predicate DimensionPredicate `json:"predicate"`
	}
	QuantityCheck struct {
		Predicate QuantityPredicate `json:"predicate"`
	}
	BindingCheck struct {
		Predicate BindingPredicate `json:"predicate"`
	}
	FoldCheck struct {
		Predicate FoldPredicate `json:"predicate"`
	}
	ConfigAnd struct {
		Left  ConfigPredicate `json:"left"`
		Right ConfigPredicate `json:"right"`
	}
	ConfigOr struct {
		Left  ConfigPredicate `json:"left"`
		Right ConfigPredicate `json:"right"`
	}
	ConfigNot struct {
		Inner ConfigPredicate `json:"inner"`
	}
)

func (Always) configPredicate()           {}
func (ForAllComponents) configPredicate() {}
func (ExistsComponent) configPredicate()  {}
func (ForComponent) configPredicate()     {}
func (DimensionCheck) configPredicate()   {}
func (QuantityCheck) configPredicate()    {}
func (BindingCheck) configPredicate()     {}
func (FoldCheck) configPredicate()        {}
func (ConfigAnd) configPredicate()        {}
func (ConfigOr) configPredicate()         {}
func (ConfigNot) configPredicate()        {}

var _ = wire.Register(
	wire.Case[Always, ConfigPredicateCase]("Always"),
	wire.Case[ForAllComponents, ConfigPredicateCase]("ForAllComponents"),
	wire.Case[ExistsComponent, ConfigPredicateCase]("ExistsComponent"),
	wire.Case[ForComponent, ConfigPredicateCase]("ForComponent"),
	wire.Case[DimensionCheck, ConfigPredicateCase]("DimensionCheck"),
	wire.Case[QuantityCheck, ConfigPredicateCase]("QuantityCheck"),
	wire.Case[BindingCheck, ConfigPredicateCase]("BindingCheck"),
	wire.Case[FoldCheck, ConfigPredicateCase]("FoldCheck"),
	wire.Case[ConfigAnd, ConfigPredicateCase]("And"),
	wire.Case[ConfigOr, ConfigPredicateCase]("Or"),
	wire.Case[ConfigNot, ConfigPredicateCase]("Not"),
)

// CompatibilityRule is an implication: when When holds, MustHold must hold too.
type CompatibilityRule struct {
	Id       RuleId                 `json:"id"`
	Scope    RuleScope              `json:"scope"`
	Severity RuleSeverity           `json:"severity"`
	When     ConfigPredicate        `json:"when"`
	MustHold ConfigPredicate        `json:"mustHold"`
	Reason   shared.LocalizedString `json:"reason"`
	Enabled  bool                   `json:"enabled" wire:"default"`
}

func (r *CompatibilityRule) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain CompatibilityRule
	v := plain{Enabled: true}
	err := json.UnmarshalDecode(dec, &v)
	*r = CompatibilityRule(v)
	return err
}

// CompatibilityRuleset is one published version of the rules; like [ProductCatalog] it is shared and immutable.
type CompatibilityRuleset struct {
	Version shared.Version      `json:"version"`
	Rules   []CompatibilityRule `json:"rules"`
}
