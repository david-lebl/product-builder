package pricing

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// InkBillingKey tells inks apart for billing: "4+W/0" costs more than "4/1".
type InkBillingKey struct {
	FrontNotation string `json:"frontNotation"`
	BackNotation  string `json:"backNotation"`
}

func (k InkBillingKey) Notation() string { return k.FrontNotation + "/" + k.BackNotation }

func (k InkBillingKey) String() string {
	return fmt.Sprintf("InkBillingKey(%s,%s)", k.FrontNotation, k.BackNotation)
}

// Target is what a rate prices. String gives the notation used in error messages.
type Target = wire.Sum[TargetCase]

type TargetCase interface {
	fmt.Stringer
	target()
}

type (
	// MaterialRate without a stock format prices the material in every format.
	MaterialRate struct {
		MaterialId    shared.MaterialId     `json:"materialId"`
		StockFormatId *shared.StockFormatId `json:"stockFormatId,omitzero"`
	}
	InkRate struct {
		PrintingMethodId shared.PrintingMethodId `json:"printingMethodId"`
		InkKey           InkBillingKey           `json:"inkKey"`
	}
	FinishRate struct {
		FinishId        shared.FinishId `json:"finishId"`
		MultiplyBySides bool            `json:"multiplyBySides" wire:"default"`
	}
	FinishTypeRate struct {
		FinishTypeKey   string `json:"finishTypeKey"`
		MultiplyBySides bool   `json:"multiplyBySides" wire:"default"`
	}
	PrintingMethodRate struct {
		PrintingMethodId shared.PrintingMethodId `json:"printingMethodId"`
	}
	PrintingProcessRate struct {
		ProcessKey string `json:"processKey"`
	}
	FoldRate struct {
		FoldKey string `json:"foldKey"`
	}
	BindingRate struct {
		BindingKey string `json:"bindingKey"`
	}
	CategoryRate struct {
		CategoryId shared.CategoryId `json:"categoryId"`
	}
	GuillotineCutting struct{}
	// VersionChange prices each artwork version after the first.
	VersionChange struct{}
)

var _ = wire.Register(
	wire.Case[MaterialRate, TargetCase]("MaterialRate"),
	wire.Case[InkRate, TargetCase]("InkRate"),
	wire.Case[FinishRate, TargetCase]("FinishRate"),
	wire.Case[FinishTypeRate, TargetCase]("FinishTypeRate"),
	wire.Case[PrintingMethodRate, TargetCase]("PrintingMethodRate"),
	wire.Case[PrintingProcessRate, TargetCase]("PrintingProcessRate"),
	wire.Case[FoldRate, TargetCase]("FoldRate"),
	wire.Case[BindingRate, TargetCase]("BindingRate"),
	wire.Case[CategoryRate, TargetCase]("CategoryRate"),
	wire.Case[GuillotineCutting, TargetCase]("GuillotineCutting"),
	wire.Case[VersionChange, TargetCase]("VersionChange"),
)

func (MaterialRate) target()        {}
func (InkRate) target()             {}
func (FinishRate) target()          {}
func (FinishTypeRate) target()      {}
func (PrintingMethodRate) target()  {}
func (PrintingProcessRate) target() {}
func (FoldRate) target()            {}
func (BindingRate) target()         {}
func (CategoryRate) target()        {}
func (GuillotineCutting) target()   {}
func (VersionChange) target()       {}

func (t MaterialRate) String() string {
	if t.StockFormatId == nil {
		return fmt.Sprintf("MaterialRate(%s,None)", t.MaterialId)
	}
	return fmt.Sprintf("MaterialRate(%s,Some(%s))", t.MaterialId, *t.StockFormatId)
}

func (t InkRate) String() string { return fmt.Sprintf("InkRate(%s,%s)", t.PrintingMethodId, t.InkKey) }
func (t FinishRate) String() string {
	return fmt.Sprintf("FinishRate(%s,%t)", t.FinishId, t.MultiplyBySides)
}
func (t FinishTypeRate) String() string {
	return fmt.Sprintf("FinishTypeRate(%s,%t)", t.FinishTypeKey, t.MultiplyBySides)
}
func (t PrintingMethodRate) String() string {
	return fmt.Sprintf("PrintingMethodRate(%s)", t.PrintingMethodId)
}
func (t PrintingProcessRate) String() string {
	return fmt.Sprintf("PrintingProcessRate(%s)", t.ProcessKey)
}
func (t FoldRate) String() string        { return fmt.Sprintf("FoldRate(%s)", t.FoldKey) }
func (t BindingRate) String() string     { return fmt.Sprintf("BindingRate(%s)", t.BindingKey) }
func (t CategoryRate) String() string    { return fmt.Sprintf("CategoryRate(%s)", t.CategoryId) }
func (GuillotineCutting) String() string { return "GuillotineCutting" }
func (VersionChange) String() string     { return "VersionChange" }
