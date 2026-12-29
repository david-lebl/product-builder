package core_test

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"strings"
	"sync"
	"testing"
	"testing/iotest"
	"time"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestBeginUploadLimits(t *testing.T) {
	e := newEnv(t, config{})
	begin := func(size shared.ByteSize, purpose artwork.UploadPurpose, uploader artwork.Uploader) error {
		_, err := e.BeginUpload(e.ctx, artwork.BeginUploadCmd{
			Owner: artwork.ByShopper(guest), Purpose: purpose, FileName: "f", Size: size, Uploader: uploader,
		})
		return err
	}
	rejected[shared.ContentEmpty](t, begin(0, artwork.PurposeOriginal, artwork.UploaderStandard))
	refused(t, begin(51*shared.MiB, artwork.PurposeOriginal, artwork.UploaderStandard),
		artwork.FileTooLarge{Size: 51 * shared.MiB, Max: 50 * shared.MiB})
	refused(t, begin(3*shared.MiB, artwork.PurposePreview, artwork.UploaderStaff),
		artwork.FileTooLarge{Size: 3 * shared.MiB, Max: 2 * shared.MiB})
	must(t, begin(51*shared.MiB, artwork.PurposeOriginal, artwork.UploaderB2b))
	must(t, begin(50*shared.MiB, artwork.PurposeOriginal, artwork.UploaderStandard))
}

func TestOpenUploadsAreLimitedPerOwner(t *testing.T) {
	policy := artwork.DefaultStoragePolicy()
	policy.MaxOpenUploads = 2
	e := newEnv(t, config{policy: &policy})
	cmd := artwork.BeginUploadCmd{Owner: artwork.ByShopper(guest), Purpose: artwork.PurposeOriginal, FileName: "f", Size: 1}
	for range 2 {
		_, err := e.BeginUpload(e.ctx, cmd)
		must(t, err)
	}
	_, err := e.BeginUpload(e.ctx, cmd)
	refused(t, err, artwork.TooManyOpenUploads{Max: 2})
	stranger := cmd
	stranger.Owner = artwork.ByShopper(other)
	_, err = e.BeginUpload(e.ctx, stranger)
	must(t, err)
	e.clock.Advance(policy.UploadTtl)
	_, err = e.BeginUpload(e.ctx, cmd)
	must(t, err)
}

func TestAOnePartUploadMovesItsVerifiedPart(t *testing.T) {
	e := newEnv(t, config{})
	ticket := e.begin(pdf)
	testkit.Equal(t, artwork.UploadTicket{
		Id: ticket.Id, Target: artwork.UploadTarget{V: artwork.ThroughApi{PartSize: 8 * shared.MiB}},
		Size: shared.ByteSize(len(pdf)), ExpiresAt: e.clock.Now().Plus(24 * time.Hour),
	}, *ticket)
	testkit.Equal(t, complete(ticket.Id, pdf), e.sent(ticket, pdf, 0))
	if e.hooks.opens != 0 {
		t.Error("the part was read back")
	}
	e.absent(partKey(ticket.Id, "0"))
	e.holds(staging(ticket.Id), shared.MediaOctetStream, pdf)

	testkit.Equal(t, complete(ticket.Id, pdf), e.sent(ticket, pdf, 0)) // the answer was lost
	e.absent(partKey(ticket.Id, "0"))
	_, err := e.sendAs(artwork.ByShopper(other), ticket.Id, 0, pdf)
	refused(t, err, artwork.UploadNotFound{Id: ticket.Id})
}

func TestTheLastPartAssemblesTheFile(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	for n := artwork.PartNumber(0); n < 2; n++ {
		testkit.Equal(t, artwork.UploadProgress(artwork.PartStored{Id: ticket.Id, Next: n + 1}), e.sent(ticket, pdf3, n))
		e.holds(partKey(ticket.Id, fmt.Sprint(n)), shared.MediaOctetStream, partOf(ticket, pdf3, n))
	}
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2))
	e.absent(partKeys(ticket.Id)...)
	e.holds(staging(ticket.Id), shared.MediaOctetStream, pdf3)

	opens := e.hooks.opens
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2)) // the answer was lost
	if e.hooks.opens != opens {
		t.Error("the file was assembled again")
	}
	_, err := e.send(ticket, pdf3, 1)
	refused(t, err, artwork.UploadAlreadyReceived{Id: ticket.Id})
	e.absent(partKeys(ticket.Id)...)
}

