package db

import (
	"bytes"
	"context"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/modules/artwork/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

const demoData = "../../../demodata/data"

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func demo[T any](t *testing.T, name string) T {
	t.Helper()
	b, err := os.ReadFile(filepath.Join(demoData, name))
	must(t, err)
	v, err := wire.Decode[T](b)
	must(t, err)
	return v
}

func demoSubmissions(t *testing.T) []*artwork.Submission {
	return demo[[]*artwork.Submission](t, "artwork-submissions.json")
}

// contract runs f against every adapter.
func contract(t *testing.T, f func(t *testing.T, ctx context.Context, r core.Repositories)) {
	t.Run("memory", func(t *testing.T) { f(t, t.Context(), memory.Repositories(nil)) })
	t.Run("postgres", func(t *testing.T) { f(t, t.Context(), repositories(testkit.Database(t, Migrations))) })
}

func TestSubmissionsRoundTrip(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		check := func(s artwork.Submission) {
			t.Helper()
			must(t, r.Submissions.Save(ctx, &s))
			got, err := r.Submissions.FindById(ctx, s.Id)
			must(t, err)
			testkit.Equal(t, &s, got)
			testkit.EqualJSON(t, string(s.Id), testkit.Encode(t, &s), testkit.Encode(t, got)) // includes decimal scales
		}
		seeds := demoSubmissions(t)
		for _, s := range seeds {
			check(*s)
		}

		at := shared.MustInstant("2026-04-01T08:00:00.123456Z")
		s := *seeds[0]
		for _, status := range []artwork.StatusCase{
			artwork.StatusUploaded{}, artwork.StatusPreflightPassed{}, artwork.StatusPreflightFailed{},
			artwork.StatusChangesRequested{Notes: "Bleed missing"}, artwork.StatusRejected{Reason: "Wrong product"},
			artwork.StatusOperatorApproved{ApprovedBy: "emp-3", ApprovedAt: at},
		} {
			s.Status.V = status
			check(s)
		}
		for _, source := range []artwork.SourceCase{
			artwork.DesignStudio{DesignId: "d-1"},
			artwork.DesignStudio{DesignId: "d-1", SnapshotId: shared.Ptr(shared.DesignSnapshotId("dsnap-1"))},
			artwork.CustomerUpload{},
		} {
			s.Source.V = source
			check(s)
		}

		first := *s.Latest()
		second := first
		second.RevisionNumber, second.UploadedAt = first.RevisionNumber+1, at
		second.File.Preview = &artwork.StoredFile{Key: "artwork/x/p", Format: shared.FormatPng, Size: 7, Sha256: shared.Sha256Of([]byte("p"))}
		second.Preflight = nil
		second.ExtractedSpecs.HasUnflattenedTransparency = true
		s.Revisions = append(slices.Clone(s.Revisions), second)
		check(s)
		passed := artwork.CheckOutcome{V: artwork.OutcomePassed{}}
		for _, checks := range [][]artwork.PreflightCheckResult{
			{
				{Kind: artwork.CheckTransparency, Outcome: passed},
				{Kind: artwork.CheckBleed, Outcome: artwork.CheckOutcome{V: artwork.OutcomeFailed{Detail: "Bleed"}}},
				{Kind: artwork.CheckResolution, Outcome: artwork.CheckOutcome{V: artwork.OutcomeWarning{Detail: "Low"}}},
			},
			{{Kind: artwork.CheckBleed, Outcome: passed}},
		} {
			s.Revisions = slices.Clone(s.Revisions)
			s.Latest().Preflight = &artwork.PreflightReport{Checks: checks, EvaluatedAt: at}
			check(s)
		}

		if got, err := r.Submissions.FindById(ctx, "nope"); got != nil || err != nil {
			t.Errorf("%v, %v", got, err)
		}
	})
}

