package apikernel

import "mpbuilder/shared"

// BeginUploadRequest announces a file before any byte is sent; P is artwork.UploadPurpose. SizeBytes is exact.
type BeginUploadRequest[P any] struct {
	Purpose   P                     `json:"purpose"`
	FileName  shared.NonEmptyString `json:"fileName"`
	SizeBytes shared.ByteSize       `json:"sizeBytes"`
}

// UploadInstruction tells the client where to send the bytes. Build it with [UploadInParts] or [UploadInOneRequest].
type UploadInstruction struct {
	Kind      string                `json:"kind"`
	UploadId  string                `json:"uploadId"`
	Method    shared.TransferMethod `json:"method,omitzero"` // kind "single"
	Url       string                `json:"url"`
	PartSize  shared.ByteSize       `json:"partSize,omitzero"` // kind "parts"
	Headers   map[string]string     `json:"headers"`
	ExpiresAt shared.Instant        `json:"expiresAt"`
}

// UploadInParts instructs the client to PUT consecutive parts of partSize bytes (the last one shorter) to url + n, for
// n = 0, 1, …. Each answer is an [UploadReceipt]; a failed part may be sent again.
func UploadInParts(uploadId, url string, partSize shared.ByteSize, expiresAt shared.Instant) UploadInstruction {
	return UploadInstruction{
		Kind: "parts", UploadId: uploadId, Url: url, PartSize: partSize, ExpiresAt: expiresAt,
		// Untyped octets: the format is detected from the content.
		Headers: map[string]string{"Content-Type": string(shared.MediaOctetStream)},
	}
}

// UploadInOneRequest instructs the client to send the whole file with one pre-authorised request to the store.
func UploadInOneRequest(uploadId string, r shared.PresignedRequest) UploadInstruction {
	return UploadInstruction{
		Kind: "single", UploadId: uploadId, Method: r.Method, Url: r.Url, Headers: r.Headers, ExpiresAt: r.ExpiresAt,
	}
}

// UploadReceipt answers one part. Build it with [PartStored] or [UploadComplete].
type UploadReceipt struct {
	Kind      string                `json:"kind"`
	UploadId  string                `json:"uploadId"`
	NextPart  *int                  `json:"nextPart,omitzero"`
	FileName  shared.NonEmptyString `json:"fileName,omitzero"`
	SizeBytes shared.ByteSize       `json:"sizeBytes,omitzero"`
	Sha256    shared.Sha256Digest   `json:"sha256,omitzero"`
	Format    shared.FileFormat     `json:"format,omitzero"`
}

func PartStored(uploadId string, nextPart int) UploadReceipt {
	return UploadReceipt{Kind: "partStored", UploadId: uploadId, NextPart: &nextPart}
}

// UploadComplete answers the last part with what was verified about the whole file.
func UploadComplete(uploadId string, fileName shared.NonEmptyString, c shared.VerifiedContent) UploadReceipt {
	return UploadReceipt{
		Kind: "complete", UploadId: uploadId, FileName: fileName, SizeBytes: c.Size, Sha256: c.Sha256, Format: c.Format,
	}
}
