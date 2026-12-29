package shared

import (
	"bytes"
	"context"
	"encoding/json/jsontext"
	"errors"
	"fmt"
	"io"
	"regexp"
	"slices"
	"strings"
	"sync"

	"mpbuilder/wire"
)

// ByteSize is a non-negative number of bytes.
type ByteSize int64

const (
	KiB ByteSize = 1 << 10
	MiB ByteSize = 1 << 20
	GiB ByteSize = 1 << 30
	TiB ByteSize = 1 << 40
)

func NewByteSize(n int64) (ByteSize, error) {
	if n < 0 {
		return 0, fmt.Errorf("Negative byte size: %d", n)
	}
	return ByteSize(n), nil
}

func (x *ByteSize) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	return wire.DecodeInt(dec, x, "ByteSize", NewByteSize)
}

// String uses the coarsest lossless binary unit: "64.mib", "1000.bytes", "ByteSize.Zero".
func (x ByteSize) String() string {
	if x == 0 {
		return "ByteSize.Zero"
	}
	for _, u := range []struct {
		size ByteSize
		name string
	}{{TiB, "tib"}, {GiB, "gib"}, {MiB, "mib"}, {KiB, "kib"}} {
		if x%u.size == 0 {
			return fmt.Sprintf("%d.%s", x/u.size, u.name)
		}
	}
	return fmt.Sprintf("%d.bytes", int64(x))
}

// BlobKey is a relative slash-separated path, safe as a file path and as an object name: no segment is empty or starts
// with a dot (adapters keep temporary objects under dot-names).
type BlobKey string