func TestFindByOwner(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest := artwork.DraftOf(shared.GuestShopper("x-42"))
		owners := map[shared.ArtworkId]artwork.Owner{
			"art-g2": guest, "art-g1": guest, "art-c": artwork.DraftOf(shared.CustomerShopper("x-42")),
			"art-l0": artwork.OrderLine("x-42", 0), "art-l1": artwork.OrderLine("x-42", 1),
		}
		base := demoSubmissions(t)[0]
		for id, owner := range owners {
			s := *base
			s.Id, s.Owner = id, owner
			must(t, r.Submissions.Save(ctx, &s))
		}
		check := func(owner artwork.Owner, want ...shared.ArtworkId) {
			t.Helper()
			found, err := r.Submissions.FindByOwner(ctx, owner)
			must(t, err)
			var ids []shared.ArtworkId
			for _, s := range found {
				ids = append(ids, s.Id)
				testkit.Equal(t, base.Revisions, s.Revisions)
			}
			testkit.Equal(t, want, ids)
		}
		check(guest, "art-g1", "art-g2")
		check(owners["art-c"], "art-c")
		check(owners["art-l0"], "art-l0")
		check(owners["art-l1"], "art-l1")

		moved := *base
		moved.Id, moved.Owner = "art-g1", owners["art-l1"]
		must(t, r.Submissions.Save(ctx, &moved))
		must(t, r.Submissions.Delete(ctx, "art-g2"))
		must(t, r.Submissions.Delete(ctx, "art-g2"))
		check(guest)
		check(owners["art-l1"], "art-g1", "art-l1")
	})
}

func TestAFailedSaveChangesNothing(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, Migrations)
	repo, s := submissions{d}, demoSubmissions(t)[0]
	must(t, repo.Save(ctx, s))
	broken := *s
	broken.Status.V = artwork.StatusUploaded{}
	broken.Revisions = slices.Clone(s.Revisions)
	next := *s.Latest()
	next.RevisionNumber++
	next.File.Original.Size = 0
	broken.Revisions = append(broken.Revisions, next)
	if repo.Save(ctx, &broken) == nil {
		t.Fatal("an empty file was stored")
	}
	got, err := repo.FindById(ctx, s.Id)
	must(t, err)
	testkit.Equal(t, s, got)
}

var (
	t0      = shared.MustInstant("2026-04-01T08:00:00Z")
	content = shared.VerifiedContent{Format: shared.FormatPdf, Size: 1002, Sha256: shared.Sha256Of([]byte("x"))}
)

func staged(n int, owner artwork.UploadOwner, ttl time.Duration) core.StagedUpload {
	return core.StagedUpload{
		Id: artwork.UploadId(fmt.Sprintf("upl_%032x", n)), Owner: owner, Purpose: artwork.PurposeOriginal, FileName: "flyer.pdf",
		DeclaredSize: shared.ByteSize(1000 + n), PartSize: shared.Ptr(shared.ByteSize(512)), State: core.Receiving{},
		CreatedAt: t0, ExpiresAt: t0.Plus(ttl),
	}
}

func threeUploads() (guest, customer, staff core.StagedUpload) {
	guest = staged(1, artwork.ByShopper(shared.GuestShopper("x-1")), time.Minute)
	customer = staged(2, artwork.ByShopper(shared.CustomerShopper("x-1")), 2*time.Minute)
	customer.Purpose = artwork.PurposePreview
	staff = staged(3, artwork.ByStaff("x-1"), 3*time.Minute)
	staff.Purpose, staff.PartSize = artwork.PurposeDesignAsset, nil
	return guest, customer, staff
}

func insert(t *testing.T, r core.Repositories, uploads ...core.StagedUpload) {
	t.Helper()
	for _, u := range uploads {
		must(t, r.Uploads.Insert(t.Context(), u))
	}
}

func found(t *testing.T, r core.Repositories, id artwork.UploadId) *core.StagedUpload {
	t.Helper()
	u, err := r.Uploads.Find(t.Context(), id)
	must(t, err)
	return u
}

func TestStagedUploadsRoundTrip(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest, customer, staff := threeUploads()
		received := staged(4, guest.Owner, time.Minute)
		received.State = core.Received{Content: content}
		all := []core.StagedUpload{guest, customer, staff, received}
		insert(t, r, all...)
		for _, u := range all {
			testkit.Equal(t, &u, found(t, r, u.Id))
		}
		if u := found(t, r, staged(9, guest.Owner, 0).Id); u != nil {
			t.Errorf("found %v", u)
		}
	})
}

