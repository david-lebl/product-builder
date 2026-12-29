package shared

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"hash"
	"io"
	"slices"
	"strings"

	"mpbuilder/wire"
)

// Sha256Digest is a lower-case hex digest.
type Sha256Digest string

func NewSha256Digest(raw string) (Sha256Digest, error) {
	normalized := strings.ToLower(strings.TrimSpace(raw))
	if b, err := hex.DecodeString(normalized); err != nil || len(b) != sha256.Size {
		return "", fmt.Errorf("Invalid SHA-256 digest: '%s'", raw)
	}
	return Sha256Digest(normalized), nil
}

func (x *Sha256Digest) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "Sha256Digest", b, NewSha256Digest)
}

func Sha256Of(b []byte) Sha256Digest {
	sum := sha256.Sum256(b)
	return Sha256Digest(hex.EncodeToString(sum[:]))
}

const DefaultMaxSvgSize = 5 * MiB

// ContentRules is what an uploaded byte stream must satisfy.
type ContentRules struct {
	AllowedFormats []FileFormat
	MaxSize        ByteSize
	// DeclaredSize is the exact size announced before sending; the stream must match it.
	DeclaredSize *ByteSize
	// MaxSvgSize bounds the buffering of SVG, which is checked as a whole document. Zero means DefaultMaxSvgSize.
	MaxSvgSize ByteSize
}

func (r ContentRules) maxSvg() ByteSize {
	if r.MaxSvgSize == 0 {
		return DefaultMaxSvgSize
	}
	return r.MaxSvgSize
}

type VerifiedContent struct {
	Format FileFormat   `json:"format"`
	Size   ByteSize     `json:"size"`
	Sha256 Sha256Digest `json:"sha256"`
}

// Ingest passes body to sink while counting, hashing and format-checking it. A refusal reaches the sink as a
// [BlobRejected] read error, before EOF, so an atomic sink never commits refused bytes. Memory is constant except for
// SVG. The sink must read to EOF.
func Ingest[A any](body io.Reader, rules ContentRules, sink func(io.Reader) (A, error)) (A, VerifiedContent, error) {
	var none A
	if rules.DeclaredSize != nil && *rules.DeclaredSize > rules.MaxSize {
		return none, VerifiedContent{}, rejected(ContentTooLarge{rules.MaxSize})
	}
	v := &verifier{body: body, rules: rules, sha: sha256.New()}
	a, err := sink(v)
	if err != nil {
		return none, VerifiedContent{}, err
	}
	if v.verdict == nil {
		return none, VerifiedContent{}, errors.New("the storage sink did not consume the whole upload")
	}
	return a, *v.verdict, nil
}

// Inspect verifies body without storing it.
func Inspect(body io.Reader, rules ContentRules) (VerifiedContent, error) {
	_, content, err := Ingest(body, rules, func(r io.Reader) (int64, error) { return io.Copy(io.Discard, r) })
	return content, err
}

type verifier struct {
	body    io.Reader
	rules   ContentRules
	sha     hash.Hash
	size    ByteSize
	buffer  []byte // the head until the format is known, then (SVG only) the whole document
	format  FileFormat
	err     error
	verdict *VerifiedContent
}

func (v *verifier) Read(p []byte) (int, error) {
	if v.err != nil {
		return 0, v.err
	}
	n, err := v.body.Read(p)
	if n > 0 {
		if reason := v.feed(p[:n]); reason != nil {
			v.err = rejected(reason)
			return 0, v.err
		}
	}
	if err == io.EOF {
		if reason := v.finish(); reason != nil {
			err = rejected(reason)
		}
	}
	v.err = err
	return n, err
}

func (v *verifier) feed(b []byte) ContentRejectionCase {
	v.size += ByteSize(len(b))
	// The declared size first: running past the announced size is a mismatch even when it is also the limit.
	if d := v.rules.DeclaredSize; d != nil && v.size > *d {
		return ContentSizeMismatch{*d, v.size}
	}
	if v.size > v.rules.MaxSize {
		return ContentTooLarge{v.rules.MaxSize}
	}
	v.sha.Write(b)
	if v.format != "" && v.format != FormatSvg {
		return nil
	}
	v.buffer = append(v.buffer, b...)
	if v.format == "" {
		if len(v.buffer) < SniffBytes {
			return nil
		}
		if reason := v.detect(); reason != nil {
			return reason
		}
		if v.format != FormatSvg {
			v.buffer = nil
			return nil
		}
	}
	return v.svgLimit()
}

func (v *verifier) finish() ContentRejectionCase {
	if v.size == 0 {
		return ContentEmpty{}
	}
	if v.format == "" {
		if reason := v.detect(); reason != nil {
			return reason
		}
	}
	if d := v.rules.DeclaredSize; d != nil && v.size != *d {
		return ContentSizeMismatch{*d, v.size}
	}
	if v.format == FormatSvg {
		if reason := v.svgLimit(); reason != nil {
			return reason
		}
		if why := UnsafeSvg(v.buffer); why != "" {
			return ContentUnsafe{why}
		}
	}
	v.verdict = &VerifiedContent{v.format, v.size, Sha256Digest(hex.EncodeToString(v.sha.Sum(nil)))}
	return nil
}

func (v *verifier) svgLimit() ContentRejectionCase {
	if limit := v.rules.maxSvg(); ByteSize(len(v.buffer)) > limit {
		return ContentTooLarge{limit}
	}
	return nil
}

func (v *verifier) detect() ContentRejectionCase {
	f, ok := SniffFormat(v.buffer)
	if ok && slices.Contains(v.rules.AllowedFormats, f) {
		v.format = f
		return nil
	}
	reason := ContentUnsupportedFormat{Allowed: v.rules.AllowedFormats}
	if ok {
		reason.Detected = &f
	}
	return reason
}

// Exactly holds body to exactly size bytes without looking at them (a middle part of a multi-part upload). A mismatch
// is a read error before EOF.
func Exactly(body io.Reader, size ByteSize) io.Reader { return &exactReader{body: body, size: size} }

type exactReader struct {
	body      io.Reader
	size, got ByteSize
	err       error
}

func (r *exactReader) Read(p []byte) (int, error) {
	if r.err != nil {
		return 0, r.err
	}
	n, err := r.body.Read(p)
	r.got += ByteSize(n)
	if r.got > r.size || (err == io.EOF && r.got != r.size) {
		n, err = 0, rejected(ContentSizeMismatch{r.size, r.got})
	}
	r.err = err
	return n, err
}