func TestPartsArriveInOrderAndTheLastOneMayBeRepeated(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	unexpected := func(part, expected artwork.PartNumber) {
		t.Helper()
		_, err := e.sendAs(artwork.ByShopper(guest), ticket.Id, part, []byte("x"))
		refused(t, err, artwork.UnexpectedPart{Id: ticket.Id, Part: part, Expected: expected})
	}
	unexpected(1, 0)
	e.sent(ticket, pdf3, 0)
	unexpected(2, 1)
	testkit.Equal(t, artwork.UploadProgress(artwork.PartStored{Id: ticket.Id, Next: 1}), e.sent(ticket, pdf3, 0))
	e.sent(ticket, pdf3, 1)
	unexpected(0, 2)
	testkit.Equal(t, artwork.UploadProgress(artwork.PartStored{Id: ticket.Id, Next: 2}), e.sent(ticket, pdf3, 1))
	unexpected(3, 2)
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2))
}

func TestRefusedPartsAreNotKept(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	refusedPart := func(part artwork.PartNumber, body []byte, want artwork.Error) {
		t.Helper()
		_, err := e.sendAs(artwork.ByShopper(guest), ticket.Id, part, body)
		refused(t, err, want)
		e.absent(partKey(ticket.Id, fmt.Sprint(part)))
	}
	refusedPart(0, pdf3[:partSize-1], sizeMismatch(partSize, partSize-1))
	refusedPart(0, pdf3[:partSize+1], sizeMismatch(partSize, partSize+1))
	e.sent(ticket, pdf3, 0)
	refusedPart(1, pdf3[partSize:2*partSize+1], sizeMismatch(partSize, partSize+1))
	e.sent(ticket, pdf3, 1)
	refusedPart(2, pdf3[2*partSize+1:], sizeMismatch(1000, 999))
	if e.state(ticket.Id) != core.UploadState(core.Receiving{Next: 2}) {
		t.Errorf("state %v", e.state(ticket.Id))
	}

	_, err := e.sendAs(artwork.ByShopper(other), ticket.Id, 2, partOf(ticket, pdf3, 2))
	refused(t, err, artwork.UploadNotFound{Id: ticket.Id})
	const unknown = artwork.UploadId("upl_00000000000000000000000000000000")
	_, err = e.sendAs(artwork.ByShopper(guest), unknown, 0, pdf)
	refused(t, err, artwork.UploadNotFound{Id: unknown})

	fake := append(bytes.Clone(html), bytes.Repeat([]byte(" "), 2*partSize)...)
	ticket = e.begin(fake)
	_, err = e.send(ticket, fake, 0)
	rejected[shared.ContentUnsupportedFormat](t, err)
	e.absent(partKey(ticket.Id, "0"))
	_, err = e.send(ticket, fake, 1)
	refused(t, err, artwork.UnexpectedPart{Id: ticket.Id, Part: 1, Expected: 0})
}

func TestARefusedFileStartsOver(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	svg := []byte(`<svg xmlns="http://www.w3.org/2000/svg">` + strings.Repeat(" ", 2*partSize) + "<script>alert(1)</script></svg>")
	ticket := e.begin(svg)
	e.sent(ticket, svg, 0)
	e.sent(ticket, svg, 1)
	_, err := e.send(ticket, svg, 2)
	rejected[shared.ContentUnsafe](t, err)
	e.absent(append(partKeys(ticket.Id), staging(ticket.Id))...)
	if e.state(ticket.Id) != core.UploadState(core.Receiving{}) {
		t.Errorf("state %v", e.state(ticket.Id))
	}
	e.sent(ticket, svg, 0)
}