var blobKeyPattern = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._/-]{0,511}$`)

func NewBlobKey(raw string) (BlobKey, error) {
	ok := blobKeyPattern.MatchString(raw)
	for segment := range strings.SplitSeq(raw, "/") {
		ok = ok && segment != "" && segment[0] != '.'
	}
	if !ok {
		return "", InvalidBlobKey{raw}
	}
	return BlobKey(raw), nil
}

func (x *BlobKey) UnmarshalText(b []byte) error { return wire.DecodeText(x, "BlobKey", b, NewBlobKey) }

// Join appends path segments and validates the result.
func (x BlobKey) Join(segment string) (BlobKey, error) { return NewBlobKey(string(x) + "/" + segment) }

func (x BlobKey) FileName() string { return string(x[strings.LastIndexByte(string(x), '/')+1:]) }

// MediaType is a lower-case type/subtype without parameters.
type MediaType string

const (
	MediaOctetStream MediaType = "application/octet-stream"
	MediaPdf         MediaType = "application/pdf"
	MediaTiff        MediaType = "image/tiff"
	MediaPng         MediaType = "image/png"
	MediaJpeg        MediaType = "image/jpeg"
	MediaWebp        MediaType = "image/webp"
	MediaSvg         MediaType = "image/svg+xml"
	MediaPostScript  MediaType = "application/postscript"
	MediaPhotoshop   MediaType = "image/vnd.adobe.photoshop"
)

var mediaTypePattern = regexp.MustCompile(`^[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*$`)

func NewMediaType(raw string) (MediaType, error) {
	normalized, _, _ := strings.Cut(strings.ToLower(strings.TrimSpace(raw)), ";")
	normalized = strings.TrimSpace(normalized)
	if !mediaTypePattern.MatchString(normalized) {
		return "", fmt.Errorf("Invalid media type: '%s'", raw)
	}
	return MediaType(normalized), nil
}

func (x *MediaType) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "MediaType", b, NewMediaType)
}

type BlobInfo struct {
	Key         BlobKey   `json:"key"`
	ContentType MediaType `json:"contentType"`
	Size        ByteSize  `json:"size"`
}

// BlobContent is an open object; the caller closes Body.
type BlobContent struct {
	Info BlobInfo
	Body io.ReadCloser
}

// Blob storage failures. Any other error from a store is an infrastructure failure.
type (
	InvalidBlobKey struct{ Raw string }
	BlobNotFound   struct{ Key BlobKey }
	// BlobRejected means the bytes broke a content rule while being stored; nothing was stored.
	BlobRejected struct{ Reason ContentRejection }
)

func (e InvalidBlobKey) Error() string { return fmt.Sprintf("Invalid blob storage key: '%s'", e.Raw) }
func (e BlobNotFound) Error() string   { return fmt.Sprintf("Blob '%s' not found", e.Key) }
func (e BlobRejected) Error() string   { return e.Reason.V.Error() }

// ContentRejection is why ingested bytes were refused.
type ContentRejection = wire.Sum[ContentRejectionCase]

type ContentRejectionCase interface {
	error
	contentRejection()
}

type (
	ContentEmpty    struct{}
	ContentTooLarge struct {
		Max ByteSize `json:"max"`
	}
	ContentSizeMismatch struct {
		Declared ByteSize `json:"declared"`
		Received ByteSize `json:"received"`
	}
	ContentUnsupportedFormat struct {
		Detected *FileFormat  `json:"detected,omitzero"`
		Allowed  []FileFormat `json:"allowed"`
	}
	ContentUnsafe struct {
		Reason string `json:"reason"`
	}
)

func (ContentEmpty) contentRejection()             {}
func (ContentTooLarge) contentRejection()          {}
func (ContentSizeMismatch) contentRejection()      {}
func (ContentUnsupportedFormat) contentRejection() {}
func (ContentUnsafe) contentRejection()            {}

func (ContentEmpty) Error() string { return "The file is empty" }
func (e ContentTooLarge) Error() string {
	return fmt.Sprintf("The file exceeds the maximum of %s", e.Max)
}
func (e ContentSizeMismatch) Error() string {
	return fmt.Sprintf("Expected %d bytes but received %d", int64(e.Declared), int64(e.Received))
}
func (e ContentUnsupportedFormat) Error() string {
	detected := "unknown"
	if e.Detected != nil {
		detected = string(*e.Detected)
	}
	ids := make([]string, len(e.Allowed))
	for i, f := range e.Allowed {
		ids[i] = string(f)
	}
	slices.Sort(ids)
	return fmt.Sprintf("File type %s is not accepted (allowed: %s)", detected, strings.Join(ids, ", "))
}
func (e ContentUnsafe) Error() string { return "File rejected: " + e.Reason }

var _ = wire.Register(
	wire.Case[ContentEmpty, ContentRejectionCase]("Empty"),
	wire.Case[ContentTooLarge, ContentRejectionCase]("TooLarge"),
	wire.Case[ContentSizeMismatch, ContentRejectionCase]("SizeMismatch"),
	wire.Case[ContentUnsupportedFormat, ContentRejectionCase]("UnsupportedFormat"),
	wire.Case[ContentUnsafe, ContentRejectionCase]("UnsafeContent"),
)

func rejected(reason ContentRejectionCase) error {
	return BlobRejected{wire.Of(reason)}
}

// BlobStorage is the outbound port for binary objects. Every operation streams.
type BlobStorage interface {
	// Put stores body under key, replacing any previous object. It is atomic: when body returns an error other than
	// io.EOF, or ctx is cancelled, nothing is stored and that error is returned (possibly wrapped).
	Put(ctx context.Context, key BlobKey, contentType MediaType, body io.Reader) (BlobInfo, error)
	// Stat returns nil when the object is missing.
	Stat(ctx context.Context, key BlobKey) (*BlobInfo, error)
	// Open returns nil when the object is missing.
	Open(ctx context.Context, key BlobKey) (*BlobContent, error)
	// Copy keeps the content type; BlobNotFound when from is missing.
	Copy(ctx context.Context, from, to BlobKey) (BlobInfo, error)
	// Move retypes the object (how staged uploads are promoted once verified); BlobNotFound when from is missing.
	Move(ctx context.Context, from, to BlobKey, contentType MediaType) (BlobInfo, error)
	// Delete succeeds when the object is missing.
	Delete(ctx context.Context, key BlobKey) error
}

type TransferMethod string

const (
	TransferPut  TransferMethod = "PUT"
	TransferPost TransferMethod = "POST"
)

var TransferMethods = []TransferMethod{TransferPut, TransferPost}

func (x *TransferMethod) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "TransferMethod", b, TransferMethods)
}

// PresignedRequest is a pre-authorised request a client may send an object's bytes with.
type PresignedRequest struct {
	Method    TransferMethod    `json:"method"`
	Url       string            `json:"url"`
	Headers   map[string]string `json:"headers"`
	ExpiresAt Instant           `json:"expiresAt"`
}

// DirectUploads is an optional store capability; no adapter implements it yet.
type DirectUploads interface {
	PresignUpload(ctx context.Context, key BlobKey, size ByteSize, expiresAt Instant) (PresignedRequest, error)
}

type memoryBlob struct {
	info   BlobInfo
	chunks [][]byte
}

// MemoryBlobs keeps objects in process memory (demo runtime, tests).
type MemoryBlobs struct {
	mu      sync.RWMutex
	entries map[BlobKey]memoryBlob
}

func NewMemoryBlobs() *MemoryBlobs { return &MemoryBlobs{entries: map[BlobKey]memoryBlob{}} }

func (s *MemoryBlobs) Put(ctx context.Context, key BlobKey, contentType MediaType, body io.Reader) (BlobInfo, error) {
	chunks, size, err := readChunks(body)
	if err != nil {
		return BlobInfo{}, err
	}
	if err := ctx.Err(); err != nil {
		return BlobInfo{}, err
	}
	info := BlobInfo{key, contentType, size}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.entries[key] = memoryBlob{info, chunks}
	return info, nil
}

// readChunks reads r to its end. Unlike [io.ReadAll] it never moves what it has read, which matters for uploads.
func readChunks(r io.Reader) (chunks [][]byte, size ByteSize, err error) {
	chunk := make([]byte, 0, 4*KiB)
	for {
		n, err := r.Read(chunk[len(chunk):cap(chunk)])
		chunk = chunk[:len(chunk)+n]
		size += ByteSize(n)
		if err == io.EOF {
			return append(chunks, chunk), size, nil
		}
		if err != nil {
			return nil, 0, err
		}
		if len(chunk) == cap(chunk) {
			chunks = append(chunks, chunk)
			chunk = make([]byte, 0, min(2*cap(chunk), int(MiB)))
		}
	}
}

func (s *MemoryBlobs) get(key BlobKey) (memoryBlob, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	e, ok := s.entries[key]
	return e, ok
}

func (s *MemoryBlobs) Stat(_ context.Context, key BlobKey) (*BlobInfo, error) {
	if e, ok := s.get(key); ok {
		return &e.info, nil
	}
	return nil, nil
}

func (s *MemoryBlobs) Open(_ context.Context, key BlobKey) (*BlobContent, error) {
	e, ok := s.get(key)
	if !ok {
		return nil, nil
	}
	readers := make([]io.Reader, len(e.chunks))
	for i, chunk := range e.chunks {
		readers[i] = bytes.NewReader(chunk)
	}
	return &BlobContent{e.info, io.NopCloser(io.MultiReader(readers...))}, nil
}

func (s *MemoryBlobs) Copy(_ context.Context, from, to BlobKey) (BlobInfo, error) {
	return s.transfer(from, to, func(e BlobInfo) MediaType { return e.ContentType }, false)
}

func (s *MemoryBlobs) Move(_ context.Context, from, to BlobKey, contentType MediaType) (BlobInfo, error) {
	return s.transfer(from, to, func(BlobInfo) MediaType { return contentType }, true)
}

func (s *MemoryBlobs) transfer(from, to BlobKey, typed func(BlobInfo) MediaType, remove bool) (BlobInfo, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	e, ok := s.entries[from]
	if !ok {
		return BlobInfo{}, BlobNotFound{from}
	}
	if remove {
		delete(s.entries, from)
	}
	e.info = BlobInfo{to, typed(e.info), e.info.Size}
	s.entries[to] = e
	return e.info, nil
}

func (s *MemoryBlobs) Delete(_ context.Context, key BlobKey) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.entries, key)
	return nil
}

// AsRejection extracts the content rejection from an error returned by a store or an ingest.
func AsRejection(err error) (ContentRejection, bool) {
	r, ok := errors.AsType[BlobRejected](err)
	return r.Reason, ok
}
