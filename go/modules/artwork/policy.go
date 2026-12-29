package artwork

import (
	"time"

	"mpbuilder/shared"
)

type TierLimits struct {
	// MaxFileBytes limits one original.
	MaxFileBytes           shared.ByteSize
	MaxRevisionsPerArtwork int
}

// StoragePolicy holds the limits on uploads.
type StoragePolicy struct {
	AllowedFormats  []shared.FileFormat
	PreviewFormats  []shared.FileFormat
	MaxPreviewBytes shared.ByteSize
	// MaxSvgBytes bounds what is buffered: SVG is checked as a whole document.
	MaxSvgBytes shared.ByteSize
	// UploadTtl is how long a staged upload may wait for its bytes and its claim.
	UploadTtl time.Duration
	// MaxOpenUploads limits the unexpired staged uploads of one owner.
	MaxOpenUploads int
	// UploadPartSize must be at least shared.SniffBytes, so that the first part reveals the format.
	UploadPartSize shared.ByteSize
	Standard       TierLimits
	B2b            TierLimits
}

func DefaultStoragePolicy() StoragePolicy {
	return StoragePolicy{
		// Clients see the formats in this order when a file is refused.
		AllowedFormats: []shared.FileFormat{
			shared.FormatTiff, shared.FormatPng, shared.FormatPdf, shared.FormatJpeg, shared.FormatSvg,
		},
		PreviewFormats: []shared.FileFormat{
			shared.FormatPng, shared.FormatJpeg, shared.FormatWebp, shared.FormatSvg,
		},
		MaxPreviewBytes: 2 * shared.MiB,
		MaxSvgBytes:     5 * shared.MiB,
		UploadTtl:       24 * time.Hour,
		MaxOpenUploads:  20,
		UploadPartSize:  8 * shared.MiB,
		Standard:        TierLimits{MaxFileBytes: 50 * shared.MiB, MaxRevisionsPerArtwork: 10},
		B2b:             TierLimits{MaxFileBytes: 100 * shared.MiB, MaxRevisionsPerArtwork: 25},
	}
}

// MaxFileBytes is the largest file uploader may send for purpose.
func (p *StoragePolicy) MaxFileBytes(purpose UploadPurpose, uploader Uploader) shared.ByteSize {
	if purpose == PurposePreview {
		return p.MaxPreviewBytes
	}
	switch uploader {
	case UploaderB2b:
		return p.B2b.MaxFileBytes
	case UploaderStaff:
		return max(p.Standard.MaxFileBytes, p.B2b.MaxFileBytes)
	}
	return p.Standard.MaxFileBytes
}

// RevisionCap is how many revisions an artwork may hold after an upload by uploader; false means any number.
func (p *StoragePolicy) RevisionCap(uploader Uploader) (int, bool) {
	switch uploader {
	case UploaderB2b:
		return p.B2b.MaxRevisionsPerArtwork, true
	case UploaderStaff:
		return 0, false
	}
	return p.Standard.MaxRevisionsPerArtwork, true
}

// ContentRules is what an upload announced as declared bytes must satisfy. MaxFileBytes was checked when it began.
func (p *StoragePolicy) ContentRules(purpose UploadPurpose, declared shared.ByteSize) shared.ContentRules {
	formats := p.PreviewFormats
	if purpose == PurposeOriginal {
		formats = p.AllowedFormats
	}
	return shared.ContentRules{
		AllowedFormats: formats, MaxSize: declared, DeclaredSize: &declared, MaxSvgSize: p.MaxSvgBytes,
	}
}