func TestAStorageFailureKeepsThePartsForARetry(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.sent(ticket, pdf3, 1)
	e.hooks.beforePut = func(key shared.BlobKey) error {
		if key == staging(ticket.Id) {
			return errors.New("disk full")
		}
		return nil
	}
	_, err := e.send(ticket, pdf3, 2)
	refused(t, err, artwork.StorageUnavailable{Detail: "disk full"})
	e.hooks.beforePut = nil
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2))
	e.holds(staging(ticket.Id), shared.MediaOctetStream, pdf3)
}

func TestExpiredUploads(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.sent(ticket, pdf3, 1)
	received := e.stagePdf()
	e.put(partKey(ticket.Id, "2"), pdf) // landed without being recorded
	e.clock.Advance(24*time.Hour - 1)
	if n, err := e.PurgeExpiredUploads(e.ctx); n != 0 || err != nil {
		t.Error(n, err)
	}
	live := e.stagePdf()
	e.clock.Advance(1)
	_, err := e.send(ticket, pdf3, 2)
	refused(t, err, artwork.UploadExpired{Id: ticket.Id})
	_, err = e.Upload(e.ctx, uploadCmd("art-late", draft, received))
	refused(t, err, artwork.UploadExpired{Id: received})
	if n, err := e.PurgeExpiredUploads(e.ctx); n != 2 || err != nil {
		t.Error(n, err)
	}
	e.absent(append(partKeys(ticket.Id), staging(received))...)
	if e.state(ticket.Id) != nil || e.state(received) != nil || e.state(live) == nil {
		t.Error("the wrong records were purged")
	}
	if !e.exists(staging(live)) {
		t.Error("the bytes of a live upload were deleted")
	}
}

// The tests below act as another server that shares the database and the store.

func TestAPartOfAnUploadPurgedMeanwhile(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.hooks.beforePut = func(shared.BlobKey) error {
		_, err := e.repos.Uploads.Remove(e.ctx, ticket.Id)
		return err
	}
	_, err := e.send(ticket, pdf3, 1)
	refused(t, err, artwork.UploadNotFound{Id: ticket.Id})
	e.absent(partKey(ticket.Id, "1"))
	if e.state(ticket.Id) != nil {
		t.Error("the record came back")
	}
}

func TestAPartThatLosesARace(t *testing.T) {
	received := core.Received{Content: contentOf(shared.FormatPdf, pdf3)}
	for name, c := range map[string]struct {
		meanwhile core.UploadState
		want      error
		kept      bool
	}{
		"to the same part": {meanwhile: core.Receiving{Next: 2}, kept: true},
		"to a restart":     {core.Receiving{}, artwork.UnexpectedPart{Part: 1}, true},
		"to completion":    {received, artwork.UploadAlreadyReceived{}, false},
	} {
		t.Run(name, func(t *testing.T) {
			e := newEnv(t, config{policy: smallParts()})
			ticket := e.begin(pdf3)
			e.sent(ticket, pdf3, 0)
			e.hooks.beforePut = func(shared.BlobKey) error {
				_, err := e.repos.Uploads.Transition(e.ctx, ticket.Id, core.Receiving{Next: 1}, c.meanwhile)
				return err
			}
			progress, err := e.send(ticket, pdf3, 1)
			switch want := c.want.(type) {
			case nil:
				must(t, err)
				testkit.Equal(t, artwork.UploadProgress(artwork.PartStored{Id: ticket.Id, Next: 2}), progress)
			case artwork.UnexpectedPart:
				want.Id = ticket.Id
				refused(t, err, want)
			case artwork.UploadAlreadyReceived:
				refused(t, err, artwork.UploadAlreadyReceived{Id: ticket.Id})
			}
			if e.state(ticket.Id) != c.meanwhile || e.exists(partKey(ticket.Id, "1")) != c.kept {
				t.Errorf("state %v, kept %t", e.state(ticket.Id), !c.kept)
			}
		})
	}
}

