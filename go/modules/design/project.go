package design

import (
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type Status = wire.Sum[StatusCase]

type StatusCase interface{ status() }

type (
	Draft struct{}
	// Submitted designs are the artwork of a cart or order line; further edits happen on a copy.
	Submitted struct {
		ArtworkId   shared.ArtworkId `json:"artworkId"`
		SubmittedAt shared.Instant   `json:"submittedAt"`
	}
	// Archived designs were submitted and then deleted by their owner. Production still reads them.
	Archived struct{}
)

func (Draft) status()     {}
func (Submitted) status() {}
func (Archived) status()  {}

var _ = wire.Register(
	wire.Case[Draft, StatusCase]("Draft"),
	wire.Case[Submitted, StatusCase]("Submitted"),
	wire.Case[Archived, StatusCase]("Archived"),
)

// Project is a design with its owner and history.
type Project struct {
	Id        shared.DesignId `json:"id"`
	Name      string          `json:"name"`
	Owner     shared.Shopper  `json:"owner"`
	Document  Document        `json:"document"`
	Revision  int64           `json:"revision"`
	Status    Status          `json:"status"`
	CreatedAt shared.Instant  `json:"createdAt"`
	UpdatedAt shared.Instant  `json:"updatedAt"`
}

func (p *Project) IsEditable() bool {
	_, draft := p.Status.V.(Draft)
	return draft
}

func (p *Project) Summary() Summary {
	return Summary{
		Id:           p.Id,
		Name:         p.Name,
		ProductKind:  p.Document.Product.Kind,
		CategoryId:   p.Document.Product.CategoryId,
		TrimWidthMm:  p.Document.Format.TrimWidthMm,
		TrimHeightMm: p.Document.Format.TrimHeightMm,
		PageCount:    len(p.Document.Pages),
		Revision:     p.Revision,
		Status:       p.Status,
		CreatedAt:    p.CreatedAt,
		UpdatedAt:    p.UpdatedAt,
	}
}

// Summary is a row of "My designs".
type Summary struct {
	Id           shared.DesignId    `json:"id"`
	Name         string             `json:"name"`
	ProductKind  ProductKind        `json:"productKind"`
	CategoryId   *shared.CategoryId `json:"categoryId,omitzero"`
	TrimWidthMm  float64            `json:"trimWidthMm"`
	TrimHeightMm float64            `json:"trimHeightMm"`
	PageCount    int                `json:"pageCount"`
	Revision     int64              `json:"revision"`
	Status       Status             `json:"status"`
	CreatedAt    shared.Instant     `json:"createdAt"`
	UpdatedAt    shared.Instant     `json:"updatedAt"`
}

// AssetRecord is an uploaded photo original. Its bytes are private to the shoppers who uploaded it.
type AssetRecord struct {
	Id          AssetId               `json:"id"`
	Sha256      shared.Sha256Digest   `json:"sha256"`
	StorageKey  shared.BlobKey        `json:"storageKey"`
	FileName    shared.NonEmptyString `json:"fileName"`
	Format      shared.FileFormat     `json:"format"`
	PixelWidth  int                   `json:"pixelWidth"`
	PixelHeight int                   `json:"pixelHeight"`
	Size        shared.ByteSize       `json:"size"`
	CreatedAt   shared.Instant        `json:"createdAt"`
}

// AssetIdOf is the id of the photo with this content. The browser editor computes the same one.
func AssetIdOf(sha256 shared.Sha256Digest) AssetId { return AssetId("img-" + sha256[:24]) }

// Snapshot is a design frozen at checkout, so that later edits never reach a placed order.
type Snapshot struct {
	Id             shared.DesignSnapshotId `json:"id"`
	DesignId       shared.DesignId         `json:"designId"`
	SourceRevision int64                   `json:"sourceRevision"`
	Name           string                  `json:"name"`
	Document       Document                `json:"document"`
	OrderId        shared.OrderId          `json:"orderId"`
	LineIndex      int                     `json:"lineIndex"`
	ComponentKey   shared.ComponentKey     `json:"componentKey"`
	ArtworkId      shared.ArtworkId        `json:"artworkId"`
	CreatedAt      shared.Instant          `json:"createdAt"`
}

// Photo originals and production files live in these folders of the blob store. Neither may be served by the public
// blob route.
const (
	assetFolder      = "designs"
	productionFolder = "production"
)

func topFolderIs(key shared.BlobKey, folder string) bool {
	first, _, _ := strings.Cut(string(key), "/")
	return strings.EqualFold(first, folder)
}

func IsAssetKey(key shared.BlobKey) bool { return topFolderIs(key, assetFolder) }

func IsProductionKey(key shared.BlobKey) bool { return topFolderIs(key, productionFolder) }

func AssetKey(sha256 shared.Sha256Digest) (shared.BlobKey, error) {
	return shared.NewBlobKey(assetFolder + "/assets/" + string(sha256))
}

// ProductionFileKey fails when an id contains characters a key cannot have.
func ProductionFileKey(orderId shared.OrderId, outputId ProductionOutputId, role ProductionFileRole) (shared.BlobKey, error) {
	return shared.NewBlobKey(strings.Join([]string{productionFolder, string(orderId), string(outputId), role.Slug() + ".pdf"}, "/"))
}