func TestTransitionIsACompareAndSet(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest, customer, _ := threeUploads()
		insert(t, r, guest, customer)
		receiving := func(n artwork.PartNumber) core.UploadState { return core.Receiving{Next: n} }
		received := func(c shared.VerifiedContent) core.UploadState { return core.Received{Content: c} }
		claiming := func(c shared.VerifiedContent) core.UploadState { return core.Claiming{Content: c} }
		otherFormat, otherSize, otherSha := content, content, content
		otherFormat.Format, otherSize.Size, otherSha.Sha256 = shared.FormatPng, 1003, shared.Sha256Of([]byte("y"))

		now := receiving(0)
		for _, step := range []struct {
			from, to core.UploadState
			ok       bool
		}{
			{receiving(0), receiving(1), true},
			{receiving(0), receiving(5), false},
			{receiving(2), receiving(5), false},
			{receiving(1), receiving(1), true},
			{received(content), claiming(content), false},
			{receiving(1), received(content), true},
			{receiving(1), receiving(2), false},
			{received(otherFormat), claiming(content), false},
			{received(otherSize), claiming(content), false},
			{received(otherSha), claiming(content), false},
			{received(content), claiming(content), true},
			{received(content), claiming(content), false},
			{claiming(content), received(content), true},
			{received(content), receiving(0), true},
		} {
			ok, err := r.Uploads.Transition(ctx, guest.Id, step.from, step.to)
			must(t, err)
			if ok != step.ok {
				t.Errorf("%v to %v: %t", step.from, step.to, ok)
			}
			if step.ok {
				now = step.to
			}
			want := guest
			want.State = now
			testkit.Equal(t, &want, found(t, r, guest.Id))
		}
		testkit.Equal(t, &customer, found(t, r, customer.Id))
	})
}

func TestOneOfConcurrentTransitionsWins(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		u, _, _ := threeUploads()
		u.State = core.Received{Content: content}
		insert(t, r, u)
		var won atomic.Int32
		var wg sync.WaitGroup
		for range 16 {
			wg.Go(func() {
				ok, err := r.Uploads.Transition(ctx, u.Id, u.State, core.Claiming{Content: content})
				if err != nil {
					t.Error(err)
				}
				if ok {
					won.Add(1)
				}
			})
		}
		wg.Wait()
		if won.Load() != 1 {
			t.Errorf("%d won", won.Load())
		}
	})
}

func TestARemovedUploadStaysRemoved(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest, customer, _ := threeUploads()
		insert(t, r, guest, customer)
		for _, want := range []bool{true, false} {
			if removed, err := r.Uploads.Remove(ctx, guest.Id); removed != want || err != nil {
				t.Errorf("removed %t, %v", removed, err)
			}
		}
		if ok, err := r.Uploads.Transition(ctx, guest.Id, core.Receiving{}, core.Receiving{Next: 1}); ok || err != nil {
			t.Errorf("transition %t, %v", ok, err)
		}
		if found(t, r, guest.Id) != nil || found(t, r, customer.Id) == nil {
			t.Error("the wrong upload is gone")
		}
	})
}

func TestExpiryAndCount(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest, customer, staff := threeUploads()
		early := staged(4, guest.Owner, 30*time.Second)
		insert(t, r, staff, customer, guest, early)
		for _, c := range []struct {
			owner artwork.UploadOwner
			after time.Duration
			want  int
		}{
			{guest.Owner, 0, 2}, {guest.Owner, 30 * time.Second, 1}, {guest.Owner, time.Minute, 0},
			{customer.Owner, 0, 1}, {staff.Owner, 0, 1}, {artwork.ByStaff("x-9"), 0, 0},
		} {
			if n, err := r.Uploads.CountOpen(ctx, c.owner, t0.Plus(c.after)); n != c.want || err != nil {
				t.Errorf("%v after %s: %d, %v", c.owner, c.after, n, err)
			}
		}
		expired, err := r.Uploads.Expired(ctx, t0.Plus(2*time.Minute))
		must(t, err)
		testkit.Equal(t, []core.StagedUpload{early, guest, customer}, expired)
	})
}

func TestTransferOwner(t *testing.T) {
	contract(t, func(t *testing.T, ctx context.Context, r core.Repositories) {
		guest, customer, staff := threeUploads()
		second := staged(4, guest.Owner, time.Minute)
		second.State = core.Received{Content: content}
		stranger := staged(5, artwork.ByShopper(shared.GuestShopper("x-9")), time.Minute)
		insert(t, r, guest, second, stranger, customer, staff)
		to := artwork.ByShopper(shared.CustomerShopper("x-7"))
		if n, err := r.Uploads.TransferOwner(ctx, guest.Owner, to); n != 2 || err != nil {
			t.Error(n, err)
		}
		guest.Owner, second.Owner = to, to
		for _, u := range []core.StagedUpload{guest, second, stranger, customer, staff} {
			testkit.Equal(t, &u, found(t, r, u.Id))
		}
	})
}

