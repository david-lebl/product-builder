package db

import (
	"context"
	"fmt"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/google/go-cmp/cmp"
	"github.com/google/go-cmp/cmp/cmpopts"

	"mpbuilder/modules/design"
	"mpbuilder/modules/design/internal/core"
	"mpbuilder/modules/design/memory"
	"mpbuilder/modules/design/stubpdf"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

var (
	guest    = shared.GuestShopper("shopper")
	customer = shared.CustomerShopper("shopper") // the same reference of another kind
	start    = shared.MustInstant("2027-01-10T08:00:00.123456Z")
)

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

// equal ignores the difference between nil and empty slices, which JSON does not keep.
func equal(t *testing.T, want, got any) {
	t.Helper()
	if diff := cmp.Diff(want, got, cmpopts.EquateEmpty()); diff != "" {
		t.Errorf("(-want +got):\n%s", diff)
	}
}

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repositories{
		"memory":   func(*testing.T) core.Repositories { return memory.Repositories() },
		"postgres": func(t *testing.T) core.Repositories { return repositories(testkit.Database(t, Migrations)) },
	}
	contract := map[string]func(*testing.T, core.Repositories){
		"projects":           projectContract,
		"concurrent changes": casContract,
		"assets":             assetContract,
		"snapshots":          snapshotContract,
		"outputs":            outputContract,
		"queue":              queueContract,
		"concurrent claims":  claimContract,
		"stale jobs":         staleContract,
	}
	for adapter, fresh := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, fresh(t))
			})
		}
	}
}

func project(id shared.DesignId, owner shared.Shopper, updatedAt shared.Instant) *design.Project {
	return &design.Project{
		Id: id, Name: "Vizitka ž", Owner: owner, Document: design.Blank(design.Sticker, 0), Revision: 1,
		Status: wire.Of[design.StatusCase](design.Draft{}), CreatedAt: start, UpdatedAt: updatedAt,
	}
}

func projectContract(t *testing.T, r core.Repositories) {
	ctx, one, all, ok := t.Context(), get[*design.Project](t), get[[]*design.Project](t), get[bool](t)
	draft := project("d-1", guest, start)
	submitted := project("d-2", guest, start.Plus(time.Second))
	submitted.Status = wire.Of[design.StatusCase](design.Submitted{ArtworkId: "art-1", SubmittedAt: start})
	archived := project("D-3", guest, start)
	archived.Status = wire.Of[design.StatusCase](design.Archived{})
	foreign := project("d-4", customer, start)
	for _, p := range []*design.Project{draft, submitted, archived, foreign} {
		if !ok(r.Projects.Insert(ctx, p)) {
			t.Fatalf("%s was not inserted", p.Id)
		}
		equal(t, p, one(r.Projects.FindById(ctx, p.Id)))
	}
	if ok(r.Projects.Insert(ctx, project("d-1", customer, start))) {
		t.Error("a design was overwritten")
	}
	if p := one(r.Projects.FindById(ctx, "none")); p != nil {
		t.Errorf("found %+v", p)
	}
	// Upper case sorts before lower case.
	equal(t, []*design.Project{submitted, draft, archived}, all(r.Projects.FindByOwner(ctx, guest)))

	moved := get[int](t)(r.Projects.TransferOwner(ctx, guest, customer, start.Plus(time.Minute)))
	if moved != 3 || len(all(r.Projects.FindByOwner(ctx, guest))) != 0 {
		t.Errorf("moved %d", moved)
	}
	want := *submitted
	want.Owner, want.Revision, want.UpdatedAt = customer, 2, start.Plus(time.Minute)
	equal(t, &want, one(r.Projects.FindById(ctx, "d-2")))
	equal(t, foreign, one(r.Projects.FindById(ctx, "d-4")))
}

func casContract(t *testing.T, r core.Repositories) {
	ctx, one, ok := t.Context(), get[*design.Project](t), get[bool](t)
	first := project("d-1", guest, start)
	ok(r.Projects.Insert(ctx, first))
	second := project("d-1", customer, start.Plus(time.Second))
	second.Revision, second.Name, second.Document = 2, "New", design.Blank(design.PhotoBook, 0)
	if !ok(r.Projects.Replace(ctx, first, second)) {
		t.Fatal("not replaced")
	}
	equal(t, second, one(r.Projects.FindById(ctx, "d-1")))
	submitted := *second
	submitted.Status = wire.Of[design.StatusCase](design.Submitted{ArtworkId: "art-1", SubmittedAt: start})
	if ok(r.Projects.Replace(ctx, first, &submitted)) || ok(r.Projects.Delete(ctx, first)) {
		t.Error("an old revision was changed")
	}
	if !ok(r.Projects.Replace(ctx, second, &submitted)) {
		t.Fatal("not submitted")
	}
	if ok(r.Projects.Replace(ctx, second, second)) || ok(r.Projects.Delete(ctx, second)) {
		t.Error("a design submitted in the meantime was changed")
	}
	equal(t, &submitted, one(r.Projects.FindById(ctx, "d-1")))
	if !ok(r.Projects.Delete(ctx, &submitted)) || one(r.Projects.FindById(ctx, "d-1")) != nil {
		t.Error("not deleted")
	}
	if ok(r.Projects.Replace(ctx, &submitted, &submitted)) {
		t.Error("a deleted design was replaced")
	}
}

