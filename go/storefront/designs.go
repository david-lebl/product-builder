package storefront

import (
	"context"
	"regexp"

	"mpbuilder/apikernel"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

func (f *Facade) ListMyDesigns(ctx context.Context, token identity.SessionToken) ([]design.Summary, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.ListByOwner(ctx, owner))
}

func (f *Facade) GetDesign(ctx context.Context, token identity.SessionToken, id shared.DesignId) (*design.Project, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.Get(ctx, id, owner))
}

func (f *Facade) CreateDesign(ctx context.Context, token identity.SessionToken, r CreateDesignRequest) (*design.Project, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.Create(ctx, design.CreateCmd{Id: r.Id, Owner: owner, Name: r.Name, Document: r.Document}))
}

func (f *Facade) SaveDesign(ctx context.Context, token identity.SessionToken, id shared.DesignId, r SaveDesignRequest) (*design.Project, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.Save(ctx, design.SaveCmd{
		Id: id, Requester: owner, ExpectedRevision: r.ExpectedRevision, Name: r.Name, Document: r.Document,
	}))
}

func (f *Facade) RenameDesign(ctx context.Context, token identity.SessionToken, id shared.DesignId, r RenameDesignRequest) (*design.Project, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.Rename(ctx, id, owner, r.Name))
}

func (f *Facade) DuplicateDesign(ctx context.Context, token identity.SessionToken, id shared.DesignId, r DuplicateDesignRequest) (*design.Project, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	copyId, err := nextId[shared.DesignId](ctx, f, "dsg")
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Designs.Duplicate(ctx, id, copyId, owner, r.Name))
}

func (f *Facade) DeleteDesign(ctx context.Context, token identity.SessionToken, id shared.DesignId) error {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return err
	}
	return wrapError(f.deps.Designs.Delete(ctx, id, owner))
}

// CheckDesignAssets returns the photos that need not be uploaded again, in the order asked for.
func (f *Facade) CheckDesignAssets(ctx context.Context, token identity.SessionToken, r CheckDesignAssetsRequest) (CheckDesignAssetsResponse, error) {
	response := CheckDesignAssetsResponse{}
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return response, err
	}
	known, err := f.deps.Designs.CheckAssets(ctx, owner, r.Sha256s)
	if err != nil {
		return response, wrapError(err)
	}
	listed := map[shared.Sha256Digest]bool{}
	for _, sha256 := range r.Sha256s {
		if record, ok := known[sha256]; ok && !listed[sha256] {
			listed[sha256] = true
			response.Assets = append(response.Assets, record)
		}
	}
	return response, nil
}

// RegisterDesignAsset claims a staged photo for the shopper's designs.
func (f *Facade) RegisterDesignAsset(ctx context.Context, token identity.SessionToken, r RegisterDesignAssetRequest) (*design.AssetRecord, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	fileName, stored, err := f.deps.Artwork.ClaimDesignAssetUpload(ctx, r.UploadId, artwork.ByShopper(owner), design.AssetKey)
	if err != nil {
		return nil, wrapError(err)
	}
	return wrap(f.deps.Designs.RegisterAsset(ctx, design.RegisterAssetCmd{
		Owner: owner, FileName: fileName, StorageKey: stored.Key, Format: stored.Format, Size: stored.Size,
		Sha256: stored.Sha256, PixelWidth: r.PixelWidth, PixelHeight: r.PixelHeight,
	}))
}

// OpenDesignAsset streams the original of a photo; the caller closes it.
func (f *Facade) OpenDesignAsset(ctx context.Context, token identity.SessionToken, id design.AssetId) (*design.AssetRecord, *shared.BlobContent, error) {
	owner, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, nil, err
	}
	record, content, err := f.deps.Designs.OpenAsset(ctx, id, owner)
	return record, content, wrapError(err)
}

var unsafeInFileName = regexp.MustCompile(`[^A-Za-z0-9._-]`)

func (f *Facade) downloadDesignAsset(ctx context.Context, token identity.SessionToken, id design.AssetId) (apikernel.Download, error) {
	record, content, err := f.OpenDesignAsset(ctx, token, id)
	if err != nil {
		return apikernel.Download{}, err
	}
	disposition := "attachment"
	if record.Format.InlineSafe() {
		disposition = "inline"
	}
	return apikernel.Download{Content: content, Headers: map[string]string{
		"Content-Disposition":     disposition + `; filename="` + unsafeInFileName.ReplaceAllString(string(record.FileName), "_") + `"`,
		"X-Content-Type-Options":  "nosniff",
		"Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
		"Cache-Control":           "private, max-age=3600",
	}}, nil
}
