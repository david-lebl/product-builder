package storefront

import (
	"context"
	"fmt"
	"io"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

type BeginUploadRequest = apikernel.BeginUploadRequest[artwork.UploadPurpose]

// BeginUpload stages an upload for the shopper and says where to send its bytes.
func (f *Facade) BeginUpload(ctx context.Context, token identity.SessionToken, r BeginUploadRequest) (apikernel.UploadInstruction, error) {
	none := apikernel.UploadInstruction{}
	s, err := f.shopper(ctx, token)
	if err != nil {
		return none, err
	}
	ticket, err := f.deps.Artwork.BeginUpload(ctx, artwork.BeginUploadCmd{
		Owner: artwork.ByShopper(s.id), Purpose: r.Purpose, FileName: r.FileName, Size: r.SizeBytes, Uploader: s.uploader(),
	})
	if err != nil {
		return none, wrapError(err)
	}
	id := string(ticket.Id)
	switch target := ticket.Target.V.(type) {
	case artwork.ThroughApi:
		return apikernel.UploadInParts(id, BasePath+"/uploads/"+id+"/parts/", target.PartSize, ticket.ExpiresAt), nil
	case artwork.Direct:
		return apikernel.UploadInOneRequest(id, target.Request), nil
	default:
		panic(fmt.Sprintf("unknown upload target %T", target))
	}
}

func (f *Facade) ReceiveUpload(ctx context.Context, token identity.SessionToken, id artwork.UploadId, part artwork.PartNumber, body io.Reader) (apikernel.UploadReceipt, error) {
	none := apikernel.UploadReceipt{}
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return none, err
	}
	progress, err := f.deps.Artwork.ReceiveUpload(ctx, id, artwork.ByShopper(owner), part, body)
	if err != nil {
		return none, wrapError(err)
	}
	switch p := progress.(type) {
	case artwork.PartStored:
		return apikernel.PartStored(string(p.Id), int(p.Next)), nil
	case artwork.UploadComplete:
		return apikernel.UploadComplete(string(p.Upload.Id), p.Upload.FileName, p.Upload.Content), nil
	default:
		panic(fmt.Sprintf("unknown upload progress %T", p))
	}
}

// UploadDraftArtwork claims staged uploads as a draft of the shopper, to be attached to a cart line.
func (f *Facade) UploadDraftArtwork(ctx context.Context, token identity.SessionToken, r DraftArtworkRequest) (*artwork.SubmissionView, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	pages := 1
	if r.ExpectedPageCount != nil {
		pages = *r.ExpectedPageCount
	}
	cmd := artwork.UploadArtworkCmd{
		Owner:          artwork.DraftOf(s.id),
		ComponentKey:   r.ComponentKey,
		File:           r.Payload.File,
		ExtractedSpecs: r.Payload.extractedSpecs(r.ExpectedTrimSize, pages),
		Requirement:    preflightRequirement(r.ExpectedTrimSize, r.ExpectedPageCount, nil),
		UploadedBy:     artwork.ByShopper(s.id),
		VersionIndex:   1,
	}
	if id := r.Payload.DesignId; id != nil {
		if _, err := f.deps.Designs.Get(ctx, *id, s.id); err != nil {
			return nil, wrapError(err)
		}
		cmd.Source.V = artwork.DesignStudio{DesignId: *id}
	}
	return f.uploadArtwork(ctx, cmd)
}

func (f *Facade) uploadArtwork(ctx context.Context, cmd artwork.UploadArtworkCmd) (_ *artwork.SubmissionView, err error) {
	if cmd.ArtworkId, err = nextId[shared.ArtworkId](ctx, f, "art"); err != nil {
		return nil, err
	}
	return wrap(f.deps.Artwork.Upload(ctx, cmd))
}

// largeFormatMm is the side length from which a product is viewed from a distance and needs less resolution.
var largeFormatMm = shared.Mm(400)

// preflightRequirement asks for 3 mm of bleed unless the order says otherwise.
func preflightRequirement(trimSize shared.Dimension2D, pageCount *int, bleed *shared.NonNegativeMm) *artwork.PreflightRequirement {
	if bleed == nil {
		bleed = shared.Ptr(shared.UncheckedNonNegativeMm(shared.Dec(3)))
	}
	r := artwork.NewPreflightRequirement(trimSize, *bleed)
	r.ExpectedPageCount = pageCount
	if trimSize.Width.Cmp(largeFormatMm) >= 0 || trimSize.Height.Cmp(largeFormatMm) >= 0 {
		r.MinResolutionDpi = 150
	}
	return &r
}

// DeleteDraftArtwork discards a draft. A draft on a cart line is kept: a configurator that reopened the line only lets go
// of it.
func (f *Facade) DeleteDraftArtwork(ctx context.Context, token identity.SessionToken, id shared.ArtworkId) error {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return err
	}
	view, err := f.findArtwork(ctx, id)
	if err != nil {
		return err
	}
	if view == nil || view.Owner != artwork.DraftOf(owner) {
		return DraftArtworkNotOwned{id}
	}
	cart, err := f.deps.Carts.GetCart(ctx, owner)
	if err != nil || usedInCart(cart, id, "") {
		return wrapError(err)
	}
	return wrapError(f.deps.Artwork.DeleteDraft(ctx, id))
}

