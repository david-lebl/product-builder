package design_test

import (
	"context"
	"errors"
	"io"
	"reflect"
	"strings"
	"sync"
	"sync/atomic"
	"testing"

	"mpbuilder/modules/design"
	"mpbuilder/modules/design/memory"
	"mpbuilder/modules/design/stubpdf"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

var (
	guest    = shared.GuestShopper("guest-1")
	customer = shared.CustomerShopper("cust-1")
	start    = shared.MustInstant("2027-01-10T08:00:00Z")
)

type env struct {
	design.Services
	t     *testing.T
	ctx   context.Context
	clock *shared.ManualClock
	blobs *shared.MemoryBlobs
	bus   *shared.EventBus
}

func newEnv(t *testing.T, renderer design.PdfRenderer) env {
	e := env{t: t, blobs: shared.NewMemoryBlobs(), bus: shared.NewEventBus()}
	e.ctx, e.clock = shared.WithManualClock(t.Context(), start)
	e.Services = memory.New(e.blobs, renderer, e.bus)
	return e
}

type rendererFunc func(context.Context, design.RenderRequest) ([]design.RenderedPdfFile, error)

func (f rendererFunc) Render(ctx context.Context, req design.RenderRequest) ([]design.RenderedPdfFile, error) {
	return f(ctx, req)
}

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func refused[T any](t *testing.T, want design.Error) func(T, error) {
	return func(_ T, err error) {
		t.Helper()
		if !reflect.DeepEqual(err, want) {
			t.Errorf("want %T %v, got %v", want, want, err)
		}
	}
}

func (e env) create(id shared.DesignId, owner shared.Shopper, doc design.Document) *design.Project {
	e.t.Helper()
	return get[*design.Project](e.t)(e.Designs.Create(e.ctx, design.CreateCmd{Id: id, Owner: owner, Name: "Card", Document: doc}))
}

// snapshot freezes a blank design of the customer.
func (e env) snapshot(id shared.DesignSnapshotId, kind design.ProductKind) *design.Snapshot {
	e.t.Helper()
	p := e.create("d-"+shared.DesignId(id), customer, design.Blank(kind, 0))
	return get[*design.Snapshot](e.t)(e.Designs.CreateSnapshot(e.ctx, design.CreateSnapshotCmd{
		SnapshotId: id, DesignId: p.Id, Requester: customer, OrderId: "ord-1", ComponentKey: "main", ArtworkId: "art-1",
	}))
}

func (e env) output(id design.ProductionOutputId) *design.ProductionOutput {
	e.t.Helper()
	return get[*design.ProductionOutput](e.t)(e.Production.GetOutput(e.ctx, id))
}

func TestRevisionsAndOwnership(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	doc := design.Blank(design.BusinessCard, 0)
	one := get[*design.Project](t)
	no := func(want design.Error) func(*design.Project, error) {
		t.Helper()
		return refused[*design.Project](t, want)
	}

	created := one(e.Designs.Create(e.ctx, design.CreateCmd{Id: "d-1", Owner: guest, Name: " My card ", Document: doc}))
	if created.Revision != 1 || created.Name != "My card" || !created.IsEditable() || created.CreatedAt != start {
		t.Errorf("created %+v", created)
	}
	e.clock.Advance(1)
	later := e.clock.Now()
	saved := one(e.Designs.Save(e.ctx, design.SaveCmd{Id: "d-1", Requester: guest, ExpectedRevision: 1, Name: "v2", Document: doc}))
	if saved.Revision != 2 || saved.Name != "v2" || saved.CreatedAt != start || saved.UpdatedAt != later {
		t.Errorf("saved %+v", saved)
	}

	no(design.RevisionConflict{Id: "d-1", Expected: 1, Actual: 2})(
		e.Designs.Save(e.ctx, design.SaveCmd{Id: "d-1", Requester: guest, ExpectedRevision: 1, Name: "stale", Document: doc}))
	no(design.AlreadyExists{Id: "d-1"})(e.Designs.Create(e.ctx, design.CreateCmd{Id: "d-1", Owner: guest, Name: "x", Document: doc}))
	no(design.NotFound{Id: "d-2"})(e.Designs.Get(e.ctx, "d-2", guest))
	for _, name := range []string{"  ", strings.Repeat("x", 121), strings.Repeat("🙂", 61)} {
		no(design.InvalidName{Name: name})(
			e.Designs.Save(e.ctx, design.SaveCmd{Id: "d-1", Requester: guest, ExpectedRevision: 2, Name: name, Document: doc}))
		no(design.InvalidName{Name: name})(e.Designs.Rename(e.ctx, "d-1", guest, name))
		no(design.InvalidName{Name: name})(e.Designs.Create(e.ctx, design.CreateCmd{Id: "d-3", Owner: guest, Name: name, Document: doc}))
	}

	denied := design.AccessDenied{Id: "d-1"}
	no(denied)(e.Designs.Get(e.ctx, "d-1", customer))
	no(denied)(e.Designs.Save(e.ctx, design.SaveCmd{Id: "d-1", Requester: customer, ExpectedRevision: 2, Name: "x", Document: doc}))
	no(denied)(e.Designs.Rename(e.ctx, "d-1", customer, "x"))
	no(denied)(e.Designs.Duplicate(e.ctx, "d-1", "d-3", customer, "x"))
	no(denied)(e.Designs.MarkSubmitted(e.ctx, "d-1", customer, "art-1"))
	refused[any](t, denied)(nil, e.Designs.Delete(e.ctx, "d-1", customer))
	refused[*design.Snapshot](t, denied)(e.Designs.CreateSnapshot(e.ctx, design.CreateSnapshotCmd{DesignId: "d-1", Requester: customer}))

	testkit.Equal(t, saved, one(e.Designs.Get(e.ctx, "d-1", guest)))
	testkit.Equal(t, saved, one(e.Designs.GetForProduction(e.ctx, "d-1")))
}

func TestInvalidDocumentsAreRefusedWithAllErrors(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	doc := onPage(design.Flyer, elements(2)...)
	broken := onPage(design.Flyer, elements(2)...)
	for i := range broken.Pages[0].Elements {
		broken.Pages[0].Elements[i].Opacity = 3
	}
	want := design.InvalidDocument{Errors: []string{"Element e0 opacity out of range", "Element e1 opacity out of range"}}
	refused[*design.Project](t, want)(e.Designs.Create(e.ctx, design.CreateCmd{Id: "d-1", Owner: guest, Name: "x", Document: broken}))
	e.create("d-1", guest, doc)
	refused[*design.Project](t, want)(e.Designs.Save(e.ctx,
		design.SaveCmd{Id: "d-1", Requester: guest, ExpectedRevision: 1, Name: "x", Document: broken}))
}

func TestUnusedImagesAreDropped(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	used := shared.Ptr[design.AssetId]("a1")
	d := onPage(design.Flyer, element("e", 0, 0, 10, 10, design.NewImage(used)))
	d.Assets = photos(3)
	if got := e.create("d-1", guest, d).Document.Assets; len(got) != 1 || got[0].Id != *used {
		t.Errorf("kept %+v", got)
	}
	if len(d.Assets) != 3 {
		t.Error("the document of the caller was changed")
	}
}

func TestGuestDesignsMoveToTheCustomer(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	events := e.bus.Record()
	defer events.Close()
	doc := design.Blank(design.WallCalendar, 0)
	photo := []byte("sample-photo")
	sha := shared.Sha256Of(photo)
	key := get[shared.BlobKey](t)(design.AssetKey(sha))
	get[shared.BlobInfo](t)(e.blobs.Put(e.ctx, key, shared.MediaPng, strings.NewReader(string(photo))))
	record := get[*design.AssetRecord](t)(e.Designs.RegisterAsset(e.ctx, design.RegisterAssetCmd{
		Owner: guest, FileName: "photo.png", StorageKey: key, Format: shared.FormatPng, Size: 12, Sha256: sha, PixelWidth: 1200,
	}))
	if record.Id != design.AssetIdOf(sha) || record.PixelWidth != 1200 || record.PixelHeight != 1 {
		t.Errorf("registered %+v", record)
	}
	e.create("d-1", guest, doc)

	check := func(owner shared.Shopper) map[shared.Sha256Digest]design.AssetRecord {
		return get[map[shared.Sha256Digest]design.AssetRecord](t)(e.Designs.CheckAssets(e.ctx, owner, []shared.Sha256Digest{sha}))
	}
	list := func(owner shared.Shopper) int {
		return len(get[[]design.Summary](t)(e.Designs.ListByOwner(e.ctx, owner)))
	}
	open := func(owner shared.Shopper) error {
		_, content, err := e.Designs.OpenAsset(e.ctx, record.Id, owner)
		if err == nil {
			defer content.Body.Close()
			if b := get[[]byte](t)(io.ReadAll(content.Body)); string(b) != string(photo) {
				t.Errorf("read %q", b)
			}
		}
		return err
	}
	hidden := design.AssetNotFound{AssetId: record.Id}

	if len(check(customer)) > 0 || open(customer) != hidden {
		t.Error("the customer sees the photo of the guest")
	}
	if n := get[int](t)(e.Designs.TransferDesigns(e.ctx, guest, guest)); n != 0 || list(guest) != 1 {
		t.Errorf("a transfer to oneself moved %d designs", n)
	}
	if n := get[int](t)(e.Designs.TransferDesigns(e.ctx, guest, customer)); n != 1 {
		t.Errorf("moved %d", n)
	}
	if list(guest) != 0 || list(customer) != 1 || len(check(guest)) > 0 || check(customer)[sha] != *record {
		t.Error("the design or its photo stayed behind")
	}
	if err := open(customer); err != nil {
		t.Error(err)
	}

	submitted := get[*design.Project](t)(e.Designs.MarkSubmitted(e.ctx, "d-1", customer, "art-9"))
	if submitted.Revision != 2 || submitted.Status.V != (design.Submitted{ArtworkId: "art-9", SubmittedAt: start}) {
		t.Errorf("submitted %+v", submitted)
	}
	testkit.Equal(t, []design.DesignSubmitted{{DesignId: "d-1", ArtworkId: "art-9", Revision: 2, At: start}},
		shared.DrainOf[design.DesignSubmitted](events))
	refused[*design.Project](t, design.NotEditable{Id: "d-1"})(e.Designs.Save(e.ctx,
		design.SaveCmd{Id: "d-1", Requester: customer, ExpectedRevision: 2, Name: "edit", Document: doc}))
	if p := get[*design.Project](t)(e.Designs.Rename(e.ctx, "d-1", customer, "New name")); p.Revision != 3 || p.IsEditable() {
		t.Errorf("renamed %+v", p)
	}
	if p := get[*design.Project](t)(e.Designs.Duplicate(e.ctx, "d-1", "d-2", customer, "Copy")); p.Revision != 1 || !p.IsEditable() {
		t.Errorf("copied %+v", p)
	}

	for _, id := range []shared.DesignId{"d-1", "d-2"} {
		if err := e.Designs.Delete(e.ctx, id, customer); err != nil {
			t.Fatal(err)
		}
	}
	if n := list(customer); n != 0 {
		t.Errorf("%d designs are still listed", n)
	}
	if p := get[*design.Project](t)(e.Designs.GetForProduction(e.ctx, "d-1")); p.Status.V != (design.Archived{}) {
		t.Errorf("deleting left %+v", p.Status)
	}
	refused[*design.Project](t, design.NotFound{Id: "d-2"})(e.Designs.GetForProduction(e.ctx, "d-2"))

	if err := e.blobs.Delete(e.ctx, key); err != nil {
		t.Fatal(err)
	}
	if err := open(customer); err != hidden {
		t.Errorf("without the bytes: %v", err)
	}
}

func TestSnapshotsNeedUploadedPhotosAndNeverChange(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	events := e.bus.Record()
	defer events.Close()
	local := onPage(design.Poster, element("e", 0, 0, 100, 100, design.NewImage(shared.Ptr[design.AssetId]("a0"))))
	local.Assets = photos(1)
	uploaded := local
	uploaded.Assets = photos(1)
	uploaded.Assets[0].Storage = wire.Of[design.AssetStorageCase](design.Uploaded{StorageKey: "designs/assets/a0"})
	e.create("d-1", customer, local)
	cmd := design.CreateSnapshotCmd{
		SnapshotId: "s-1", DesignId: "d-1", Requester: customer, OrderId: "ord-1", LineIndex: 2, ComponentKey: "main", ArtworkId: "art-1",
	}
	refused[*design.Snapshot](t, design.PendingAssetUploads{DesignId: "d-1", AssetIds: []design.AssetId{"a0"}})(
		e.Designs.CreateSnapshot(e.ctx, cmd))
	refused[*design.Snapshot](t, design.SnapshotNotFound{SnapshotId: "s-1"})(e.Designs.GetSnapshot(e.ctx, "s-1"))

	save := func(revision int64, name string) {
		get[*design.Project](t)(e.Designs.Save(e.ctx,
			design.SaveCmd{Id: "d-1", Requester: customer, ExpectedRevision: revision, Name: name, Document: uploaded}))
	}
	save(1, "Hero")
	snapshot := get[*design.Snapshot](t)(e.Designs.CreateSnapshot(e.ctx, cmd))
	save(2, "Hero v2")
	stored := get[*design.Snapshot](t)(e.Designs.GetSnapshot(e.ctx, "s-1"))
	testkit.Equal(t, snapshot, stored)
	testkit.Equal(t, uploaded, stored.Document)
	if stored.SourceRevision != 2 || stored.Name != "Hero" {
		t.Errorf("stored %+v", stored)
	}
	if _, err := e.Designs.CreateSnapshot(e.ctx, cmd); err == nil {
		t.Error("a snapshot was overwritten")
	}
	testkit.Equal(t, []design.SnapshotCreated{{
		SnapshotId: "s-1", DesignId: "d-1", OrderId: "ord-1", LineIndex: 2, ComponentKey: "main", ArtworkId: "art-1", At: start,
	}}, shared.DrainOf[design.SnapshotCreated](events))
}

func TestConcurrentSavesKeepOneWinner(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	doc := design.Blank(design.Flyer, 0)
	e.create("d-1", guest, doc)
	var wins atomic.Int32
	var group sync.WaitGroup
	for range 16 {
		group.Go(func() {
			_, err := e.Designs.Save(e.ctx, design.SaveCmd{Id: "d-1", Requester: guest, ExpectedRevision: 1, Name: "x", Document: doc})
			if err == nil {
				wins.Add(1)
			} else if err != (design.RevisionConflict{Id: "d-1", Expected: 1, Actual: 2}) {
				t.Error(err)
			}
		})
		group.Go(func() {
			if _, err := e.Designs.Create(e.ctx, design.CreateCmd{Id: "d-2", Owner: guest, Name: "x", Document: doc}); err == nil {
				wins.Add(100)
			}
		})
	}
	group.Wait()
	if n := wins.Load(); n != 101 {
		t.Errorf("%d creates and %d saves won", n/100, n%100)
	}
}

func TestRecommendedProfiles(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	e.snapshot("card", design.BusinessCard)
	e.snapshot("sticker", design.Sticker)
	for id, want := range map[shared.DesignSnapshotId]design.ProductionProfileId{
		"card": design.ProfileGenericPress, "sticker": design.ProfileRasterLink,
	} {
		if p := get[*design.ProductionProfile](t)(e.Production.RecommendProfile(e.ctx, id)); p.Id != want {
			t.Errorf("%s: %s", id, p.Id)
		}
	}
	refused[*design.ProductionProfile](t, design.SnapshotNotFound{SnapshotId: "none"})(e.Production.RecommendProfile(e.ctx, "none"))
}

func TestGenerateStoresTheFilesOfTheProfile(t *testing.T) {
	e := newEnv(t, stubpdf.Renderer{})
	events := e.bus.Record()
	defer events.Close()
	e.snapshot("s", design.Sticker)
	for profile, roles := range map[design.ProductionProfileId][]design.ProductionFileRole{
		design.ProfileRasterLink:  {design.FileCombined},
		design.ProfileGoSignSplit: {design.FilePrint, design.FileCut},
	} {
		id := "out-" + design.ProductionOutputId(profile)
		out := get[*design.ProductionOutput](t)(e.Production.Generate(e.ctx, design.GenerateProductionPdfCmd{
			OutputId: id, SnapshotId: "s", ProfileId: profile, RequestedBy: shared.Ptr[shared.EmployeeId]("emp-1"),
		}))
		if out.Status.V != (design.Ready{}) || *out.CompletedAt != start || len(out.Files) != len(roles) {
			t.Fatalf("%s: %+v", profile, out)
		}
		testkit.Equal(t, out, e.output(id))
		for i, role := range roles {
			file, content, err := e.Production.OpenFile(e.ctx, id, role)
			if err != nil {
				t.Fatal(err)
			}
			b := get[[]byte](t)(io.ReadAll(content.Body))
			content.Body.Close()
			if out.Files[i] != *file || !strings.HasPrefix(string(b), "%PDF-1.4") || shared.Sha256Of(b) != file.Sha256 ||
				!design.IsProductionKey(file.BlobKey) || !strings.HasSuffix(string(file.BlobKey), "/"+role.Slug()+".pdf") {
				t.Errorf("%s: %+v", role, file)
			}
		}
		testkit.Equal(t, []design.ProductionPdfGenerated{{OutputId: id, OrderId: "ord-1", SnapshotId: "s", ProfileId: profile, At: start}},
			shared.DrainOf[design.ProductionPdfGenerated](events))
	}
	if all := get[[]*design.ProductionOutput](t)(e.Production.ListByOrder(e.ctx, "ord-1")); len(all) != 2 {
		t.Errorf("%d outputs", len(all))
	}

	_, _, err := e.Production.OpenFile(e.ctx, "out-"+design.ProductionOutputId(design.ProfileRasterLink), design.FileCut)
	refused[any](t, design.OutputFileNotFound{OutputId: "out-" + design.ProductionOutputId(design.ProfileRasterLink), Role: design.FileCut})(nil, err)
	refused[*design.ProductionOutput](t, design.OutputNotFound{OutputId: "none"})(e.Production.GetOutput(e.ctx, "none"))
	for _, start := range []func(context.Context, design.GenerateProductionPdfCmd) (*design.ProductionOutput, error){
		e.Production.Generate, e.Production.Enqueue,
	} {
		refused[*design.ProductionOutput](t, design.SnapshotNotFound{SnapshotId: "none"})(
			start(e.ctx, design.GenerateProductionPdfCmd{OutputId: "x", SnapshotId: "none", ProfileId: design.ProfileRasterLink}))
		refused[*design.ProductionOutput](t, design.ProfileNotFound{ProfileId: "none"})(
			start(e.ctx, design.GenerateProductionPdfCmd{OutputId: "x", SnapshotId: "s", ProfileId: "none"}))
	}
}

type brokenBlobs struct{ shared.BlobStorage }

func (brokenBlobs) Put(context.Context, shared.BlobKey, shared.MediaType, io.Reader) (shared.BlobInfo, error) {
	return shared.BlobInfo{}, errors.New("disk full")
}

func (brokenBlobs) Open(context.Context, shared.BlobKey) (*shared.BlobContent, error) {
	return nil, errors.New("disk gone")
}

func TestFailedJobsKeepTheirRecord(t *testing.T) {
	generate := func(e env) *design.ProductionOutput {
		e.snapshot("s", design.BusinessCard)
		out := get[*design.ProductionOutput](t)(e.Production.Generate(e.ctx,
			design.GenerateProductionPdfCmd{OutputId: "out", SnapshotId: "s", ProfileId: design.ProfileGenericPress}))
		testkit.Equal(t, out, e.output("out"))
		if len(out.Files) > 0 || out.CompletedAt == nil {
			t.Errorf("failed output %+v", out)
		}
		return out
	}
	for reason, renderer := range map[string]rendererFunc{
		"Ghostscript exited with code 1": func(context.Context, design.RenderRequest) ([]design.RenderedPdfFile, error) {
			return nil, errors.New("Ghostscript exited with code 1")
		},
		"no fonts": func(context.Context, design.RenderRequest) ([]design.RenderedPdfFile, error) { panic("no fonts") },
	} {
		if out := generate(newEnv(t, renderer)); out.Status.V != (design.Failed{Reason: reason}) {
			t.Errorf("%s: %+v", reason, out.Status)
		}
	}

	e := newEnv(t, nil)
	e.Services = memory.New(brokenBlobs{e.blobs}, stubpdf.Renderer{}, e.bus)
	want := design.Failed{Reason: "Failed to store generated PDF: Blob storage failure: disk full"}
	if out := generate(e); out.Status.V != want {
		t.Errorf("%+v", out.Status)
	}
	record := get[*design.AssetRecord](t)(e.Designs.RegisterAsset(e.ctx, design.RegisterAssetCmd{Owner: guest, Sha256: shared.Sha256Of(nil)}))
	_, _, err := e.Designs.OpenAsset(e.ctx, record.Id, guest)
	refused[any](t, design.StorageUnavailable{Detail: "Blob storage failure: disk gone"})(nil, err)
}

func (e env) enqueue(id design.ProductionOutputId, white bool) *design.ProductionOutput {
	e.t.Helper()
	return get[*design.ProductionOutput](e.t)(e.Production.Enqueue(e.ctx, design.GenerateProductionPdfCmd{
		OutputId: id, SnapshotId: "s", ProfileId: design.ProfileRasterLink, IncludeWhiteUnderprint: white,
	}))
}

func TestQueuedJobsAreRenderedOnce(t *testing.T) {
	var white []bool
	e := newEnv(t, rendererFunc(func(ctx context.Context, req design.RenderRequest) ([]design.RenderedPdfFile, error) {
		white = append(white, req.IncludeWhiteUnderprint)
		return stubpdf.Renderer{}.Render(ctx, req)
	}))
	e.snapshot("s", design.Sticker)
	if out := e.enqueue("out-1", true); out.Status.V != (design.Queued{}) || len(out.Files) > 0 || !out.IncludeWhiteUnderprint {
		t.Errorf("queued %+v", out)
	}
	e.clock.Advance(1)
	e.enqueue("out-2", false)
	if white != nil {
		t.Error("enqueueing rendered")
	}
	process := func(limit int) design.DispatchReport {
		return get[design.DispatchReport](t)(e.Production.ProcessQueued(e.ctx, limit))
	}
	one := design.DispatchReport{Processed: 1, Ready: 1}
	testkit.Equal(t, []design.DispatchReport{one, one, {}}, []design.DispatchReport{process(1), process(0), process(8)})
	testkit.Equal(t, []bool{true, false}, white)
	if out := e.output("out-1"); out.Status.V != (design.Ready{}) || len(out.Files) != 1 || out.CompletedAt == nil {
		t.Errorf("done %+v", out)
	}
}

func TestInterruptedJobsReturnToTheQueue(t *testing.T) {
	var stop context.CancelFunc
	e := newEnv(t, rendererFunc(func(ctx context.Context, req design.RenderRequest) ([]design.RenderedPdfFile, error) {
		stop()
		return nil, ctx.Err()
	}))
	e.snapshot("s", design.Sticker)
	e.enqueue("out-1", false)
	e.enqueue("out-2", false)
	ctx, cancel := context.WithCancel(e.ctx)
	stop = cancel
	report, err := e.Production.ProcessQueued(ctx, 8)
	if report != (design.DispatchReport{}) || !errors.Is(err, context.Canceled) {
		t.Errorf("%+v, %v", report, err)
	}
	ctx, cancel = context.WithCancel(e.ctx)
	stop = cancel
	if _, err := e.Production.Generate(ctx, design.GenerateProductionPdfCmd{
		OutputId: "out-3", SnapshotId: "s", ProfileId: design.ProfileRasterLink,
	}); !errors.Is(err, context.Canceled) {
		t.Error(err)
	}
	for _, id := range []design.ProductionOutputId{"out-1", "out-2", "out-3"} {
		if s := e.output(id).Status.V; s != (design.Queued{}) {
			t.Errorf("%s is %+v", id, s)
		}
	}
}