func assetRecord(content string) *design.AssetRecord {
	sha := shared.Sha256Of([]byte(content))
	return &design.AssetRecord{
		Id: design.AssetIdOf(sha), Sha256: sha, StorageKey: "designs/assets/" + shared.BlobKey(sha), FileName: "photo.png",
		Format: shared.FormatPng, PixelWidth: 1200, PixelHeight: 800, Size: 5 << 30, CreatedAt: start,
	}
}

func assetContract(t *testing.T, r core.Repositories) {
	ctx, one, all := t.Context(), get[*design.AssetRecord](t), get[[]design.AssetRecord](t)
	a, b := assetRecord("a"), assetRecord("b")
	both, shas := []design.AssetId{a.Id, b.Id}, []shared.Sha256Digest{a.Sha256, b.Sha256}
	must(t, r.Assets.Save(ctx, a, guest))
	must(t, r.Assets.Save(ctx, a, guest))
	must(t, r.Assets.Save(ctx, b, guest))
	renamed := *a
	renamed.FileName = "other.png"
	must(t, r.Assets.Save(ctx, &renamed, customer))

	equal(t, a, one(r.Assets.FindOwnedById(ctx, customer, a.Id)))
	if found := one(r.Assets.FindOwnedById(ctx, customer, b.Id)); found != nil {
		t.Error("found the photo of another shopper")
	}
	equal(t, []design.AssetRecord{*a}, all(r.Assets.FindOwnedBySha256s(ctx, customer, shas)))
	equal(t, []design.AssetRecord{*b}, all(r.Assets.FindOwnedBySha256s(ctx, guest, shas[1:])))
	if n := len(all(r.Assets.FindByIds(ctx, append(both, "none")))); n != 2 {
		t.Errorf("found %d photos by id", n)
	}
	if n := len(all(r.Assets.FindByIds(ctx, nil))); n != 0 {
		t.Errorf("found %d photos without ids", n)
	}

	if n := get[int](t)(r.Assets.TransferOwner(ctx, guest, customer)); n != 2 {
		t.Errorf("moved %d photos", n)
	}
	if n := len(all(r.Assets.FindOwnedBySha256s(ctx, customer, shas))); n != 2 {
		t.Errorf("the customer has %d photos", n)
	}
	if n := len(all(r.Assets.FindOwnedBySha256s(ctx, guest, shas))); n != 0 {
		t.Errorf("the guest still has %d photos", n)
	}
	if n := get[int](t)(r.Assets.TransferOwner(ctx, guest, customer)); n != 0 {
		t.Errorf("moved %d photos again", n)
	}
}

func snapshot(id shared.DesignSnapshotId, line int, createdAt shared.Instant) *design.Snapshot {
	return &design.Snapshot{
		Id: id, DesignId: "d-1", SourceRevision: 3, Name: "Card", Document: design.Blank(design.BusinessCard, 0), OrderId: "ord-1",
		LineIndex: line, ComponentKey: "cover", ArtworkId: "art-1", CreatedAt: createdAt,
	}
}

func snapshotContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*design.Snapshot](t)
	want := []*design.Snapshot{
		snapshot("s-9", 0, start.Plus(time.Hour)), snapshot("s-8", 1, start), snapshot("S-7", 1, start.Plus(time.Second)), snapshot("s-6", 1, start.Plus(time.Second)),
	}
	other := snapshot("s-5", 0, start)
	other.OrderId = "ord-2"
	for _, s := range []*design.Snapshot{want[3], want[1], want[0], other, want[2]} {
		must(t, r.Snapshots.Insert(ctx, s))
	}
	equal(t, want, get[[]*design.Snapshot](t)(r.Snapshots.FindByOrder(ctx, "ord-1")))
	changed := *other
	changed.Name = "Changed"
	if r.Snapshots.Insert(ctx, &changed) == nil {
		t.Error("a snapshot was overwritten")
	}
	equal(t, other, one(r.Snapshots.FindById(ctx, "s-5")))
	if s := one(r.Snapshots.FindById(ctx, "none")); s != nil {
		t.Errorf("found %+v", s)
	}
}