func TestSeedIfEmpty(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, Migrations)
	seeds := demoSubmissions(t)
	for _, want := range []bool{true, false} {
		if seeded, err := SeedIfEmpty(ctx, d, seeds); seeded != want || err != nil {
			t.Errorf("seeded %t, %v", seeded, err)
		}
		seeds = seeds[:1]
	}
	for _, s := range demoSubmissions(t) {
		got, err := submissions{d}.FindById(ctx, s.Id)
		must(t, err)
		testkit.Equal(t, s, got)
	}
}

// The services of both adapters go through an upload over the demo data, whose files are complete.
func TestServices(t *testing.T) {
	blobs, bus := shared.NewMemoryBlobs(), shared.NewEventBus()
	files := demo[[]struct {
		Key         shared.BlobKey      `json:"key"`
		ContentType shared.MediaType    `json:"contentType"`
		Size        shared.ByteSize     `json:"size"`
		Sha256      shared.Sha256Digest `json:"sha256"`
		Path        string              `json:"path"`
	}](t, "artwork-files.json")
	for _, f := range files {
		b, err := os.ReadFile(filepath.Join(demoData, f.Path))
		must(t, err)
		if shared.ByteSize(len(b)) != f.Size || shared.Sha256Of(b) != f.Sha256 {
			t.Errorf("%s differs from its manifest", f.Path)
		}
		_, err = blobs.Put(t.Context(), f.Key, f.ContentType, bytes.NewReader(b))
		must(t, err)
	}
	policy := artwork.DefaultStoragePolicy()
	policy.UploadPartSize = shared.SniffBytes
	d := testkit.Database(t, Migrations)
	_, err := SeedIfEmpty(t.Context(), d, demoSubmissions(t))
	must(t, err)

	for name, svc := range map[string]artwork.Service{
		"memory":   memory.New(bus, blobs, policy, demoSubmissions(t)),
		"postgres": New(d, bus, blobs, policy, nil),
	} {
		t.Run(name, func(t *testing.T) {
			ctx := t.Context()
			for _, s := range demoSubmissions(t) {
				v, err := svc.GetById(ctx, s.Id)
				must(t, err)
				for _, r := range v.AllRevisions() {
					for _, f := range r.File.StoredFiles() {
						if info, err := blobs.Stat(ctx, f.Key); info == nil || err != nil || info.Size != f.Size {
							t.Errorf("file %s: %v, %v", f.Key, info, err)
						}
					}
				}
			}

			owner := shared.GuestShopper("guest-new")
			data := []byte("%PDF-1.7\n" + strings.Repeat("x", 5000))
			ticket, err := svc.BeginUpload(ctx, artwork.BeginUploadCmd{
				Owner: artwork.ByShopper(owner), Purpose: artwork.PurposeOriginal, FileName: "flyer.pdf", Size: shared.ByteSize(len(data)),
			})
			must(t, err)
			for n := 0; n*shared.SniffBytes < len(data); n++ {
				part := data[n*shared.SniffBytes : min((n+1)*shared.SniffBytes, len(data))]
				_, err := svc.ReceiveUpload(ctx, ticket.Id, artwork.ByShopper(owner), artwork.PartNumber(n), bytes.NewReader(part))
				must(t, err)
			}
			id := shared.ArtworkId("art-new-" + name)
			v, err := svc.Upload(ctx, artwork.UploadArtworkCmd{
				ArtworkId: id, Owner: artwork.DraftOf(owner), ComponentKey: shared.ComponentMain, VersionIndex: 1,
				File: artwork.FileUpload{Original: ticket.Id}, UploadedBy: artwork.ByShopper(owner),
				ExtractedSpecs: demoSubmissions(t)[0].Latest().ExtractedSpecs,
			})
			must(t, err)
			if v.LatestRevision.File.Original.Sha256 != shared.Sha256Of(data) {
				t.Error("another file was stored")
			}
			moved, err := svc.TransferDrafts(ctx, owner, shared.CustomerShopper("cust-new"))
			if moved != 1 || err != nil {
				t.Error(moved, err)
			}
			must(t, svc.DeleteDraft(ctx, id))
		})
	}
}
