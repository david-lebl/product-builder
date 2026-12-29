// Package catalog is the public API of the catalog context: product categories, materials, finishes and printing
// methods, the compatibility rules between them, and the configuration of a product.
package catalog

import (
	"context"

	"mpbuilder/shared"
)

// Service reads, configures and administers the catalog. Business failures are of type [Error].
//
// Returned documents are shared between all callers and must not be modified. Every admin write publishes a new version
// of the whole document and returns it.
type Service interface {
	GetCatalog(ctx context.Context) (*ProductCatalog, error)
	GetCategory(ctx context.Context, id shared.CategoryId) (ProductCategory, error)
	GetMaterial(ctx context.Context, id shared.MaterialId) (Material, error)
	GetFinish(ctx context.Context, id shared.FinishId) (Finish, error)
	GetPrintingMethod(ctx context.Context, id shared.PrintingMethodId) (PrintingMethod, error)

	// CompatibleFinishes lists the finishes that may be added to a partly configured component. It evaluates the same
	// rules as Configure, leaving out those that need the specs or, without a printing method, the printing.
	CompatibleFinishes(ctx context.Context, category shared.CategoryId, component shared.ComponentKey,
		material shared.MaterialId, method *shared.PrintingMethodId, selected []shared.FinishId) ([]Finish, error)

	// FinishParameterLimits is the lowest upper bound the rules put on the numeric parameter of each finish type (for
	// example the number of creases), known before the finish is selected.
	FinishParameterLimits(ctx context.Context, category shared.CategoryId, component shared.ComponentKey,
		material shared.MaterialId, method *shared.PrintingMethodId) (map[FinishType]shared.Decimal, error)

	// Configure validates a selection and computes its geometry, imposition and weight. Several problems are reported
	// together as [ConfigurationValidationFailed].
	Configure(ctx context.Context, cmd ConfigureProductCmd) (*ConfigurationResult, error)

	GetRuleset(ctx context.Context) (*CompatibilityRuleset, error)
	UpsertCategory(ctx context.Context, category ProductCategory) (*ProductCatalog, error)
	DeleteCategory(ctx context.Context, id shared.CategoryId) (*ProductCatalog, error)
	UpsertMaterial(ctx context.Context, material Material) (*ProductCatalog, error)
	DeleteMaterial(ctx context.Context, id shared.MaterialId) (*ProductCatalog, error)
	UpsertFinish(ctx context.Context, finish Finish) (*ProductCatalog, error)
	DeleteFinish(ctx context.Context, id shared.FinishId) (*ProductCatalog, error)
	UpsertPrintingMethod(ctx context.Context, method PrintingMethod) (*ProductCatalog, error)
	DeletePrintingMethod(ctx context.Context, id shared.PrintingMethodId) (*ProductCatalog, error)
	UpsertShowcaseListing(ctx context.Context, listing ShowcaseListing) (*ProductCatalog, error)
	DeleteShowcaseListing(ctx context.Context, category shared.CategoryId) (*ProductCatalog, error)
	UpsertRule(ctx context.Context, rule CompatibilityRule) (*CompatibilityRuleset, error)
	DeleteRule(ctx context.Context, id RuleId) (*CompatibilityRuleset, error)
}
