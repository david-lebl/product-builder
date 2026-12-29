package catalog

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// ComponentPredicate is evaluated against a single component, so a rule for the body never sees the cover.
//
// Limits on printing ([AllowedProcessInks], [MaxColorsPerSide], [IsSingleSided]) hold for unprinted components; the
// Has… predicates do not.
type ComponentPredicate = wire.Sum[ComponentPredicateCase]

type ComponentPredicateCase interface{ componentPredicate() }

type (
	AnyComponent struct{}
	KeyIs        struct {
		Key shared.ComponentKey `json:"key"`
	}
	MaterialIs struct {
		MaterialId shared.MaterialId `json:"materialId"`
	}
	MaterialFamilyIs struct {
		Family MaterialFamily `json:"family"`
	}
	SurfaceCoatingIs struct {
		Coating SurfaceCoating `json:"coating"`
	}
	HasMaterialProperty struct {
		Property MaterialProperty `json:"property"`
	}
	// MinGrammage and MaxGrammage fail for materials without a grammage.
	MinGrammage struct {
		MinGsm int `json:"minGsm"`
	}
	MaxGrammage struct {
		MaxGsm int `json:"maxGsm"`
	}
	HasFinish struct {
		FinishId shared.FinishId `json:"finishId"`
	}
	HasFinishType struct {
		FinishType FinishType `json:"finishType"`
	}
	FinishCategoryCountAtMost struct {
		Category FinishCategory `json:"category"`
		MaxCount int            `json:"maxCount"`
	}
	FinishParamMax struct {
		FinishType FinishType     `json:"finishType"`
		MaxValue   shared.Decimal `json:"maxValue"`
	}
	HasPrintingProcess struct {
		ProcessType PrintingProcessType `json:"processType"`
	}
	HasPrintingMethod struct {
		MethodId shared.PrintingMethodId `json:"methodId"`
	}
	AllowedProcessInks struct {
		Inks []ProcessInk `json:"inks"`
	}
	HasSpecialInk struct {
		Ink SpecialInk `json:"ink"`
	}
	MaxColorsPerSide struct {
		Max int `json:"max"`
	}
	IsSingleSided struct{}
	IsPrintable   struct{}
	ComponentAnd  struct {
		Left  ComponentPredicate `json:"left"`
		Right ComponentPredicate `json:"right"`
	}
	ComponentOr struct {
		Left  ComponentPredicate `json:"left"`
		Right ComponentPredicate `json:"right"`
	}
	ComponentNot struct {
		Inner ComponentPredicate `json:"inner"`
	}
)

func (AnyComponent) componentPredicate()              {}
func (KeyIs) componentPredicate()                     {}
func (MaterialIs) componentPredicate()                {}
func (MaterialFamilyIs) componentPredicate()          {}
func (SurfaceCoatingIs) componentPredicate()          {}
func (HasMaterialProperty) componentPredicate()       {}
func (MinGrammage) componentPredicate()               {}
func (MaxGrammage) componentPredicate()               {}
func (HasFinish) componentPredicate()                 {}
func (HasFinishType) componentPredicate()             {}
func (FinishCategoryCountAtMost) componentPredicate() {}
func (FinishParamMax) componentPredicate()            {}
func (HasPrintingProcess) componentPredicate()        {}
func (HasPrintingMethod) componentPredicate()         {}
func (AllowedProcessInks) componentPredicate()        {}
func (HasSpecialInk) componentPredicate()             {}
func (MaxColorsPerSide) componentPredicate()          {}
func (IsSingleSided) componentPredicate()             {}
func (IsPrintable) componentPredicate()               {}
func (ComponentAnd) componentPredicate()              {}
func (ComponentOr) componentPredicate()               {}
func (ComponentNot) componentPredicate()              {}

var _ = wire.Register(
	wire.Case[AnyComponent, ComponentPredicateCase]("AnyComponent"),
	wire.Case[KeyIs, ComponentPredicateCase]("KeyIs"),
	wire.Case[MaterialIs, ComponentPredicateCase]("MaterialIs"),
	wire.Case[MaterialFamilyIs, ComponentPredicateCase]("MaterialFamilyIs"),
	wire.Case[SurfaceCoatingIs, ComponentPredicateCase]("SurfaceCoatingIs"),
	wire.Case[HasMaterialProperty, ComponentPredicateCase]("HasMaterialProperty"),
	wire.Case[MinGrammage, ComponentPredicateCase]("MinGrammage"),
	wire.Case[MaxGrammage, ComponentPredicateCase]("MaxGrammage"),
	wire.Case[HasFinish, ComponentPredicateCase]("HasFinish"),
	wire.Case[HasFinishType, ComponentPredicateCase]("HasFinishType"),
	wire.Case[FinishCategoryCountAtMost, ComponentPredicateCase]("FinishCategoryCountAtMost"),
	wire.Case[FinishParamMax, ComponentPredicateCase]("FinishParamMax"),
	wire.Case[HasPrintingProcess, ComponentPredicateCase]("HasPrintingProcess"),
	wire.Case[HasPrintingMethod, ComponentPredicateCase]("HasPrintingMethod"),
	wire.Case[AllowedProcessInks, ComponentPredicateCase]("AllowedProcessInks"),
	wire.Case[HasSpecialInk, ComponentPredicateCase]("HasSpecialInk"),
	wire.Case[MaxColorsPerSide, ComponentPredicateCase]("MaxColorsPerSide"),
	wire.Case[IsSingleSided, ComponentPredicateCase]("IsSingleSided"),
	wire.Case[IsPrintable, ComponentPredicateCase]("IsPrintable"),
	wire.Case[ComponentAnd, ComponentPredicateCase]("And"),
	wire.Case[ComponentOr, ComponentPredicateCase]("Or"),
	wire.Case[ComponentNot, ComponentPredicateCase]("Not"),
)
