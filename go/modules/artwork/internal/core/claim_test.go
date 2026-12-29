package core_test

import (
	"bytes"
	"context"
	"errors"
	"strings"
	"sync"
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestAClaimMovesTheVerifiedFile(t *testing.T) {
	e := newEnv(t, config{})
	upload := e.stagePdf()
	v := e.uploaded(uploadCmd("art-1", draft, upload))
	c := contentOf(shared.FormatPdf, pdf)
	stored := artwork.StoredFile{Key: shared.BlobKey("artwork/art-1/r1-" + upload), Format: c.Format, Size: c.Size, Sha256: c.Sha256}
	testkit.Equal(t, artwork.AssetFileMetadata{FileName: "flyer.pdf", Original: stored}, v.LatestRevision.File)
	testkit.Equal(t, artwork.Source{V: artwork.CustomerUpload{}}, v.Source)
	e.holds(stored.Key, shared.MediaPdf, pdf)
	e.absent(staging(upload))
	if e.state(upload) != nil {
		t.Error("the record is still there")
	}
	_, err := e.Upload(e.ctx, uploadCmd("art-again", draft, upload))
	refused(t, err, artwork.UploadNotFound{Id: upload})
	got, err := e.GetById(e.ctx, "art-1")
	must(t, err)
	testkit.Equal(t, v, got)
}

func TestPreviewsAndPurposes(t *testing.T) {
	e := newEnv(t, config{})
	original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
	_, err := e.Upload(e.ctx, uploadCmd("art-1", draft, preview, original))
	refused(t, err, artwork.UploadPurposeMismatch{Id: preview, Expected: artwork.PurposeOriginal})
	_, err = e.Upload(e.ctx, uploadCmd("art-1", draft, original, original))
	refused(t, err, artwork.UploadPurposeMismatch{Id: original, Expected: artwork.PurposePreview})
	v := e.uploaded(uploadCmd("art-1", draft, original, preview))
	key := shared.BlobKey("artwork/art-1/r1-" + preview)
	if f := v.LatestRevision.File; f.PreviewOrOriginal().Key != key || len(f.StoredFiles()) != 2 {
		t.Errorf("files %+v", f)
	}
	e.holds(key, shared.MediaPng, png)
}

func TestARefusedClaimLeavesTheUploadClaimable(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	unfinished := e.begin(pdf3)
	e.sent(unfinished, pdf3, 0)
	e.put(staging(unfinished.Id), pdf3) // bytes without the parts having been received
	_, err := e.Upload(e.ctx, uploadCmd("art-1", draft, unfinished.Id))
	refused(t, err, artwork.UploadNotReceived{Id: unfinished.Id})

	upload := e.stagePdf()
	stolen := uploadCmd("art-1", draft, upload)
	stolen.UploadedBy = artwork.ByShopper(other)
	_, err = e.Upload(e.ctx, stolen)
	refused(t, err, artwork.UploadNotFound{Id: upload})
	badIndex := uploadCmd("art-1", draft, upload)
	badIndex.VersionIndex = 0
	_, err = e.Upload(e.ctx, badIndex)
	refused(t, err, artwork.InvalidVersionIndex{VersionIndex: 0})
	_, err = e.Upload(e.ctx, uploadCmd("../escape", draft, upload))
	refused(t, err, artwork.StorageUnavailable{Detail: "Invalid blob storage key: 'artwork/../escape/r1-" + string(upload) + "'"})
	e.holds(staging(upload), shared.MediaOctetStream, pdf)
	e.uploaded(uploadCmd("art-1", draft, upload))
}

func TestRevisionCap(t *testing.T) {
	policy := artwork.DefaultStoragePolicy()
	policy.Standard.MaxRevisionsPerArtwork = 2
	e := newEnv(t, config{policy: &policy})
	e.uploaded(uploadCmd("art-1", orderLine, e.stagePdf()))
	_, err := e.UploadRevision(e.ctx, revisionCmd("art-1", e.stagePdf()))
	must(t, err)
	upload := e.stagePdf()
	cmd := revisionCmd("art-1", upload)
	_, err = e.UploadRevision(e.ctx, cmd)
	refused(t, err, artwork.TooManyRevisions{Id: "art-1", Max: 2})
	cmd.Uploader = artwork.UploaderStaff
	v, err := e.UploadRevision(e.ctx, cmd)
	must(t, err)
	if v.RevisionCount != 3 || v.LatestRevision.File.Original.Key != shared.BlobKey("artwork/art-1/r3-"+upload) {
		t.Errorf("%d revisions, key %s", v.RevisionCount, v.LatestRevision.File.Original.Key)
	}
}

func TestAFailedClaimMovesTheFilesBack(t *testing.T) {
	check := func(t *testing.T, e *env, original, preview artwork.UploadId) {
		t.Helper()
		e.holds(staging(original), shared.MediaOctetStream, pdf)
		e.holds(staging(preview), shared.MediaOctetStream, png)
		e.absent(shared.BlobKey("artwork/art-1/r1-"+original), shared.BlobKey("artwork/art-1/r1-"+preview))
		testkit.Equal(t, core.UploadState(core.Received{Content: contentOf(shared.FormatPdf, pdf)}), e.state(original))
		testkit.Equal(t, core.UploadState(core.Received{Content: contentOf(shared.FormatPng, png)}), e.state(preview))
	}
	t.Run("when saving fails", func(t *testing.T) {
		e := newEnv(t, config{failSaves: true})
		events := e.bus.Record()
		defer events.Close()
		original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
		if _, err := e.Upload(e.ctx, uploadCmd("art-1", draft, original, preview)); err != errDatabase {
			t.Errorf("got %v", err)
		}
		check(t, e, original, preview)
		if n := len(events.Drain()); n != 0 {
			t.Errorf("%d events", n)
		}
	})
	t.Run("when the second move fails", func(t *testing.T) {
		e := newEnv(t, config{})
		original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
		e.hooks.beforeMove = func(from, _ shared.BlobKey) error {
			if from == staging(preview) {
				return errors.New("timeout")
			}
			return nil
		}
		_, err := e.Upload(e.ctx, uploadCmd("art-1", draft, original, preview))
		refused(t, err, artwork.StorageUnavailable{Detail: "timeout"})
		check(t, e, original, preview)
		e.hooks.beforeMove = nil
		e.uploaded(uploadCmd("art-1", draft, original, preview))
	})
}

func TestAClaimOutlivesItsRequest(t *testing.T) {
	e := newEnv(t, config{})
	upload := e.stagePdf()
	ctx, cancel := context.WithCancel(e.ctx)
	e.hooks.beforeMove = func(_, _ shared.BlobKey) error { cancel(); return nil }
	_, err := e.Upload(ctx, uploadCmd("art-1", draft, upload))
	must(t, err)
	if e.state(upload) != nil {
		t.Error("the upload was left behind")
	}
}

func TestOnlyOneOfConcurrentClaimsWins(t *testing.T) {
	e := newEnv(t, config{})
	upload := e.stagePdf()
	var wg sync.WaitGroup
	won := make(chan *artwork.SubmissionView, 8)
	for _, id := range []shared.ArtworkId{"a", "b", "c", "d", "e", "f", "g", "h"} {
		wg.Go(func() {
			v, err := e.Upload(e.ctx, uploadCmd(id, draft, upload))
			if err == nil {
				won <- v
			} else {
				refused(t, err, artwork.UploadNotFound{Id: upload})
			}
		})
	}
	wg.Wait()
	if len(won) != 1 {
		t.Fatalf("%d claims won", len(won))
	}
	e.holds((<-won).LatestRevision.File.Original.Key, shared.MediaPdf, pdf)
}

func TestAReservedUploadIsMissingForOtherClaims(t *testing.T) {
	e := newEnv(t, config{})
	original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
	c := contentOf(shared.FormatPng, png)
	reserve := func() {
		ok, err := e.repos.Uploads.Transition(e.ctx, preview, core.Received{Content: c}, core.Claiming{Content: c})
		must(t, err)
		if !ok {
			t.Fatal("not reserved")
		}
	}
	reserve()
	_, err := e.Upload(e.ctx, uploadCmd("art-1", draft, original, preview))
	refused(t, err, artwork.UploadNotFound{Id: preview})
	if _, ok := e.state(original).(core.Received); !ok {
		t.Errorf("state %v", e.state(original))
	}
	e.uploaded(uploadCmd("art-1", draft, original))
}

// The other claim comes between the check of the uploads and their reservation.
func TestALostReservationReleasesTheOtherUploads(t *testing.T) {
	e := newEnv(t, config{})
	original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
	repos := e.repos
	repos.Uploads = lateRival{repos.Uploads, preview}
	svc := core.NewService(repos, e.bus, e.hooks, artwork.DefaultStoragePolicy(), nil)
	_, err := svc.Upload(e.ctx, uploadCmd("art-1", draft, original, preview))
	refused(t, err, artwork.UploadNotFound{Id: preview})
	if _, ok := e.state(original).(core.Received); !ok {
		t.Errorf("state %v", e.state(original))
	}
	e.holds(staging(original), shared.MediaOctetStream, pdf)
}

// lateRival loses the reservation of one upload.
type lateRival struct {
	core.StagedUploadRepository
	taken artwork.UploadId
}

func (r lateRival) Transition(ctx context.Context, id artwork.UploadId, from, to core.UploadState) (bool, error) {
	if _, reserving := to.(core.Claiming); reserving && id == r.taken {
		return false, nil
	}
	return r.StagedUploadRepository.Transition(ctx, id, from, to)
}

func TestDirectUploads(t *testing.T) {
	e := newEnv(t, config{direct: fakePresigner{}})
	ticket := e.begin(pdf)
	testkit.Equal(t, artwork.UploadTarget{V: artwork.Direct{Request: shared.PresignedRequest{
		Method: shared.TransferPut, Url: "https://store.example/staging/" + string(ticket.Id), ExpiresAt: ticket.ExpiresAt,
	}}}, ticket.Target)
	_, err := e.sendAs(artwork.ByShopper(guest), ticket.Id, 0, pdf)
	refused(t, err, artwork.UploadTransferMismatch{Id: ticket.Id})
	_, err = e.Upload(e.ctx, uploadCmd("art-1", draft, ticket.Id))
	refused(t, err, artwork.UploadNotReceived{Id: ticket.Id})

	forged := append(bytes.Clone(html), bytes.Repeat([]byte(" "), len(pdf)-len(html))...)
	e.put(staging(ticket.Id), forged)
	_, err = e.Upload(e.ctx, uploadCmd("art-1", draft, ticket.Id))
	rejected[shared.ContentUnsupportedFormat](t, err)
	e.absent(staging(ticket.Id), staging(ticket.Id)+".claimed", shared.BlobKey("artwork/art-1/r1-"+ticket.Id))

	// The client sends the right file, and swaps it as soon as it was read for verification.
	e.put(staging(ticket.Id), pdf)
	e.hooks.afterOpen = func(key shared.BlobKey) {
		e.put(shared.BlobKey(strings.TrimSuffix(string(key), ".claimed")), forged)
	}
	v := e.uploaded(uploadCmd("art-1", draft, ticket.Id))
	e.holds(v.LatestRevision.File.Original.Key, shared.MediaPdf, pdf)
	e.absent(staging(ticket.Id), staging(ticket.Id)+".claimed")
}

func TestPurgeDeletesDirectUploads(t *testing.T) {
	e := newEnv(t, config{direct: fakePresigner{}})
	ticket := e.begin(pdf)
	e.put(staging(ticket.Id), pdf)
	e.put(staging(ticket.Id)+".claimed", pdf)
	e.clock.Set(ticket.ExpiresAt)
	if n, err := e.PurgeExpiredUploads(e.ctx); n != 1 || err != nil {
		t.Error(n, err)
	}
	e.absent(staging(ticket.Id), staging(ticket.Id)+".claimed")
}

func assetKey(sha shared.Sha256Digest) (shared.BlobKey, error) {
	return shared.NewBlobKey("designs/assets/" + string(sha))
}

func (e *env) claimAsset(id artwork.UploadId, owner shared.Shopper) (artwork.StoredFile, error) {
	name, stored, err := e.ClaimDesignAssetUpload(e.ctx, id, artwork.ByShopper(owner), assetKey)
	if err == nil && name != "flyer.pdf" {
		e.t.Errorf("file name %q", name)
	}
	return stored, err
}

func TestDesignAssetsAreStoredOnce(t *testing.T) {
	e := newEnv(t, config{})
	first, second := e.stage(png, artwork.PurposeDesignAsset), e.stage(png, artwork.PurposeDesignAsset)
	_, err := e.claimAsset(first, other)
	refused(t, err, artwork.UploadNotFound{Id: first})
	wrong := e.stagePdf()
	_, err = e.claimAsset(wrong, guest)
	refused(t, err, artwork.UploadPurposeMismatch{Id: wrong, Expected: artwork.PurposeDesignAsset})

	c := contentOf(shared.FormatPng, png)
	want := artwork.StoredFile{Key: shared.BlobKey("designs/assets/" + c.Sha256), Format: c.Format, Size: c.Size, Sha256: c.Sha256}
	for _, id := range []artwork.UploadId{first, second} {
		stored, err := e.claimAsset(id, guest)
		must(t, err)
		testkit.Equal(t, want, stored)
		e.holds(want.Key, shared.MediaPng, png)
		e.absent(staging(id))
		if e.state(id) != nil {
			t.Error("the record is still there")
		}
	}
	_, err = e.claimAsset(first, guest)
	refused(t, err, artwork.UploadNotFound{Id: first})
}

func TestAFailedAssetClaimDoesNotTakeASharedAssetAway(t *testing.T) {
	e := newEnv(t, config{})
	mine := e.stage(png, artwork.PurposeDesignAsset)
	sha := shared.Sha256Of(png)
	key, _ := assetKey(sha)
	e.hooks.beforeMove = func(_, to shared.BlobKey) error {
		e.hooks.beforeMove = nil
		e.put(to, png) // claimed by another design at this moment
		return errors.New("timeout")
	}
	_, err := e.claimAsset(mine, guest)
	refused(t, err, artwork.StorageUnavailable{Detail: "timeout"})
	if !e.exists(key) {
		t.Error("the asset of the other design is gone")
	}
	_, err = e.claimAsset(mine, guest)
	must(t, err)
}
