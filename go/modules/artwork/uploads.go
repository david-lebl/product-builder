package artwork

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json/jsontext"
	"fmt"
	"regexp"
	"strconv"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// UploadId is the handle of a staged upload. It cannot be guessed, but that is only a second line of defence: every use
// is checked against the [UploadOwner].
type UploadId string

var uploadIdPattern = regexp.MustCompile(`^upl_[0-9a-f]{32}$`)

func NewUploadId(raw string) (UploadId, error) {
	if !uploadIdPattern.MatchString(raw) {
		return "", fmt.Errorf("Invalid upload id: '%s'", raw)
	}
	return UploadId(raw), nil
}

func RandomUploadId() UploadId {
	var b [16]byte
	rand.Read(b[:]) // never fails
	return UploadId("upl_" + hex.EncodeToString(b[:]))
}

func (x *UploadId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "UploadId", b, NewUploadId)
}

// UploadOwner is who may send the bytes of a staged upload and claim it.
type UploadOwner = wire.Sum[UploadOwnerCase]

type UploadOwnerCase interface{ uploadOwner() }

type (
	ShopperUploads struct {
		Shopper shared.Shopper `json:"shopper"`
	}
	StaffUploads struct {
		Employee shared.EmployeeId `json:"employee"`
	}
)

func (ShopperUploads) uploadOwner() {}
func (StaffUploads) uploadOwner()   {}

var _ = wire.Register(
	wire.Case[ShopperUploads, UploadOwnerCase]("Shopper"),
	wire.Case[StaffUploads, UploadOwnerCase]("Staff"),
)

func ByShopper(s shared.Shopper) UploadOwner { return wire.Of[UploadOwnerCase](ShopperUploads{s}) }
func ByStaff(employee shared.EmployeeId) UploadOwner {
	return wire.Of[UploadOwnerCase](StaffUploads{employee})
}

// UploadPurpose picks the allowed formats and the size limit of an upload.
type UploadPurpose string

const (
	// PurposeOriginal is the print file itself.
	PurposeOriginal UploadPurpose = "Original"
	// PurposePreview is a lightweight image shown instead of the original.
	PurposePreview UploadPurpose = "Preview"
	// PurposeDesignAsset is a photo placed in the design editor.
	PurposeDesignAsset UploadPurpose = "DesignAsset"
)

var UploadPurposes = []UploadPurpose{PurposeOriginal, PurposePreview, PurposeDesignAsset}

func (x *UploadPurpose) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "UploadPurpose", b, UploadPurposes)
}

// Uploader is the class of customer that picks the limits from the [StoragePolicy].
type Uploader string

const (
	// UploaderStandard is a guest or an individual.
	UploaderStandard Uploader = "Standard"
	// UploaderB2b is an active business or agency customer.
	UploaderB2b Uploader = "B2b"
	// UploaderStaff has the largest file limit and no revision cap.
	UploaderStaff Uploader = "Staff"
)

// PartNumber is the zero-based number of a part sent through the API.
type PartNumber int

func NewPartNumber(n int) (PartNumber, error) {
	if n < 0 {
		return 0, fmt.Errorf("Invalid part number: %d", n)
	}
	return PartNumber(n), nil
}

// ParsePartNumber reads a decimal path segment (digits only).
func ParsePartNumber(raw string) (PartNumber, error) {
	n, err := strconv.ParseUint(raw, 10, 31)
	if err != nil {
		return 0, fmt.Errorf("Invalid part number: '%s'", raw)
	}
	return PartNumber(n), nil
}

func (x *PartNumber) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return wire.DecodeInt(dec, x, "PartNumber", NewPartNumber)
}

// UploadParts splits an upload into consecutive parts of PartSize bytes; the last one holds the rest.
type UploadParts struct{ Total, PartSize shared.ByteSize }

func (p UploadParts) step() shared.ByteSize { return max(p.PartSize, 1) }

func (p UploadParts) Count() int { return int((p.Total + p.step() - 1) / p.step()) }

func (p UploadParts) IsLast(n PartNumber) bool { return int(n) == p.Count()-1 }

// OffsetOf is where part n starts in the file.
func (p UploadParts) OffsetOf(n PartNumber) int64 { return int64(n) * int64(p.step()) }

// SizeOf is false when the upload has no part n.
func (p UploadParts) SizeOf(n PartNumber) (shared.ByteSize, bool) {
	if n < 0 || int(n) >= p.Count() {
		return 0, false
	}
	return min(p.Total-shared.ByteSize(p.OffsetOf(n)), p.step()), true
}

// UploadTarget is where the client sends the bytes.
type UploadTarget = wire.Sum[UploadTargetCase]

type UploadTargetCase interface{ uploadTarget() }

type (
	// ThroughApi uploads arrive as the [UploadParts] of PartSize bytes, which bounds every request body.
	ThroughApi struct {
		PartSize shared.ByteSize `json:"partSize"`
	}
	// Direct uploads go straight to the blob store and are verified when claimed.
	Direct struct {
		Request shared.PresignedRequest `json:"request"`
	}
)

func (ThroughApi) uploadTarget() {}
func (Direct) uploadTarget()     {}

var _ = wire.Register(
	wire.Case[ThroughApi, UploadTargetCase]("ThroughApi"),
	wire.Case[Direct, UploadTargetCase]("Direct"),
)

// UploadTicket permits sending exactly Size bytes until ExpiresAt.
type UploadTicket struct {
	Id        UploadId        `json:"id"`
	Target    UploadTarget    `json:"target"`
	Size      shared.ByteSize `json:"size"`
	ExpiresAt shared.Instant  `json:"expiresAt"`
}

// ReceivedUpload is a whole file that arrived through the API and passed verification.
type ReceivedUpload struct {
	Id       UploadId               `json:"id"`
	FileName shared.NonEmptyString  `json:"fileName"`
	Content  shared.VerifiedContent `json:"content"`
}

// UploadProgress answers a part: [PartStored] or [UploadComplete].
type UploadProgress interface{ uploadProgress() }

type (
	PartStored struct {
		Id   UploadId
		Next PartNumber
	}
	// UploadComplete answers the last part: the file was assembled and verified.
	UploadComplete struct{ Upload ReceivedUpload }
)

func (PartStored) uploadProgress()     {}
func (UploadComplete) uploadProgress() {}

// StagingFolder is the first segment of the keys that hold unverified client bytes.
const StagingFolder = "staging"

// IsStaged reports whether key may hold unverified bytes, which are never served. Case is ignored because a file system
// may ignore it too.
func IsStaged(key shared.BlobKey) bool {
	first, _, _ := strings.Cut(string(key), "/")
	return strings.EqualFold(first, StagingFolder)
}

// FileUpload names the staged uploads a submission or revision claims.
type FileUpload struct {
	Original UploadId  `json:"original"`
	Preview  *UploadId `json:"preview,omitzero"`
}
