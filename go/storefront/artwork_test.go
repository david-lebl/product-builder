package storefront_test

import (
	"io"
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
	"mpbuilder/wire"
)

func artworkFailure(e artwork.Error) storefront.Error {
	return storefront.ArtworkFailure{Cause: wire.Of(e)}
}

func TestDraftsBelongToOneShopper(t *testing.T) {
	a := emptyShop(t)
	owner, thief := a.guest(t), a.guest(t)
	draft, second := a.draft(t, owner), a.draft(t, owner)
	_, err := a.begin(noSuchToken, artwork.PurposeOriginal, "flyer.pdf", 100)
	refused(t, sessionNotFound, err)

	notOwned := storefront.DraftArtworkNotOwned{ArtworkId: draft.Id}
	refused(t, notOwned, a.shop.DeleteDraftArtwork(a.ctx, thief, draft.Id))
	r := addRequest(flyers(500))
	r.ArtworkIds = onMain(draft.Id)
	_, err = a.shop.AddToCart(a.ctx, thief, r)
	refused(t, notOwned, err)
	item := quickItem(flyers(500))
	item.ArtworkIds = onMain(draft.Id)
	_, err = a.shop.SubmitCheckout(a.ctx, thief, byTransfer(quick(item)))
	refused(t, notOwned, err)
	testkit.Equal(t, draft.Owner, must(a.Artwork.GetById(a.ctx, draft.Id))(t).Owner)

	testkit.Equal(t, onMain(draft.Id), a.add(t, owner, r).Lines[0].ArtworkIds)
	r.ArtworkIds = onMain("art-999999")
	_, err = a.shop.AddToCart(a.ctx, owner, r)
	refused(t, storefront.DraftArtworkNotOwned{ArtworkId: "art-999999"}, err)
	if err := a.shop.DeleteDraftArtwork(a.ctx, owner, second.Id); err != nil {
		t.Error(err)
	}
}

func TestStagedUploadsAreClaimedOnceByTheirOwner(t *testing.T) {
	a := emptyShop(t)
	owner, thief := a.guest(t), a.guest(t)
	claim := func(who string, id artwork.UploadId) (*artwork.SubmissionView, error) {
		token := owner
		if who == "thief" {
			token = thief
		}
		return a.shop.UploadDraftArtwork(a.ctx, token, draftRequest(twoPages(artwork.FileUpload{Original: id})))
	}
	id := must(a.begin(owner, artwork.PurposeOriginal, "flyer.pdf", shared.ByteSize(len(pdf))))(t)
	notFound := artworkFailure(artwork.UploadNotFound{Id: id})
	refused(t, notFound, a.send(thief, id, pdf))
	_, err := claim("owner", id)
	refused(t, artworkFailure(artwork.UploadNotReceived{Id: id}), err)
	for range 2 { // the answer to the last part may get lost
		if err := a.send(owner, id, pdf); err != nil {
			t.Fatal(err)
		}
	}
	_, err = claim("thief", id)
	refused(t, notFound, err)
	file := must(claim("owner", id))(t).LatestRevision.File
	_, err = claim("owner", id)
	refused(t, notFound, err)

	testkit.Equal(t, artwork.StoredFile{
		Key: file.Original.Key, Format: shared.FormatPdf, Size: shared.ByteSize(len(pdf)), Sha256: shared.Sha256Of(pdf),
	}, file.Original)
	stored := must(a.Blobs.Open(a.ctx, file.Original.Key))(t)
	defer stored.Body.Close()
	testkit.Equal(t, pdf, must(io.ReadAll(stored.Body))(t))

	preview := a.stage(t, owner, artwork.PurposePreview, "p.svg", httpreplay.Files()[2])
	_, err = claim("owner", preview)
	refused(t, artworkFailure(artwork.UploadPurposeMismatch{Id: preview, Expected: artwork.PurposeOriginal}), err)
}