// ListOrderArtworks sorts by order line.
func (f *Facade) ListOrderArtworks(ctx context.Context, token identity.SessionToken, access OrderAccess) ([]*artwork.SubmissionView, error) {
	_, order, err := f.openOrder(ctx, token, access)
	if err != nil {
		return nil, err
	}
	var all []*artwork.SubmissionView
	for i := range order.Lines {
		views, err := f.deps.Artwork.ListByOwner(ctx, artwork.OrderLine(order.Id, i))
		if err != nil {
			return nil, wrapError(err)
		}
		all = append(all, views...)
	}
	return all, nil
}

// UploadOrderLineArtwork claims staged uploads as the artwork of an order line until the order is accepted. It adds a
// revision when the component already has artwork.
func (f *Facade) UploadOrderLineArtwork(ctx context.Context, token identity.SessionToken, access OrderAccess, r OrderLineArtworkRequest) (*artwork.SubmissionView, error) {
	s, order, err := f.openOrder(ctx, token, access)
	if err != nil {
		return nil, err
	}
	if !ordering.KindOf(order.Status).AllowsCustomerArtworkUpload() {
		return nil, OrderAlreadyAcceptedForArtwork{order.Id, order.Status}
	}
	if r.LineIndex < 0 || r.LineIndex >= len(order.Lines) {
		return nil, wrapError(ordering.OrderLineNotFound{
			OrderId: order.Id, LineId: ordering.OrderLineId(fmt.Sprintf("index-%d", r.LineIndex)),
		})
	}
	owner := artwork.OrderLine(order.Id, r.LineIndex)
	existing, err := f.deps.Artwork.ListByOwner(ctx, owner)
	if err != nil {
		return nil, wrapError(err)
	}
	for _, view := range existing {
		if view.ComponentKey == r.ComponentKey {
			return f.reviseOrderArtwork(ctx, s, order, view, r.Payload)
		}
	}

	product := &order.Lines[r.LineIndex].Product
	size, pages := product.Component(r.ComponentKey).FinishedSize, product.ExpectedArtworkPages(r.ComponentKey)
	view, err := f.uploadArtwork(ctx, artwork.UploadArtworkCmd{
		Owner:          owner,
		ComponentKey:   r.ComponentKey,
		File:           r.Payload.File,
		ExtractedSpecs: r.Payload.extractedSpecs(size, pages),
		Requirement:    preflightRequirement(size, &pages, &product.Specs.Bleed),
		UploadedBy:     artwork.ByShopper(s.id),
		VersionIndex:   1,
	})
	if err != nil {
		return nil, err
	}
	if _, err := f.deps.Orders.AttachArtwork(ctx, order.Id, r.LineIndex, r.ComponentKey, view.Id); err != nil {
		return nil, wrapError(err)
	}
	return view, nil
}

// ReuploadOrderArtwork claims staged uploads as a new revision of an artwork of the order.
func (f *Facade) ReuploadOrderArtwork(ctx context.Context, token identity.SessionToken, access OrderAccess, id shared.ArtworkId, payload ArtworkUploadPayload) (*artwork.SubmissionView, error) {
	s, order, err := f.openOrder(ctx, token, access)
	if err != nil {
		return nil, err
	}
	existing, err := f.deps.Artwork.GetById(ctx, id)
	if err != nil {
		return nil, wrapError(err)
	}
	return f.reviseOrderArtwork(ctx, s, order, existing, payload)
}

// reviseOrderArtwork is allowed until the order is accepted, and later as long as prepress waits for a better file.
func (f *Facade) reviseOrderArtwork(ctx context.Context, s *shopper, order *ordering.OrderView, existing *artwork.SubmissionView, payload ArtworkUploadPayload) (*artwork.SubmissionView, error) {
	owner, ok := existing.Owner.V.(artwork.OrderLineRef)
	if !ok || owner.OrderId != order.Id {
		return nil, OrderNotOwned{order.Id}
	}
	kind := ordering.KindOf(order.Status)
	if !kind.AllowsCustomerArtworkUpload() && (kind.IsTerminal() || !needsRevision(existing)) {
		return nil, OrderAlreadyAcceptedForArtwork{order.Id, order.Status}
	}
	specs := &existing.LatestRevision.ExtractedSpecs
	size, bleed := specs.TrimSize, (*shared.NonNegativeMm)(nil)
	if i := owner.LineIndex; i >= 0 && i < len(order.Lines) {
		product := &order.Lines[i].Product
		size, bleed = product.Component(existing.ComponentKey).FinishedSize, &product.Specs.Bleed
	}
	return wrap(f.deps.Artwork.UploadRevision(ctx, artwork.UploadRevisionCmd{
		ArtworkId:      existing.Id,
		File:           payload.File,
		ExtractedSpecs: payload.extractedSpecs(size, specs.PageCount),
		Requirement:    preflightRequirement(size, &specs.PageCount, bleed),
		Uploader:       s.uploader(),
		UploadedBy:     artwork.ByShopper(s.id),
	}))
}

func needsRevision(v *artwork.SubmissionView) bool {
	switch v.Status.V.(type) {
	case artwork.StatusChangesRequested, artwork.StatusPreflightFailed:
		return true
	}
	return false
}