func TestAnUploadCompletedByAnotherServerIsComplete(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.sent(ticket, pdf3, 1)
	content := contentOf(shared.FormatPdf, pdf3)
	e.hooks.beforePut = func(key shared.BlobKey) error {
		if key != staging(ticket.Id) {
			return nil
		}
		e.put(key, pdf3)
		_, err := e.repos.Uploads.Transition(e.ctx, ticket.Id, core.Receiving{Next: 3}, core.Received{Content: content})
		return errors.Join(err, e.store.Delete(e.ctx, partKey(ticket.Id, "1")))
	}
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2))
	e.holds(staging(ticket.Id), shared.MediaOctetStream, pdf3)
}

func TestTheLoserOfACompletionLeavesTheFileOfTheWinner(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.sent(ticket, pdf3, 1)
	won := core.Received{Content: contentOf(shared.FormatPdf, pdf)}
	e.hooks.afterPut = func(key shared.BlobKey) {
		if key == staging(ticket.Id) {
			_, err := e.repos.Uploads.Transition(e.ctx, ticket.Id, core.Receiving{Next: 3}, won)
			must(t, err)
		}
	}
	_, err := e.send(ticket, pdf3, 2)
	refused(t, err, artwork.UploadAlreadyReceived{Id: ticket.Id})
	if e.state(ticket.Id) != core.UploadState(won) || !e.exists(staging(ticket.Id)) {
		t.Error("the received upload was damaged")
	}
}

// blocked is a body whose first read waits for release.
func blocked(data []byte) (body io.Reader, reading, release chan struct{}) {
	reading, release = make(chan struct{}), make(chan struct{})
	gate := readerFunc(func([]byte) (int, error) {
		close(reading)
		<-release
		return 0, io.EOF
	})
	return io.MultiReader(gate, bytes.NewReader(data)), reading, release
}

type readerFunc func([]byte) (int, error)

func (f readerFunc) Read(p []byte) (int, error) { return f(p) }

func TestAPartSentAgainWhileTheFirstRequestHangs(t *testing.T) {
	e := newEnv(t, config{})
	ticket := e.begin(pdf)
	body, reading, release := blocked(pdf)
	first := make(chan error)
	go func() {
		_, err := e.ReceiveUpload(e.ctx, ticket.Id, artwork.ByShopper(guest), 0, body)
		first <- err
	}()
	<-reading
	testkit.Equal(t, complete(ticket.Id, pdf), e.sent(ticket, pdf, 0))
	close(release)
	refused(t, <-first, artwork.UploadAlreadyReceived{Id: ticket.Id})
	e.absent(partKey(ticket.Id, "0"))
	e.holds(staging(ticket.Id), shared.MediaOctetStream, pdf)
}

// What is recorded must describe the stored bytes even if two requests send different ones.
func TestAPartReplacedWhileItIsPromoted(t *testing.T) {
	e := newEnv(t, config{})
	forged := append(bytes.Clone(pdf[:len(pdf)-1]), '!')
	ticket := e.begin(pdf)
	body, reading, release := blocked(forged)
	second := make(chan error)
	go func() {
		_, err := e.ReceiveUpload(e.ctx, ticket.Id, artwork.ByShopper(guest), 0, body)
		second <- err
	}()
	<-reading
	stored := false
	e.hooks.afterPut = func(key shared.BlobKey) {
		if key == partKey(ticket.Id, "0") && !stored {
			stored = true
			e.put(key, forged)
		}
	}
	testkit.Equal(t, complete(ticket.Id, forged), e.sent(ticket, pdf, 0))
	e.holds(staging(ticket.Id), shared.MediaOctetStream, forged)
	close(release)
	<-second
}

