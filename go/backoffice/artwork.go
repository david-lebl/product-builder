package backoffice

import (
	"context"
	"fmt"
	"io"
	"math/rand/v2"
	"slices"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// ListOrderArtwork lists the artwork line by line.
func (f *Facade) ListOrderArtwork(ctx context.Context, token identity.SessionToken, id shared.OrderId) ([]*artwork.SubmissionView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	order, err := f.deps.Orders.GetOrder(ctx, id)
	if err != nil {
		return nil, wrapError(err)
	}
	var all []*artwork.SubmissionView
	for i := range order.Lines {
		ofLine, err := f.deps.Artwork.ListByOwner(ctx, artwork.OrderLine(id, i))
		if err != nil {
			return nil, err
		}
		all = append(all, ofLine...)
	}
	return all, nil
}

// ApproveArtwork needs override for an artwork that failed the preflight.
func (f *Facade) ApproveArtwork(ctx context.Context, token identity.SessionToken, id shared.ArtworkId, override bool) (*artwork.SubmissionView, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.Approve(ctx, id, employee.EmployeeId, override))
}

func (f *Facade) RequestArtworkChanges(ctx context.Context, token identity.SessionToken, id shared.ArtworkId, notes shared.NonEmptyString) (*artwork.SubmissionView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.RequestChanges(ctx, id, notes))
}

func (f *Facade) RejectArtwork(ctx context.Context, token identity.SessionToken, id shared.ArtworkId, reason shared.NonEmptyString) (*artwork.SubmissionView, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.Reject(ctx, id, employee.EmployeeId, reason))
}

// BeginUpload stages an upload that only the calling employee can send and claim.
func (f *Facade) BeginUpload(ctx context.Context, token identity.SessionToken, purpose artwork.UploadPurpose, fileName shared.NonEmptyString, size shared.ByteSize) (*artwork.UploadTicket, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.BeginUpload(ctx, artwork.BeginUploadCmd{
		Owner:    artwork.ByStaff(employee.EmployeeId),
		Purpose:  purpose,
		FileName: fileName,
		Size:     size,
		Uploader: artwork.UploaderStaff,
	}))
}

// ReceiveUpload takes one part; see [artwork.Service].
func (f *Facade) ReceiveUpload(ctx context.Context, token identity.SessionToken, id artwork.UploadId, part artwork.PartNumber, body io.Reader) (artwork.UploadProgress, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.ReceiveUpload(ctx, id, artwork.ByStaff(employee.EmployeeId), part, body))
}

// UploadStaffArtworkRevision claims the caller's staged uploads as a corrected revision.
func (f *Facade) UploadStaffArtworkRevision(ctx context.Context, token identity.SessionToken, orderId shared.OrderId, artworkId shared.ArtworkId, payload StaffArtworkUploadPayload) (*artwork.SubmissionView, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	return f.uploadRevision(ctx, employee, orderId, artworkId, payload)
}

func (f *Facade) uploadRevision(ctx context.Context, employee *identity.Employee, orderId shared.OrderId, artworkId shared.ArtworkId, payload StaffArtworkUploadPayload) (*artwork.SubmissionView, error) {
	existing, line, err := f.orderedArtwork(ctx, orderId, artworkId)
	if err != nil {
		return nil, err
	}
	pages := existing.LatestRevision.ExtractedSpecs.PageCount
	if payload.PageCount != nil {
		pages = *payload.PageCount
	}
	trimSize := expectedTrimSize(existing, line)
	return wrap(f.deps.Artwork.UploadRevision(ctx, artwork.UploadRevisionCmd{
		ArtworkId:      artworkId,
		File:           payload.File,
		ExtractedSpecs: payload.extractedSpecs(trimSize, pages),
		Requirement:    preflightRequirement(trimSize, pages, line),
		Uploader:       artwork.UploaderStaff,
		UploadedBy:     artwork.ByStaff(employee.EmployeeId),
	}))
}

