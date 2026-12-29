package catalog

import (
	"fmt"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a business failure of the catalog context.
type Error interface {
	error
	catalogError()
}

type (
	CategoryNotFound struct {
		CategoryId shared.CategoryId `json:"categoryId"`
	}
	MaterialNotFound struct {
		MaterialId shared.MaterialId `json:"materialId"`
	}
	FinishNotFound struct {
		FinishId shared.FinishId `json:"finishId"`
	}
	PrintingMethodNotFound struct {
		MethodId shared.PrintingMethodId `json:"methodId"`
	}
	CategoryDisabled struct {
		CategoryId shared.CategoryId `json:"categoryId"`
	}
	MaterialDisabled struct {
		MaterialId shared.MaterialId `json:"materialId"`
	}
	FinishDisabled struct {
		FinishId shared.FinishId `json:"finishId"`
	}
	PrintingMethodDisabled struct {
		MethodId shared.PrintingMethodId `json:"methodId"`
	}
	MissingRequiredComponent struct {
		CategoryId shared.CategoryId   `json:"categoryId"`
		Key        shared.ComponentKey `json:"key"`
	}
	UnexpectedComponent struct {
		CategoryId shared.CategoryId   `json:"categoryId"`
		Key        shared.ComponentKey `json:"key"`
	}
	DuplicateComponent struct {
		Key shared.ComponentKey `json:"key"`
	}
	MaterialNotAllowed struct {
		CategoryId shared.CategoryId   `json:"categoryId"`
		Key        shared.ComponentKey `json:"key"`
		MaterialId shared.MaterialId   `json:"materialId"`
	}
	FinishNotAllowed struct {
		CategoryId shared.CategoryId   `json:"categoryId"`
		Key        shared.ComponentKey `json:"key"`
		FinishId   shared.FinishId     `json:"finishId"`
	}
	PrintingMethodNotAllowed struct {
		CategoryId shared.CategoryId       `json:"categoryId"`
		Key        shared.ComponentKey     `json:"key"`
		MethodId   shared.PrintingMethodId `json:"methodId"`
	}
	MissingPrintSpec struct {
		Key shared.ComponentKey `json:"key"`
	}
	UnexpectedPrintSpec struct {
		Key shared.ComponentKey `json:"key"`
	}
	InkExceedsMethodColorLimit struct {
		MethodId   shared.PrintingMethodId `json:"methodId"`
		Key        shared.ComponentKey     `json:"key"`
		Actual     int                     `json:"actual"`
		MaxAllowed int                     `json:"maxAllowed"`
	}
	DoubleSidedNotSupported struct {
		MethodId shared.PrintingMethodId `json:"methodId"`
		Key      shared.ComponentKey     `json:"key"`
	}
	UnsupportedSpecialInk struct {
		MethodId shared.PrintingMethodId `json:"methodId"`
		Key      shared.ComponentKey     `json:"key"`
		Ink      SpecialInk              `json:"ink"`
	}
	InvalidFinishSide struct {
		FinishId shared.FinishId `json:"finishId"`
		Detail   string          `json:"detail"`
	}
	InvalidFinishParameters struct {
		FinishId shared.FinishId `json:"finishId"`
		Detail   string          `json:"detail"`
	}
	MissingRequiredSpecification struct {
		CategoryId shared.CategoryId `json:"categoryId"`
		SpecName   string            `json:"specName"`
	}
	FlatSizeExceedsAllStockFormats struct {
		Key        shared.ComponentKey `json:"key"`
		MaterialId shared.MaterialId   `json:"materialId"`
		FlatSize   shared.Dimension2D  `json:"flatSize"`
	}
	RuleViolation struct {
		RuleId RuleId                 `json:"ruleId"`
		Reason shared.LocalizedString `json:"reason"`
	}
	RuleNotFound struct {
		RuleId RuleId `json:"ruleId"`
	}
	EntityInUse struct {
		EntityType string   `json:"entityType"`
		EntityId   string   `json:"entityId"`
		UsedBy     []string `json:"usedBy"`
	}
	// ConfigurationValidationFailed holds all problems found by [Service.Configure]; a single one is returned as is.
	ConfigurationValidationFailed struct {
		Errors wire.NonEmpty[wire.Sum[Error]] `json:"errors"`
	}
)

func (CategoryNotFound) catalogError()               {}
func (MaterialNotFound) catalogError()               {}
func (FinishNotFound) catalogError()                 {}
func (PrintingMethodNotFound) catalogError()         {}
func (CategoryDisabled) catalogError()               {}
func (MaterialDisabled) catalogError()               {}
func (FinishDisabled) catalogError()                 {}
func (PrintingMethodDisabled) catalogError()         {}
func (MissingRequiredComponent) catalogError()       {}
func (UnexpectedComponent) catalogError()            {}
func (DuplicateComponent) catalogError()             {}
func (MaterialNotAllowed) catalogError()             {}
func (FinishNotAllowed) catalogError()               {}
func (PrintingMethodNotAllowed) catalogError()       {}
func (MissingPrintSpec) catalogError()               {}
func (UnexpectedPrintSpec) catalogError()            {}
func (InkExceedsMethodColorLimit) catalogError()     {}
func (DoubleSidedNotSupported) catalogError()        {}
func (UnsupportedSpecialInk) catalogError()          {}
func (InvalidFinishSide) catalogError()              {}
func (InvalidFinishParameters) catalogError()        {}
func (MissingRequiredSpecification) catalogError()   {}
func (FlatSizeExceedsAllStockFormats) catalogError() {}
func (RuleViolation) catalogError()                  {}
func (RuleNotFound) catalogError()                   {}
func (EntityInUse) catalogError()                    {}
func (ConfigurationValidationFailed) catalogError()  {}

var _ = wire.Register(
	wire.Case[CategoryNotFound, Error]("CategoryNotFound"),
	wire.Case[MaterialNotFound, Error]("MaterialNotFound"),
	wire.Case[FinishNotFound, Error]("FinishNotFound"),
	wire.Case[PrintingMethodNotFound, Error]("PrintingMethodNotFound"),
	wire.Case[CategoryDisabled, Error]("CategoryDisabled"),
	wire.Case[MaterialDisabled, Error]("MaterialDisabled"),
	wire.Case[FinishDisabled, Error]("FinishDisabled"),
	wire.Case[PrintingMethodDisabled, Error]("PrintingMethodDisabled"),
	wire.Case[MissingRequiredComponent, Error]("MissingRequiredComponent"),
	wire.Case[UnexpectedComponent, Error]("UnexpectedComponent"),
	wire.Case[DuplicateComponent, Error]("DuplicateComponent"),
	wire.Case[MaterialNotAllowed, Error]("MaterialNotAllowed"),
	wire.Case[FinishNotAllowed, Error]("FinishNotAllowed"),
	wire.Case[PrintingMethodNotAllowed, Error]("PrintingMethodNotAllowed"),
	wire.Case[MissingPrintSpec, Error]("MissingPrintSpec"),
	wire.Case[UnexpectedPrintSpec, Error]("UnexpectedPrintSpec"),
	wire.Case[InkExceedsMethodColorLimit, Error]("InkExceedsMethodColorLimit"),
	wire.Case[DoubleSidedNotSupported, Error]("DoubleSidedNotSupported"),
	wire.Case[UnsupportedSpecialInk, Error]("UnsupportedSpecialInk"),
	wire.Case[InvalidFinishSide, Error]("InvalidFinishSide"),
	wire.Case[InvalidFinishParameters, Error]("InvalidFinishParameters"),
	wire.Case[MissingRequiredSpecification, Error]("MissingRequiredSpecification"),
	wire.Case[FlatSizeExceedsAllStockFormats, Error]("FlatSizeExceedsAllStockFormats"),
	wire.Case[RuleViolation, Error]("RuleViolation"),
	wire.Case[RuleNotFound, Error]("RuleNotFound"),
	wire.Case[EntityInUse, Error]("EntityInUse"),
	wire.Case[ConfigurationValidationFailed, Error]("ConfigurationValidationFailed"),
)

func (e CategoryNotFound) Error() string {
	return fmt.Sprintf("Category '%s' not found", e.CategoryId)
}

func (e MaterialNotFound) Error() string {
	return fmt.Sprintf("Material '%s' not found", e.MaterialId)
}

func (e FinishNotFound) Error() string {
	return fmt.Sprintf("Finish '%s' not found", e.FinishId)
}

func (e PrintingMethodNotFound) Error() string {
	return fmt.Sprintf("Printing method '%s' not found", e.MethodId)
}

func (e CategoryDisabled) Error() string {
	return fmt.Sprintf("Category '%s' is currently disabled", e.CategoryId)
}

func (e MaterialDisabled) Error() string {
	return fmt.Sprintf("Material '%s' is currently disabled", e.MaterialId)
}

func (e FinishDisabled) Error() string {
	return fmt.Sprintf("Finish '%s' is currently disabled", e.FinishId)
}

func (e PrintingMethodDisabled) Error() string {
	return fmt.Sprintf("Printing method '%s' is currently disabled", e.MethodId)
}

func (e MissingRequiredComponent) Error() string {
	return fmt.Sprintf("Category '%s' requires component '%s'", e.CategoryId, e.Key)
}

func (e UnexpectedComponent) Error() string {
	return fmt.Sprintf("Component '%s' is not defined for category '%s'", e.Key, e.CategoryId)
}

func (e DuplicateComponent) Error() string {
	return fmt.Sprintf("Duplicate component '%s' in configuration", e.Key)
}

func (e MaterialNotAllowed) Error() string {
	return fmt.Sprintf("Material '%s' is not allowed for '%s/%s'", e.MaterialId, e.CategoryId, e.Key)
}

func (e FinishNotAllowed) Error() string {
	return fmt.Sprintf("Finish '%s' is not allowed for '%s/%s'", e.FinishId, e.CategoryId, e.Key)
}

func (e PrintingMethodNotAllowed) Error() string {
	return fmt.Sprintf("Printing method '%s' is not allowed for '%s/%s'", e.MethodId, e.CategoryId, e.Key)
}

func (e MissingPrintSpec) Error() string {
	return fmt.Sprintf("Printable component '%s' requires printing method and ink configuration", e.Key)
}

func (e UnexpectedPrintSpec) Error() string {
	return fmt.Sprintf("Non-printable component '%s' must not carry printing method or ink", e.Key)
}

func (e InkExceedsMethodColorLimit) Error() string {
	return fmt.Sprintf("Ink colors (%d) on '%s' exceed method '%s' limit (%d)", e.Actual, e.Key, e.MethodId, e.MaxAllowed)
}

func (e DoubleSidedNotSupported) Error() string {
	return fmt.Sprintf("Printing method '%s' does not support double-sided printing on '%s'", e.MethodId, e.Key)
}

func (e UnsupportedSpecialInk) Error() string {
	return fmt.Sprintf("Printing method '%s' does not support special ink %s on '%s'", e.MethodId, e.Ink, e.Key)
}

func (e InvalidFinishSide) Error() string {
	return fmt.Sprintf("Invalid finish side for '%s': %s", e.FinishId, e.Detail)
}

func (e InvalidFinishParameters) Error() string {
	return fmt.Sprintf("Invalid finish parameters for '%s': %s", e.FinishId, e.Detail)
}

func (e MissingRequiredSpecification) Error() string {
	return fmt.Sprintf("Category '%s' requires specification: %s", e.CategoryId, e.SpecName)
}

func (e FlatSizeExceedsAllStockFormats) Error() string {
	return fmt.Sprintf("Flat size %s×%smm on '%s' exceeds all stock formats of '%s'", e.FlatSize.Width, e.FlatSize.Height, e.Key, e.MaterialId)
}

func (e RuleViolation) Error() string {
	return fmt.Sprintf("Rule '%s' violated: %s", e.RuleId, e.Reason.In(shared.En))
}

func (e RuleNotFound) Error() string {
	return fmt.Sprintf("Rule '%s' not found", e.RuleId)
}

func (e EntityInUse) Error() string {
	return fmt.Sprintf("Cannot delete %s '%s': still referenced by %s", e.EntityType, e.EntityId, strings.Join(e.UsedBy, ", "))
}

func (e ConfigurationValidationFailed) Error() string {
	messages := make([]string, len(e.Errors))
	for i, err := range e.Errors {
		messages[i] = err.V.Error()
	}
	return fmt.Sprintf("Configuration failed with %d error(s): %s", len(e.Errors), strings.Join(messages, "; "))
}
