package backoffice

import (
	"context"
	"fmt"
	"slices"

	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

func (f *Facade) ListProductionProfiles(ctx context.Context, token identity.SessionToken) ([]design.ProductionProfile, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Production.ListProfiles(), nil
}

func (f *Facade) ListOrderDesignSnapshots(ctx context.Context, token identity.SessionToken, id shared.OrderId) ([]*design.Snapshot, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	if _, err := f.deps.Orders.GetOrder(ctx, id); err != nil {
		return nil, wrapError(err)
	}
	return f.deps.Designs.ListSnapshotsByOrder(ctx, id)
}

func (f *Facade) ListOrderProductionOutputs(ctx context.Context, token identity.SessionToken, id shared.OrderId) ([]*design.ProductionOutput, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	if _, err := f.deps.Orders.GetOrder(ctx, id); err != nil {
		return nil, wrapError(err)
	}
	return f.deps.Production.ListByOrder(ctx, id)
}

// GenerateProductionPdf renders a snapshot of the order for a press or cutter. A render that fails is a Failed output,
// not an error.
func (f *Facade) GenerateProductionPdf(ctx context.Context, token identity.SessionToken, orderId shared.OrderId, cmd GenerateProductionPdfRequest) (*design.ProductionOutput, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	order, err := f.deps.Orders.GetOrder(ctx, orderId)
	if err != nil {
		return nil, wrapError(err)
	}
	snapshot, err := f.deps.Designs.GetSnapshot(ctx, cmd.SnapshotId)
	if err != nil {
		return nil, wrapError(err)
	}
	if snapshot.OrderId != order.Id {
		return nil, DesignFailure{wire.Of[design.Error](design.SnapshotNotFound{SnapshotId: cmd.SnapshotId})}
	}
	n, err := f.deps.Ids.Next(ctx)
	if err != nil {
		return nil, err
	}
	line := lineAt(order, snapshot.LineIndex)
	return wrap(f.deps.Production.Generate(ctx, design.GenerateProductionPdfCmd{
		OutputId:               design.ProductionOutputId(fmt.Sprintf("pout-%d", n)),
		SnapshotId:             snapshot.Id,
		ProfileId:              cmd.ProfileId,
		RequestedBy:            &employee.EmployeeId,
		IncludeWhiteUnderprint: line != nil && printsWhite(line.Product.Component(snapshot.ComponentKey).Ink),
	}))
}

func printsWhite(ink *ordering.InkSnapshot) bool {
	return ink != nil && (slices.Contains(ink.Front.SpecialInks, ordering.SpecialWhite) ||
		slices.Contains(ink.Back.SpecialInks, ordering.SpecialWhite))
}

// DownloadProductionFile streams a generated PDF; the caller closes it.
func (f *Facade) DownloadProductionFile(ctx context.Context, token identity.SessionToken, id design.ProductionOutputId, role design.ProductionFileRole) (*design.ProductionFile, *shared.BlobContent, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, nil, err
	}
	file, content, err := f.deps.Production.OpenFile(ctx, id, role)
	return file, content, wrapError(err)
}