func TestConcurrentDuplicatesOfEveryPart(t *testing.T) {
	for name, data := range map[string][]byte{"one part": pdf[:partSize], "three parts": pdf3} {
		t.Run(name, func(t *testing.T) {
			for range 30 {
				e := newEnv(t, config{policy: smallParts()})
				ticket := e.begin(data)
				for n := range partsOf(ticket).Count() {
					part := artwork.PartNumber(n)
					var wg sync.WaitGroup
					var mu sync.Mutex
					accepted := 0
					for range 4 {
						wg.Go(func() {
							_, err := e.send(ticket, data, part)
							if _, late := errors.AsType[artwork.UploadAlreadyReceived](err); err != nil && !late {
								t.Error(err)
							}
							mu.Lock()
							defer mu.Unlock()
							if err == nil {
								accepted++
							}
						})
					}
					wg.Wait()
					if accepted == 0 {
						t.Error("no request succeeded")
					}
				}
				testkit.Equal(t, core.UploadState(core.Received{Content: contentOf(shared.FormatPdf, data)}), e.state(ticket.Id))
				e.holds(staging(ticket.Id), shared.MediaOctetStream, data)
				e.absent(partKeys(ticket.Id)...)
			}
		})
	}
}

func TestARetryWaitsForARunningCompletion(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)
	e.sent(ticket, pdf3, 1)
	assembling, release := make(chan struct{}), make(chan struct{})
	e.hooks.beforePut = func(key shared.BlobKey) error {
		if key == staging(ticket.Id) {
			close(assembling) // panics if the file is assembled twice
			<-release
		}
		return nil
	}
	answers := make(chan artwork.UploadProgress, 2)
	send := func() {
		progress, err := e.send(ticket, pdf3, 2)
		if err != nil {
			t.Error(err)
		}
		answers <- progress
	}
	go send()
	<-assembling
	go send()

	// A client that gives up waiting is let go.
	ctx, cancel := context.WithCancel(e.ctx)
	cancel()
	_, err := e.ReceiveUpload(ctx, ticket.Id, artwork.ByShopper(guest), 2, bytes.NewReader(nil))
	if !errors.Is(err, context.Canceled) {
		t.Errorf("got %v", err)
	}
	close(release)
	for range 2 {
		testkit.Equal(t, complete(ticket.Id, pdf3), <-answers)
	}
}

func TestACancelledPart(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	ticket := e.begin(pdf3)
	send := func(n artwork.PartNumber, cancelAfterPut bool) error {
		ctx, cancel := context.WithCancel(e.ctx)
		defer cancel()
		e.hooks.beforePut, e.hooks.afterPut = nil, nil
		if cancelAfterPut {
			e.hooks.afterPut = func(shared.BlobKey) { cancel() }
		} else {
			e.hooks.beforePut = func(shared.BlobKey) error { cancel(); return nil }
		}
		_, err := e.ReceiveUpload(ctx, ticket.Id, artwork.ByShopper(guest), n, bytes.NewReader(partOf(ticket, pdf3, n)))
		return err
	}
	if err := send(0, false); !errors.Is(err, context.Canceled) {
		t.Errorf("got %v", err)
	}
	e.absent(partKey(ticket.Id, "0"))
	_ = send(0, true) // nobody reads the answer
	if e.state(ticket.Id) != core.UploadState(core.Receiving{Next: 1}) {
		t.Errorf("a stored part was not recorded: %v", e.state(ticket.Id))
	}
	_ = send(1, true)
	if err := send(2, true); !errors.Is(err, context.Canceled) { // the assembly is cancelled
		t.Errorf("got %v", err)
	}
	e.hooks.afterPut = nil
	testkit.Equal(t, complete(ticket.Id, pdf3), e.sent(ticket, pdf3, 2))
	e.absent(partKeys(ticket.Id)...)
}

func TestABodyThatCannotBeReadIsNotAStorageFailure(t *testing.T) {
	e := newEnv(t, config{})
	ticket := e.begin(pdf)
	broken := errors.New("request body too large")
	body := io.MultiReader(bytes.NewReader(pdf[:100]), iotest.ErrReader(broken))
	if _, err := e.ReceiveUpload(e.ctx, ticket.Id, artwork.ByShopper(guest), 0, body); err != broken {
		t.Errorf("got %v", err)
	}
	e.absent(partKey(ticket.Id, "0"))
}