func output(id design.ProductionOutputId, createdAt shared.Instant, status design.ProductionOutputStatusCase) *design.ProductionOutput {
	return &design.ProductionOutput{
		Id: id, SnapshotId: "s-1", OrderId: "ord-1", LineIndex: 1, ComponentKey: "main", ArtworkId: "art-1",
		ProfileId: design.ProfileGoSignSplit, ProfileName: "GoSign", RipProvider: design.RipGoSign,
		Packaging: design.SeparatePrintAndCut, Status: wire.Of(status), CreatedAt: createdAt,
	}
}

func outputContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*design.ProductionOutput](t)
	must(t, r.Snapshots.Insert(ctx, snapshot("s-1", 1, start)))
	file := func(role design.ProductionFileRole) design.ProductionFile {
		return design.ProductionFile{
			Role: role, FileName: shared.NonEmptyString(role.Slug() + ".pdf"), BlobKey: "production/ord-1/o/" + shared.BlobKey(role.Slug()),
			Format: shared.FormatPdf, Size: 1114, Sha256: shared.Sha256Of([]byte(role)),
		}
	}
	// Files are read in the order of their roles.
	ready := output("o-1", start, design.Ready{})
	ready.Files = []design.ProductionFile{file(design.FileCut), file(design.FilePrint)}
	ready.RequestedBy, ready.CompletedAt, ready.IncludeWhiteUnderprint = shared.Ptr[shared.EmployeeId]("emp-1"), shared.Ptr(start.Plus(time.Second)), true
	failed := output("O-2", start, design.Failed{Reason: "no toner"})
	failed.CompletedAt = &start
	newest := output("o-0", start.Plus(time.Minute), design.Queued{})
	for _, o := range []*design.ProductionOutput{failed, ready, newest} {
		must(t, r.Outputs.Save(ctx, o))
		equal(t, o, one(r.Outputs.FindById(ctx, o.Id)))
	}
	equal(t, []*design.ProductionOutput{newest, ready, failed}, get[[]*design.ProductionOutput](t)(r.Outputs.FindByOrder(ctx, "ord-1")))
	if n := len(get[[]*design.ProductionOutput](t)(r.Outputs.FindByOrder(ctx, "ord-2"))); n != 0 {
		t.Errorf("found %d outputs of another order", n)
	}

	again := *ready
	again.Files, again.Status, again.CompletedAt = nil, failed.Status, failed.CompletedAt
	must(t, r.Outputs.Save(ctx, &again))
	equal(t, &again, one(r.Outputs.FindById(ctx, "o-1")))
	if o := one(r.Outputs.FindById(ctx, "none")); o != nil {
		t.Errorf("found %+v", o)
	}
}

func ids(outputs []*design.ProductionOutput) (ids []design.ProductionOutputId) {
	for _, o := range outputs {
		ids = append(ids, o.Id)
	}
	return ids
}

func queueContract(t *testing.T, r core.Repositories) {
	ctx := t.Context()
	must(t, r.Snapshots.Insert(ctx, snapshot("s-1", 1, start)))
	for _, o := range []*design.ProductionOutput{
		output("o-1", start.Plus(time.Millisecond), design.Queued{}), output("o-2", start.Plus(-time.Hour), design.Ready{}),
		output("o-3", start.Plus(-time.Second), design.Queued{}), output("o-4", start, design.Queued{}),
		output("o-5", start, design.Generating{}), output("o-6", start.Plus(-time.Minute), design.Queued{}),
	} {
		if _, done := o.Status.V.(design.Ready); done {
			o.CompletedAt = &start
		}
		must(t, r.Outputs.Save(ctx, o))
	}
	claim := func() []*design.ProductionOutput {
		return get[[]*design.ProductionOutput](t)(r.Outputs.ClaimQueued(ctx, 3))
	}
	claimed := claim()
	equal(t, []design.ProductionOutputId{"o-6", "o-3", "o-4"}, ids(claimed))
	equal(t, output("o-6", start.Plus(-time.Minute), design.Generating{}), claimed[0])
	equal(t, claimed[0], get[*design.ProductionOutput](t)(r.Outputs.FindById(ctx, "o-6")))
	equal(t, []design.ProductionOutputId{"o-1"}, ids(claim()))
	equal(t, []design.ProductionOutputId{}, ids(claim()))
}

