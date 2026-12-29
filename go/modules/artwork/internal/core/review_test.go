package core_test

import (
	"testing"
	"time"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func outcomes(r *artwork.PreflightReport) map[artwork.PreflightCheckKind]string {
	m := map[artwork.PreflightCheckKind]string{}
	for _, c := range r.Checks {
		switch o := c.Outcome.V.(type) {
		case artwork.OutcomePassed:
			m[c.Kind] = "ok"
		case artwork.OutcomeWarning:
			m[c.Kind] = "warning: " + o.Detail
		case artwork.OutcomeFailed:
			m[c.Kind] = "failed: " + o.Detail
		}
	}
	return m
}

func TestPreflight(t *testing.T) {
	e := newEnv(t, config{})
	cmd := uploadCmd("art-1", draft, e.stagePdf())
	good := e.uploaded(cmd).LatestRevision.Preflight
	if !good.IsCleanPass() || good.HasFailures() || good.HasWarnings() || len(good.Checks) != 7 {
		t.Errorf("a rotated A5 failed: %v", outcomes(good))
	}

	cmd = uploadCmd("art-2", draft, e.stagePdf())
	cmd.ExtractedSpecs = badSpecs
	v := e.uploaded(cmd)
	testkit.Equal(t, map[artwork.PreflightCheckKind]string{
		artwork.CheckResolution:     "failed: Resolution 120 DPI is below minimum 300 DPI",
		artwork.CheckBleed:          "failed: Bleed 0mm is less than required 3mm",
		artwork.CheckTrimDimensions: "failed: Trim size 210×297mm does not match expected 148×210mm (±1mm)",
		artwork.CheckColorSpace:     "warning: RGB artwork will be auto-converted to CMYK; minor color shift possible",
		artwork.CheckPageCount:      "failed: Expected 2 page(s), found 1",
		artwork.CheckFontEmbedding:  "failed: Fonts are not embedded or converted to outlines",
		artwork.CheckTransparency:   "ok",
	}, outcomes(v.LatestRevision.Preflight))

	cmd = uploadCmd("art-3", draft, e.stagePdf())
	cmd.ExtractedSpecs.ResolutionDpi, cmd.ExtractedSpecs.ColorSpace = 200, artwork.ColorSpaceSpotPantone
	cmd.ExtractedSpecs.TrimSize = shared.Dim(149, 209)
	cmd.ExtractedSpecs.HasUnflattenedTransparency = true
	report := outcomes(e.uploaded(cmd).LatestRevision.Preflight)
	testkit.Equal(t, map[artwork.PreflightCheckKind]string{
		artwork.CheckResolution:     "warning: Resolution 200 DPI is below recommended 300 DPI",
		artwork.CheckBleed:          "ok",
		artwork.CheckTrimDimensions: "ok",
		artwork.CheckColorSpace:     "failed: Color space SpotPantone not allowed (expected one of CMYK, Grayscale, CMYKWithSpot)",
		artwork.CheckPageCount:      "ok",
		artwork.CheckFontEmbedding:  "ok",
		artwork.CheckTransparency:   "warning: Unflattened transparency detected — verify overprint preview",
	}, report)

	v, err := e.RunPreflight(e.ctx, "art-2", artwork.PreflightRequirement{
		ExpectedTrimSize: shared.SizeA4, MinResolutionDpi: 100, AllowedColorSpaces: []artwork.ColorSpace{artwork.ColorSpaceRGB},
	})
	must(t, err)
	if !v.LatestRevision.Preflight.IsCleanPass() || v.Status.V != (artwork.StatusPreflightPassed{}) {
		t.Errorf("a second preflight: %s, %v", v.Status.CaseName(), outcomes(v.LatestRevision.Preflight))
	}
}

func TestReviewWithRevisions(t *testing.T) {
	e := newEnv(t, config{})
	events := e.bus.Record()
	defer events.Close()
	const id, operator = shared.ArtworkId("art-1"), shared.EmployeeId("emp-prepress")

	cmd := uploadCmd(id, orderLine, e.stagePdf())
	cmd.ExtractedSpecs = badSpecs
	v1 := e.uploaded(cmd)
	uploadedAt := e.clock.Now()
	if v1.Status.V != (artwork.StatusPreflightFailed{}) {
		t.Errorf("status %s", v1.Status.CaseName())
	}
	_, err := e.Approve(e.ctx, id, operator, false)
	refused(t, err, artwork.CannotApproveFailedPreflight{Id: id})

	e.clock.Advance(time.Hour)
	v, err := e.RequestChanges(e.ctx, id, "Please add 3mm bleed")
	must(t, err)
	testkit.Equal(t, artwork.Status{V: artwork.StatusChangesRequested{Notes: "Please add 3mm bleed"}}, v.Status)

	v2, err := e.UploadRevision(e.ctx, revisionCmd(id, e.stagePdf()))
	must(t, err)
	if v2.Status.V != (artwork.StatusPreflightPassed{}) || v2.RevisionCount != 2 || !v2.CreatedAt.Equal(uploadedAt) {
		t.Errorf("after the revision: %s, %d revisions, created %s", v2.Status.CaseName(), v2.RevisionCount, v2.CreatedAt)
	}
	testkit.Equal(t, v1.LatestRevision, v2.Revisions[0])
	testkit.Equal(t, v2.LatestRevision, v2.Revisions[1])
	if v2.LatestRevision.RevisionNumber != 2 || len(v1.Revisions) != 1 {
		t.Error("the history was changed")
	}

	e.clock.Advance(time.Hour)
	approved, err := e.Approve(e.ctx, id, operator, false)
	must(t, err)
	status := artwork.Status{V: artwork.StatusOperatorApproved{ApprovedBy: operator, ApprovedAt: e.clock.Now()}}
	testkit.Equal(t, status, approved.Status)

	final := artwork.AlreadyFinalized{Id: id, Status: status}
	late := e.stagePdf()
	_, err = e.UploadRevision(e.ctx, revisionCmd(id, late))
	refused(t, err, final)
	_, err = e.RequestChanges(e.ctx, id, "Too late")
	refused(t, err, final)
	_, err = e.Reject(e.ctx, id, operator, "Too late")
	refused(t, err, final)
	if !e.exists(staging(late)) {
		t.Error("a refused revision claimed its upload")
	}

	start := uploadedAt
	testkit.Equal(t, []shared.DomainEvent{
		artwork.Uploaded{ArtworkId: id, Owner: orderLine, ComponentKey: "main", RevisionNumber: 1, At: start},
		artwork.ChangesRequested{ArtworkId: id, Owner: orderLine, ComponentKey: "main", Notes: "Please add 3mm bleed", At: start.Plus(time.Hour)},
		artwork.Uploaded{ArtworkId: id, Owner: orderLine, ComponentKey: "main", RevisionNumber: 2, At: start.Plus(time.Hour)},
		artwork.Approved{ArtworkId: id, Owner: orderLine, ApprovedBy: operator, At: start.Plus(2 * time.Hour)},
	}, events.Drain())
}

func TestOverrideAndRejection(t *testing.T) {
	e := newEnv(t, config{})
	cmd := uploadCmd("art-1", orderLine, e.stagePdf())
	cmd.ExtractedSpecs = badSpecs
	e.uploaded(cmd)
	_, err := e.Approve(e.ctx, "art-1", "emp-1", true)
	must(t, err)

	e.uploaded(uploadCmd("art-2", orderLine, e.stagePdf()))
	events := e.bus.Record()
	defer events.Close()
	v, err := e.Reject(e.ctx, "art-2", "emp-1", "Wrong product")
	must(t, err)
	testkit.Equal(t, []shared.DomainEvent{artwork.Rejected{
		ArtworkId: "art-2", Owner: orderLine, ComponentKey: "main", RejectedBy: "emp-1", Reason: "Wrong product", At: e.clock.Now(),
	}}, events.Drain())
	_, err = e.Approve(e.ctx, "art-2", "emp-1", true)
	refused(t, err, artwork.AlreadyFinalized{Id: "art-2", Status: v.Status})
	// A new revision may still follow.
	_, err = e.UploadRevision(e.ctx, revisionCmd("art-2", e.stagePdf()))
	must(t, err)
}

func TestUnknownArtwork(t *testing.T) {
	e := newEnv(t, config{})
	for name, call := range map[string]func() error{
		"get":      func() error { _, err := e.GetById(e.ctx, "nope"); return err },
		"approve":  func() error { _, err := e.Approve(e.ctx, "nope", "emp-1", false); return err },
		"delete":   func() error { return e.DeleteDraft(e.ctx, "nope") },
		"copy":     func() error { _, err := e.CopyDraft(e.ctx, "nope", "new"); return err },
		"revision": func() error { _, err := e.UploadRevision(e.ctx, revisionCmd("nope", "upl")); return err },
	} {
		t.Run(name, func(t *testing.T) { refused(t, call(), artwork.NotFound{Id: "nope"}) })
	}
}

func TestDraftsMoveToOrdersOnceAndDeleteWithTheirFiles(t *testing.T) {
	e := newEnv(t, config{})
	e.uploaded(uploadCmd("art-1", draft, e.stagePdf()))
	doomed := e.uploaded(uploadCmd("art-2", draft, e.stagePdf(), e.stage(png, artwork.PurposePreview)))

	must(t, e.DeleteDraft(e.ctx, "art-2"))
	_, err := e.GetById(e.ctx, "art-2")
	refused(t, err, artwork.NotFound{Id: "art-2"})
	files := doomed.LatestRevision.File
	e.absent(files.Original.Key, files.Preview.Key)

	v, err := e.ReassignOwner(e.ctx, "art-1", orderLine)
	must(t, err)
	if v.Owner != orderLine {
		t.Errorf("owner %v", v.Owner)
	}
	refused(t, e.DeleteDraft(e.ctx, "art-1"), artwork.CannotDeleteNonDraft{Id: "art-1", Owner: orderLine})
	_, err = e.ReassignOwner(e.ctx, "art-1", artwork.OrderLine("ord-evil", 0))
	refused(t, err, artwork.NotADraft{Id: "art-1", Owner: orderLine})
	_, err = e.CopyDraft(e.ctx, "art-1", "art-3")
	refused(t, err, artwork.NotADraft{Id: "art-1", Owner: orderLine})
	if !e.exists(v.LatestRevision.File.Original.Key) {
		t.Error("the file of an order is gone")
	}
}

func TestSigningInMovesDraftsAndUploads(t *testing.T) {
	e := newEnv(t, config{policy: smallParts()})
	e.uploaded(uploadCmd("art-g2", draft, e.stagePdf()))
	e.uploaded(uploadCmd("art-g1", draft, e.stagePdf()))
	e.uploaded(uploadCmd("art-o1", artwork.DraftOf(other), e.stagePdf()))
	e.uploaded(uploadCmd("art-ord", orderLine, e.stagePdf()))
	received := e.stagePdf()
	ticket := e.begin(pdf3)
	e.sent(ticket, pdf3, 0)

	moved, err := e.TransferDrafts(e.ctx, guest, customer)
	must(t, err)
	if moved != 2 {
		t.Errorf("%d drafts moved", moved)
	}
	for owner, want := range map[artwork.Owner][]shared.ArtworkId{
		artwork.DraftOf(customer): {"art-g1", "art-g2"}, draft: nil, artwork.DraftOf(other): {"art-o1"}, orderLine: {"art-ord"},
	} {
		views, err := e.ListByOwner(e.ctx, owner)
		must(t, err)
		var ids []shared.ArtworkId
		for _, v := range views {
			ids = append(ids, v.Id)
		}
		testkit.Equal(t, want, ids)
	}

	_, err = e.send(ticket, pdf3, 1)
	refused(t, err, artwork.UploadNotFound{Id: ticket.Id})
	for n := artwork.PartNumber(1); n < 3; n++ {
		_, err = e.sendAs(artwork.ByShopper(customer), ticket.Id, n, partOf(ticket, pdf3, n))
		must(t, err)
	}
	_, err = e.Upload(e.ctx, uploadCmd("art-guest", draft, received))
	refused(t, err, artwork.UploadNotFound{Id: received})
	cmd := uploadCmd("art-in", artwork.DraftOf(customer), ticket.Id)
	cmd.UploadedBy = artwork.ByShopper(customer)
	if v := e.uploaded(cmd); v.LatestRevision.File.Original.Sha256 != shared.Sha256Of(pdf3) {
		t.Error("another file was claimed")
	}
}

func TestCopyDraftIsIndependent(t *testing.T) {
	e := newEnv(t, config{})
	original, preview := e.stagePdf(), e.stage(png, artwork.PurposePreview)
	source := e.uploaded(uploadCmd("art-src", draft, original, preview))
	e.clock.Advance(time.Minute)
	events := e.bus.Record()
	defer events.Close()
	cp, err := e.CopyDraft(e.ctx, "art-src", "art-copy")
	must(t, err)

	want := source.LatestRevision
	want.UploadedAt = e.clock.Now()
	want.File.Original.Key = shared.BlobKey("artwork/art-copy/r1-" + original)
	want.File.Preview = shared.Ptr(*want.File.Preview)
	want.File.Preview.Key = shared.BlobKey("artwork/art-copy/r1-" + preview)
	testkit.Equal(t, want, cp.LatestRevision)
	if cp.Owner != draft || cp.Status != source.Status || cp.RevisionCount != 1 {
		t.Errorf("copy %+v", cp)
	}
	if n := len(shared.DrainOf[artwork.Uploaded](events)); n != 1 {
		t.Errorf("%d events", n)
	}
	must(t, e.DeleteDraft(e.ctx, "art-src"))
	e.absent(source.LatestRevision.File.Original.Key, source.LatestRevision.File.Preview.Key)
	e.holds(want.File.Original.Key, shared.MediaPdf, pdf)
	e.holds(want.File.Preview.Key, shared.MediaPng, png)
}

func TestAFailedCopyLeavesNoFiles(t *testing.T) {
	e := newEnv(t, config{})
	v := e.uploaded(uploadCmd("art-src", draft, e.stagePdf(), e.stage(png, artwork.PurposePreview)))
	must(t, e.store.Delete(e.ctx, v.LatestRevision.File.Preview.Key))
	_, err := e.CopyDraft(e.ctx, "art-src", "art-copy")
	refused(t, err, artwork.StorageUnavailable{Detail: "Blob '" + string(v.LatestRevision.File.Preview.Key) + "' not found"})
	e.absent(shared.BlobKey("artwork/art-copy/" + v.LatestRevision.File.Original.Key.FileName()))
	_, err = e.GetById(e.ctx, "art-copy")
	refused(t, err, artwork.NotFound{Id: "art-copy"})
}

func TestAttachDesignSnapshot(t *testing.T) {
	e := newEnv(t, config{})
	cmd := uploadCmd("art-1", draft, e.stagePdf())
	cmd.Source.V = artwork.DesignStudio{DesignId: "d-1"}
	e.uploaded(cmd)
	v, err := e.AttachDesignSnapshot(e.ctx, "art-1", "dsnap-1")
	must(t, err)
	testkit.Equal(t, artwork.Source{V: artwork.DesignStudio{DesignId: "d-1", SnapshotId: shared.Ptr(shared.DesignSnapshotId("dsnap-1"))}}, v.Source)

	e.uploaded(uploadCmd("art-2", draft, e.stagePdf()))
	v, err = e.AttachDesignSnapshot(e.ctx, "art-2", "dsnap-1")
	must(t, err)
	testkit.Equal(t, artwork.Source{V: artwork.CustomerUpload{}}, v.Source)
}
