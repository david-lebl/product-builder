package core_test

import (
	"bytes"
	"context"
	"errors"
	"io"
	"strings"
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/modules/artwork/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

const partSize = shared.SniffBytes

var (
	pdf = []byte("%PDF-1.7\n" + strings.Repeat("x", 5000) + "\n%%EOF")
	// pdf3 has three parts of partSize: two full ones and 1000 bytes.
	pdf3 = []byte("%PDF-1.7\n" + strings.Repeat("y", 2*partSize+1000-15) + "\n%%EOF")
	png  = append([]byte("\x89PNG\r\n\x1a\n"), bytes.Repeat([]byte{1}, 200)...)
	html = []byte("<html><script>alert(1)</script></html>")

	guest    = shared.GuestShopper("guest-1")
	other    = shared.GuestShopper("guest-2")
	customer = shared.CustomerShopper("cust-1")

	draft     = artwork.DraftOf(guest)
	orderLine = artwork.OrderLine("ord-1", 0)

	goodSpecs = artwork.ExtractedFileSpecs{
		ResolutionDpi: 300, TrimSize: shared.SizeA5.Rotated(), Bleed: mm(3), ColorSpace: artwork.ColorSpaceCMYK,
		PageCount: 2, FontsEmbedded: true,
	}
	badSpecs = artwork.ExtractedFileSpecs{ResolutionDpi: 120, TrimSize: shared.SizeA4, ColorSpace: artwork.ColorSpaceRGB, PageCount: 1}
)

func mm(n int64) shared.NonNegativeMm { return shared.UncheckedNonNegativeMm(shared.Dec(n)) }

func a5() *artwork.PreflightRequirement {
	r := artwork.NewPreflightRequirement(shared.SizeA5, mm(3))
	r.ExpectedPageCount = shared.Ptr(2)
	return &r
}

// hookedBlobs lets a test act at an exact point of a request, as a concurrent request or client would.
type hookedBlobs struct {
	shared.BlobStorage
	beforePut  func(shared.BlobKey) error
	afterPut   func(shared.BlobKey)
	beforeMove func(from, to shared.BlobKey) error
	afterOpen  func(shared.BlobKey)
	opens      int
}

func (b *hookedBlobs) Put(ctx context.Context, key shared.BlobKey, m shared.MediaType, body io.Reader) (shared.BlobInfo, error) {
	if b.beforePut != nil {
		if err := b.beforePut(key); err != nil {
			return shared.BlobInfo{}, err
		}
	}
	info, err := b.BlobStorage.Put(ctx, key, m, body)
	if b.afterPut != nil && err == nil {
		b.afterPut(key)
	}
	return info, err
}

func (b *hookedBlobs) Move(ctx context.Context, from, to shared.BlobKey, m shared.MediaType) (shared.BlobInfo, error) {
	if b.beforeMove != nil {
		if err := b.beforeMove(from, to); err != nil {
			return shared.BlobInfo{}, err
		}
	}
	return b.BlobStorage.Move(ctx, from, to, m)
}

func (b *hookedBlobs) Open(ctx context.Context, key shared.BlobKey) (*shared.BlobContent, error) {
	b.opens++
	content, err := b.BlobStorage.Open(ctx, key)
	if b.afterOpen != nil {
		b.afterOpen(key)
	}
	return content, err
}

type fakePresigner struct{}

func (fakePresigner) PresignUpload(_ context.Context, key shared.BlobKey, _ shared.ByteSize, expiresAt shared.Instant) (shared.PresignedRequest, error) {
	return shared.PresignedRequest{Method: shared.TransferPut, Url: "https://store.example/" + string(key), ExpiresAt: expiresAt}, nil
}

// failingSaves is a database that is down for writes.
type failingSaves struct{ core.SubmissionRepository }

var errDatabase = errors.New("database down")

func (failingSaves) Save(context.Context, *artwork.Submission) error { return errDatabase }

// Like a database, these refuse to work for a cancelled request.
type (
	cancellableSaves   struct{ core.SubmissionRepository }
	cancellableUploads struct{ core.StagedUploadRepository }
)

func (r cancellableSaves) Save(ctx context.Context, s *artwork.Submission) error {
	if ctx.Err() != nil {
		return ctx.Err()
	}
	return r.SubmissionRepository.Save(ctx, s)
}

func (r cancellableUploads) Transition(ctx context.Context, id artwork.UploadId, from, to core.UploadState) (bool, error) {
	if ctx.Err() != nil {
		return false, ctx.Err()
	}
	return r.StagedUploadRepository.Transition(ctx, id, from, to)
}

func (r cancellableUploads) Remove(ctx context.Context, id artwork.UploadId) (bool, error) {
	if ctx.Err() != nil {
		return false, ctx.Err()
	}
	return r.StagedUploadRepository.Remove(ctx, id)
}

// env is a service over memory stores; the clock is moved by hand.
type env struct {
	artwork.Service
	t     *testing.T
	ctx   context.Context
	clock *shared.ManualClock
	repos core.Repositories
	store *shared.MemoryBlobs // what is stored, without the hooks
	hooks *hookedBlobs
	bus   *shared.EventBus
}

type config struct {
	policy    *artwork.StoragePolicy
	direct    shared.DirectUploads
	failSaves bool
}

func newEnv(t *testing.T, c config) *env {
	e := &env{t: t, repos: memory.Repositories(nil), store: shared.NewMemoryBlobs(), bus: shared.NewEventBus()}
	e.hooks = &hookedBlobs{BlobStorage: e.store}
	e.ctx, e.clock = shared.WithManualClock(t.Context(), shared.MustInstant("2026-03-10T10:00:00Z"))
	e.repos = core.Repositories{Submissions: cancellableSaves{e.repos.Submissions}, Uploads: cancellableUploads{e.repos.Uploads}}
	repos := e.repos
	if c.failSaves {
		repos.Submissions = failingSaves{repos.Submissions}
	}
	policy := artwork.DefaultStoragePolicy()
	if c.policy != nil {
		policy = *c.policy
	}
	e.Service = core.NewService(repos, e.bus, e.hooks, policy, c.direct)
	return e
}

func smallParts() *artwork.StoragePolicy {
	p := artwork.DefaultStoragePolicy()
	p.UploadPartSize = partSize
	return &p
}

func (e *env) begin(data []byte) *artwork.UploadTicket {
	return e.beginAs(data, artwork.ByShopper(guest), artwork.PurposeOriginal)
}

func (e *env) beginAs(data []byte, owner artwork.UploadOwner, purpose artwork.UploadPurpose) *artwork.UploadTicket {
	e.t.Helper()
	ticket, err := e.BeginUpload(e.ctx, artwork.BeginUploadCmd{
		Owner: owner, Purpose: purpose, FileName: "flyer.pdf", Size: shared.ByteSize(len(data)), Uploader: artwork.UploaderStandard,
	})
	must(e.t, err)
	return ticket
}

func partsOf(ticket *artwork.UploadTicket) artwork.UploadParts {
	return artwork.UploadParts{Total: ticket.Size, PartSize: ticket.Target.V.(artwork.ThroughApi).PartSize}
}

func partOf(ticket *artwork.UploadTicket, data []byte, n artwork.PartNumber) []byte {
	size, _ := partsOf(ticket).SizeOf(n)
	return data[partsOf(ticket).OffsetOf(n):][:size]
}

func (e *env) sendAs(owner artwork.UploadOwner, id artwork.UploadId, n artwork.PartNumber, body []byte) (artwork.UploadProgress, error) {
	return e.ReceiveUpload(e.ctx, id, owner, n, bytes.NewReader(body))
}

// send sends part n of data as the guest.
func (e *env) send(ticket *artwork.UploadTicket, data []byte, n artwork.PartNumber) (artwork.UploadProgress, error) {
	return e.sendAs(artwork.ByShopper(guest), ticket.Id, n, partOf(ticket, data, n))
}

func (e *env) sent(ticket *artwork.UploadTicket, data []byte, n artwork.PartNumber) artwork.UploadProgress {
	e.t.Helper()
	progress, err := e.send(ticket, data, n)
	must(e.t, err)
	return progress
}

// stage begins an upload and sends every part.
func (e *env) stage(data []byte, purpose artwork.UploadPurpose) artwork.UploadId {
	e.t.Helper()
	ticket := e.beginAs(data, artwork.ByShopper(guest), purpose)
	for n := range partsOf(ticket).Count() {
		e.sent(ticket, data, artwork.PartNumber(n))
	}
	return ticket.Id
}

func (e *env) stagePdf() artwork.UploadId { return e.stage(pdf, artwork.PurposeOriginal) }

func uploadCmd(id shared.ArtworkId, owner artwork.Owner, original artwork.UploadId, preview ...artwork.UploadId) artwork.UploadArtworkCmd {
	cmd := artwork.UploadArtworkCmd{
		ArtworkId: id, Owner: owner, ComponentKey: shared.ComponentMain, File: artwork.FileUpload{Original: original},
		ExtractedSpecs: goodSpecs, Requirement: a5(), UploadedBy: artwork.ByShopper(guest), VersionIndex: 1,
	}
	if len(preview) > 0 {
		cmd.File.Preview = &preview[0]
	}
	return cmd
}

func revisionCmd(id shared.ArtworkId, upload artwork.UploadId) artwork.UploadRevisionCmd {
	return artwork.UploadRevisionCmd{
		ArtworkId: id, File: artwork.FileUpload{Original: upload}, ExtractedSpecs: goodSpecs, Requirement: a5(),
		Uploader: artwork.UploaderStandard, UploadedBy: artwork.ByShopper(guest),
	}
}

func (e *env) uploaded(cmd artwork.UploadArtworkCmd) *artwork.SubmissionView {
	e.t.Helper()
	v, err := e.Upload(e.ctx, cmd)
	must(e.t, err)
	return v
}

func (e *env) state(id artwork.UploadId) core.UploadState {
	e.t.Helper()
	u, err := e.repos.Uploads.Find(e.ctx, id)
	must(e.t, err)
	if u == nil {
		return nil
	}
	return u.State
}

func (e *env) exists(key shared.BlobKey) bool {
	info, _ := e.store.Stat(e.ctx, key)
	return info != nil
}

func (e *env) absent(keys ...shared.BlobKey) {
	e.t.Helper()
	for _, key := range keys {
		if e.exists(key) {
			e.t.Errorf("%s is still stored", key)
		}
	}
}

// holds checks bytes and type of a stored object.
func (e *env) holds(key shared.BlobKey, mediaType shared.MediaType, want []byte) {
	e.t.Helper()
	content, err := e.store.Open(e.ctx, key)
	must(e.t, err)
	if content == nil {
		e.t.Fatalf("%s is missing", key)
	}
	got, err := io.ReadAll(content.Body)
	must(e.t, err)
	if !bytes.Equal(got, want) || content.Info.ContentType != mediaType {
		e.t.Errorf("%s holds %d bytes of %s", key, len(got), content.Info.ContentType)
	}
}

func (e *env) put(key shared.BlobKey, data []byte) {
	e.t.Helper()
	_, err := e.store.Put(e.ctx, key, shared.MediaOctetStream, bytes.NewReader(data))
	must(e.t, err)
}

func staging(id artwork.UploadId) shared.BlobKey { return shared.BlobKey("staging/" + id) }

func partKey(id artwork.UploadId, n string) shared.BlobKey {
	return staging(id) + ".part" + shared.BlobKey(n)
}

func partKeys(id artwork.UploadId) []shared.BlobKey {
	return []shared.BlobKey{partKey(id, "0"), partKey(id, "1"), partKey(id, "2")}
}

func contentOf(format shared.FileFormat, data []byte) shared.VerifiedContent {
	return shared.VerifiedContent{Format: format, Size: shared.ByteSize(len(data)), Sha256: shared.Sha256Of(data)}
}

func complete(id artwork.UploadId, data []byte) artwork.UploadProgress {
	return artwork.UploadComplete{Upload: artwork.ReceivedUpload{Id: id, FileName: "flyer.pdf", Content: contentOf(shared.FormatPdf, data)}}
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

// refused checks for one exact refusal.
func refused(t *testing.T, err error, want artwork.Error) {
	t.Helper()
	if got, ok := errors.AsType[artwork.Error](err); !ok {
		t.Errorf("want %T, got %v", want, err)
	} else {
		testkit.Equal(t, want, got)
	}
}

func rejected[C shared.ContentRejectionCase](t *testing.T, err error) (reason C) {
	t.Helper()
	file, ok := errors.AsType[artwork.FileRejected](err)
	if ok {
		reason, ok = file.Reason.V.(C)
	}
	if !ok {
		t.Errorf("want %T, got %v", reason, err)
	}
	return reason
}

func sizeMismatch(declared, received int) artwork.FileRejected {
	return artwork.FileRejected{Reason: shared.ContentRejection{V: shared.ContentSizeMismatch{
		Declared: shared.ByteSize(declared), Received: shared.ByteSize(received),
	}}}
}