// UploadStaffOrderLineArtwork claims the caller's staged uploads for an order line. Artwork the component already has
// gets a new revision, unless it is approved: then the new artwork replaces it.
func (f *Facade) UploadStaffOrderLineArtwork(ctx context.Context, token identity.SessionToken, orderId shared.OrderId, cmd StaffOrderLineArtworkRequest) (*artwork.SubmissionView, error) {
	employee, err := f.authorize(ctx, token, anyStaff)
	if err != nil {
		return nil, err
	}
	order, err := f.deps.Orders.GetOrder(ctx, orderId)
	if err != nil {
		return nil, wrapError(err)
	}
	line := lineAt(order, cmd.LineIndex)
	if line == nil {
		return nil, OrderFailure{wire.Of[ordering.Error](ordering.OrderLineNotFound{
			OrderId: orderId, LineId: ordering.OrderLineId(fmt.Sprintf("index-%d", cmd.LineIndex)),
		})}
	}
	owner := artwork.OrderLine(orderId, cmd.LineIndex)
	ofLine, err := f.deps.Artwork.ListByOwner(ctx, owner)
	if err != nil {
		return nil, err
	}
	i := slices.IndexFunc(ofLine, func(a *artwork.SubmissionView) bool { return a.ComponentKey == cmd.ComponentKey })
	if i >= 0 {
		if _, approved := ofLine[i].Status.V.(artwork.StatusOperatorApproved); !approved {
			return f.uploadRevision(ctx, employee, orderId, ofLine[i].Id, cmd.Payload)
		}
	}

	trimSize := line.Product.Component(cmd.ComponentKey).FinishedSize
	pages := line.Product.ExpectedArtworkPages(cmd.ComponentKey)
	if cmd.Payload.PageCount != nil {
		pages = *cmd.Payload.PageCount
	}
	view, err := f.deps.Artwork.Upload(ctx, artwork.UploadArtworkCmd{
		ArtworkId:      shared.ArtworkId(fmt.Sprintf("art-staff-%d-%d", shared.Now(ctx).Time().UnixMilli(), 1000+rand.IntN(8999))),
		Owner:          owner,
		ComponentKey:   cmd.ComponentKey,
		File:           cmd.Payload.File,
		ExtractedSpecs: cmd.Payload.extractedSpecs(trimSize, pages),
		Requirement:    preflightRequirement(trimSize, pages, line),
		UploadedBy:     artwork.ByStaff(employee.EmployeeId),
		VersionIndex:   1,
	})
	if err != nil {
		return nil, wrapError(err)
	}
	if _, err := f.deps.Orders.AttachArtwork(ctx, orderId, cmd.LineIndex, cmd.ComponentKey, view.Id); err != nil {
		return nil, wrapError(err)
	}
	return view, nil
}

// RerunArtworkPreflight checks the latest revision against what was ordered.
func (f *Facade) RerunArtworkPreflight(ctx context.Context, token identity.SessionToken, orderId shared.OrderId, artworkId shared.ArtworkId) (*artwork.SubmissionView, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	existing, line, err := f.orderedArtwork(ctx, orderId, artworkId)
	if err != nil {
		return nil, err
	}
	pages := existing.LatestRevision.ExtractedSpecs.PageCount
	if line != nil {
		pages = line.Product.ExpectedArtworkPages(existing.ComponentKey)
	}
	requirement := preflightRequirement(expectedTrimSize(existing, line), pages, line)
	return wrap(f.deps.Artwork.RunPreflight(ctx, artworkId, *requirement))
}

// orderedArtwork finds an artwork and its order line, which is nil for an artwork that has none.
func (f *Facade) orderedArtwork(ctx context.Context, orderId shared.OrderId, artworkId shared.ArtworkId) (*artwork.SubmissionView, *ordering.OrderLine, error) {
	order, err := f.deps.Orders.GetOrder(ctx, orderId)
	if err != nil {
		return nil, nil, wrapError(err)
	}
	existing, err := f.deps.Artwork.GetById(ctx, artworkId)
	if err != nil {
		return nil, nil, wrapError(err)
	}
	if owner, ok := existing.Owner.V.(artwork.OrderLineRef); ok {
		return existing, lineAt(order, owner.LineIndex), nil
	}
	return existing, nil, nil
}

func lineAt(order *ordering.OrderView, i int) *ordering.OrderLine {
	if i < 0 || i >= len(order.Lines) {
		return nil
	}
	return &order.Lines[i]
}

func expectedTrimSize(a *artwork.SubmissionView, line *ordering.OrderLine) shared.Dimension2D {
	if line == nil {
		return a.LatestRevision.ExtractedSpecs.TrimSize
	}
	return line.Product.Component(a.ComponentKey).FinishedSize
}

// preflightRequirement asks for the ordered bleed, or 3 mm without an order line. Large formats are seen from a
// distance and need only 150 DPI.
func preflightRequirement(trimSize shared.Dimension2D, pages int, line *ordering.OrderLine) *artwork.PreflightRequirement {
	bleed := shared.UncheckedNonNegativeMm(shared.Dec(3))
	if line != nil {
		bleed = line.Product.Specs.Bleed
	}
	r := artwork.NewPreflightRequirement(trimSize, bleed)
	r.ExpectedPageCount = &pages
	if large := shared.Mm(400); trimSize.Width.Cmp(large) >= 0 || trimSize.Height.Cmp(large) >= 0 {
		r.MinResolutionDpi = 150
	}
	return &r
}