func TestRefusedFiles(t *testing.T) {
	a := emptyShop(t)
	guest := a.guest(t)
	html := []byte("<html><script>alert(1)</script></html>")
	id := must(a.begin(guest, artwork.PurposeOriginal, "flyer.pdf", shared.ByteSize(len(html))))(t)
	for range 2 {
		reason := refusedWith[storefront.ArtworkFailure](t, a.send(guest, id, html)).Cause.V.(artwork.FileRejected).Reason
		if _, ok := reason.V.(shared.ContentUnsupportedFormat); !ok {
			t.Errorf("html: %v", reason.V)
		}
	}
	id = must(a.begin(guest, artwork.PurposeOriginal, "flyer.pdf", shared.ByteSize(len(pdf)+10)))(t)
	reason := refusedWith[storefront.ArtworkFailure](t, a.send(guest, id, pdf)).Cause.V.(artwork.FileRejected).Reason
	if _, ok := reason.V.(shared.ContentSizeMismatch); !ok {
		t.Errorf("a short file: %v", reason.V)
	}

	policy := artwork.DefaultStoragePolicy()
	limit := policy.Standard.MaxFileBytes
	_, err := a.begin(guest, artwork.PurposeOriginal, "big.pdf", limit+1)
	refused(t, artworkFailure(artwork.FileTooLarge{Size: limit + 1, Max: limit}), err)
	must(a.begin(a.signIn(t, b2bEmail).Token(), artwork.PurposeOriginal, "big.pdf", limit+1))(t)
	_, err = a.begin(guest, artwork.PurposePreview, "big.svg", policy.MaxPreviewBytes+1)
	refused(t, artworkFailure(artwork.FileTooLarge{Size: policy.MaxPreviewBytes + 1, Max: policy.MaxPreviewBytes}), err)
}

func TestArtworkOfAnOrderUntilAndAfterItsAcceptance(t *testing.T) {
	a := emptyShop(t)
	session, admin := a.signIn(t, b2bEmail), a.admin(t)
	token := session.Token()
	draft := a.draft(t, token)
	testkit.Equal(t, artwork.DraftOf(shared.CustomerShopper(session.Customer.Id)), draft.Owner)
	r := addRequest(flyers(500))
	r.ArtworkIds = onMain(draft.Id)
	a.add(t, token, r)
	a.add(t, token, addRequest(flyers(1000)))
	order := a.order(t, token, onAccount(cart))
	mine := storefront.Mine{OrderId: order.Id}
	attached := must(a.shop.ListOrderArtworks(a.ctx, token, mine))(t)
	testkit.Equal(t, 1, len(attached))
	testkit.Equal(t, draft.Id, attached[0].Id)
	testkit.Equal(t, artwork.OrderLine(order.Id, 0), attached[0].Owner)

	missing := must(a.shop.UploadOrderLineArtwork(a.ctx, token, mine, forLine(1, a.upload(t, token, "line2.pdf"))))(t)
	testkit.Equal(t, artwork.OrderLine(order.Id, 1), missing.Owner)
	testkit.Equal(t, onMain(missing.Id), must(a.shop.GetOrder(a.ctx, token, mine))(t).Lines[1].ArtworkIds)
	_, err := a.shop.UploadOrderLineArtwork(a.ctx, token, mine, forLine(2, a.upload(t, token, "line3.pdf")))
	refused(t, storefront.OrderFailure{Cause: wire.Of[ordering.Error](
		ordering.OrderLineNotFound{OrderId: order.Id, LineId: "index-2"})}, err)

	must(a.staff.AcceptOrder(a.ctx, admin, order.Id, nil))(t)
	accepted := storefront.OrderAlreadyAcceptedForArtwork{OrderId: order.Id, Status: ordering.StatusOf(ordering.Accepted{})}
	late := a.upload(t, token, "late.pdf")
	_, err = a.shop.UploadOrderLineArtwork(a.ctx, token, mine, forLine(1, late))
	refused(t, accepted, err)
	_, err = a.shop.ReuploadOrderArtwork(a.ctx, token, mine, draft.Id, late)
	refused(t, accepted, err)

	must(a.staff.RequestArtworkChanges(a.ctx, admin, missing.Id, "Please outline fonts"))(t)
	fixed := must(a.shop.ReuploadOrderArtwork(a.ctx, token, mine, missing.Id, a.upload(t, token, "line2-v2.pdf")))(t)
	testkit.Equal(t, 2, fixed.RevisionCount)
	testkit.Equal(t, "line2-v2.pdf", string(fixed.LatestRevision.File.FileName))
}

func TestRevisionsAreCapped(t *testing.T) {
	a := emptyShop(t)
	token := a.signIn(t, b2bEmail).Token()
	policy := artwork.DefaultStoragePolicy()
	limit, _ := policy.RevisionCap(artwork.UploaderB2b)
	mine := storefront.Mine{OrderId: a.order(t, token, byTransfer(quick(quickItem(flyers(500))))).Id}
	var id shared.ArtworkId
	for range limit { // from the second on, this is a revision of the first
		id = must(a.shop.UploadOrderLineArtwork(a.ctx, token, mine, forLine(0, a.upload(t, token, "rev.pdf"))))(t).Id
	}
	extra := a.upload(t, token, "extra.pdf")
	_, err := a.shop.ReuploadOrderArtwork(a.ctx, token, mine, id, extra)
	refused(t, artworkFailure(artwork.TooManyRevisions{Id: id, Max: limit}), err)
	must(a.shop.UploadDraftArtwork(a.ctx, token, draftRequest(extra)))(t) // still staged
}