func claimContract(t *testing.T, r core.Repositories) {
	ctx := t.Context()
	must(t, r.Snapshots.Insert(ctx, snapshot("s-1", 1, start)))
	for i := range 40 {
		must(t, r.Outputs.Save(ctx, output(design.ProductionOutputId(fmt.Sprintf("o-%02d", i)), start, design.Queued{})))
	}
	var mu sync.Mutex
	var claimed []design.ProductionOutputId
	var group sync.WaitGroup
	for range 8 {
		group.Go(func() {
			for {
				batch, err := r.Outputs.ClaimQueued(ctx, 3)
				if err != nil {
					t.Error(err)
				}
				if len(batch) == 0 {
					return
				}
				mu.Lock()
				claimed = append(claimed, ids(batch)...)
				mu.Unlock()
			}
		})
	}
	group.Wait()
	slices.Sort(claimed)
	if n := len(claimed); n != 40 || len(slices.Compact(claimed)) != 40 {
		t.Errorf("claimed %d jobs: %v", n, claimed)
	}
}

func staleContract(t *testing.T, r core.Repositories) {
	ctx, clock := shared.WithManualClock(t.Context(), start)
	must(t, r.Snapshots.Insert(ctx, snapshot("s-1", 1, start)))
	created := start.Plus(-time.Hour)
	must(t, r.Outputs.Save(ctx, output("claimed", created, design.Queued{})))
	get[[]*design.ProductionOutput](t)(r.Outputs.ClaimQueued(ctx, 1))
	must(t, r.Outputs.Save(ctx, output("started", created, design.Generating{})))
	must(t, r.Outputs.Save(ctx, output("queued", created, design.Queued{})))
	clock.Advance(time.Minute)
	must(t, r.Outputs.Save(ctx, output("recent", created, design.Generating{})))
	// Saving a running job again does not restart it.
	must(t, r.Outputs.Save(ctx, output("started", created, design.Generating{})))

	requeue := func(olderThan shared.Instant) int {
		return get[int](t)(r.Outputs.RequeueStaleGenerating(ctx, olderThan))
	}
	if n := requeue(start); n != 0 {
		t.Errorf("requeued %d jobs which started at that moment", n)
	}
	if n := requeue(start.Plus(time.Second)); n != 2 {
		t.Errorf("requeued %d jobs", n)
	}
	for id, want := range map[design.ProductionOutputId]design.ProductionOutputStatusCase{
		"claimed": design.Queued{}, "started": design.Queued{}, "queued": design.Queued{}, "recent": design.Generating{},
	} {
		if o := get[*design.ProductionOutput](t)(r.Outputs.FindById(ctx, id)); o.Status.V != want {
			t.Errorf("%s is %+v", id, o.Status.V)
		}
	}
	// A requeued job starts anew.
	get[[]*design.ProductionOutput](t)(r.Outputs.ClaimQueued(ctx, 8))
	if n := requeue(start.Plus(time.Minute)); n != 0 {
		t.Errorf("requeued %d jobs which just restarted", n)
	}
}

// An interrupted job must return to the queue although the context of its query is over.
func TestServicesOverPostgres(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	renderer := &interrupting{cancel: cancel}
	s := New(testkit.Database(t, Migrations), shared.NewMemoryBlobs(), renderer, shared.NewEventBus())
	get[*design.Project](t)(s.Designs.Create(ctx, design.CreateCmd{Id: "d-1", Owner: guest, Name: "Card", Document: design.Blank(design.Sticker, 0)}))
	get[*design.Snapshot](t)(s.Designs.CreateSnapshot(ctx, design.CreateSnapshotCmd{
		SnapshotId: "s-1", DesignId: "d-1", Requester: guest, OrderId: "ord-1", ComponentKey: "main", ArtworkId: "art-1",
	}))
	get[*design.ProductionOutput](t)(s.Production.Enqueue(ctx,
		design.GenerateProductionPdfCmd{OutputId: "o-1", SnapshotId: "s-1", ProfileId: design.ProfileGoSignSplit}))
	if _, err := s.Production.ProcessQueued(ctx, 1); err == nil {
		t.Error("the interruption was not reported")
	}
	ctx = t.Context()
	if report := get[design.DispatchReport](t)(s.Production.ProcessQueued(ctx, 1)); report != (design.DispatchReport{Processed: 1, Ready: 1}) {
		t.Errorf("%+v", report)
	}
	if o := get[*design.ProductionOutput](t)(s.Production.GetOutput(ctx, "o-1")); len(o.Files) != 2 {
		t.Errorf("%+v", o)
	}
}

type interrupting struct{ cancel context.CancelFunc }

func (r *interrupting) Render(ctx context.Context, req design.RenderRequest) ([]design.RenderedPdfFile, error) {
	r.cancel()
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	return stubpdf.Renderer{}.Render(ctx, req)
}
