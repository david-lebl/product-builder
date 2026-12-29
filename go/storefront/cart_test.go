package storefront_test

import (
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func update(cmd catalog.ConfigureProductCmd, note string) storefront.UpdateCartLineRequest {
	return storefront.UpdateCartLineRequest{Cmd: cmd, Currency: shared.CZK, Speed: shared.SpeedStandard, ProductionNote: &note}
}

func TestReopenAndEditACartLine(t *testing.T) {
	a := emptyShop(t)
	token := a.guest(t)
	first := a.draft(t, token)
	other := a.add(t, token, addRequest(flyers(250))).Lines[0]
	r := addRequest(flyers(500))
	r.Speed, r.Copies, r.ArtworkIds, r.ProductionNote = shared.SpeedExpress, 2, onMain(first.Id), shared.Ptr("logo side first")
	line := a.add(t, token, r).Lines[1]

	reopened := must(a.shop.GetCartLineConfiguration(a.ctx, token, line.LineId))(t)
	if reopened.Cmd.Specs.Bleed != nil {
		t.Error("the default bleed became a choice")
	}
	testkit.Equal(t, r.Speed, reopened.Speed)
	testkit.Equal(t, r.Copies, reopened.Copies)
	testkit.Equal(t, r.ProductionNote, reopened.ProductionNote)
	testkit.Equal(t, first.Id, reopened.Artworks[shared.ComponentMain].Id)
	again := addRequest(reopened.Cmd)
	testkit.Equal(t, line.Product, a.add(t, a.guest(t), again).Lines[0].Product)

	// The configurator lets go of the artwork of a line it edits, which must not delete it.
	if err := a.shop.DeleteDraftArtwork(a.ctx, token, first.Id); err != nil {
		t.Fatal(err)
	}
	must(a.Artwork.GetById(a.ctx, first.Id))(t)

	second := a.draft(t, token)
	edit := update(flyers(1000), "new note")
	edit.ArtworkIds = onMain(second.Id)
	edited := must(a.shop.UpdateCartLineConfiguration(a.ctx, token, line.LineId, edit))(t)
	testkit.Equal(t, 2, len(edited.Lines))
	testkit.Equal(t, other, edited.Lines[0])
	got := edited.Lines[1]
	testkit.Equal(t, line.LineId, got.LineId)
	testkit.Equal(t, shared.Quantity(1000), got.RunQuantity)
	testkit.Equal(t, shared.SpeedStandard, got.Speed)
	testkit.Equal(t, shared.Quantity(2), got.Copies)
	testkit.Equal(t, onMain(second.Id), got.ArtworkIds)
	testkit.Equal(t, "new note", *got.ProductionNote)
	if got.Price.NetAmount.Cmp(line.Price.NetAmount) == 0 {
		t.Error("not priced again")
	}
	if _, err := a.Artwork.GetById(a.ctx, first.Id); err == nil {
		t.Error("the replaced draft was kept")
	}
	_, err := a.shop.GetCartLineConfiguration(a.ctx, token, "line-missing")
	refused(t, storefront.OrderFailure{Cause: wire.Of[ordering.Error](ordering.CartLineNotFound{LineId: "line-missing"})}, err)
}

func TestACopiedLineGetsItsOwnArtwork(t *testing.T) {
	a := emptyShop(t)
	token := a.guest(t)
	draft := a.draft(t, token)
	r := addRequest(flyers(500))
	r.ArtworkIds = onMain(draft.Id)
	a.add(t, token, r)
	r.Cmd = flyers(1000)
	copied := a.add(t, token, r)
	copyId := copied.Lines[1].ArtworkIds[shared.ComponentMain]
	testkit.Equal(t, onMain(draft.Id), copied.Lines[0].ArtworkIds)
	if copyId == draft.Id {
		t.Fatal("both lines use the same artwork")
	}
	testkit.Equal(t, draft.Owner, must(a.Artwork.GetById(a.ctx, copyId))(t).Owner)

	order := a.order(t, token, byTransfer(cart))
	for i, id := range []shared.ArtworkId{draft.Id, copyId} {
		testkit.Equal(t, artwork.OrderLine(order.Id, i), must(a.Artwork.GetById(a.ctx, id))(t).Owner)
	}
}

func TestProductionNote(t *testing.T) {
	a := emptyShop(t)
	token, admin := a.signIn(t, b2bEmail).Token(), a.admin(t)
	r := addRequest(flyers(500))
	r.ProductionNote = shared.Ptr("  Logo side is the front  ")
	line := a.add(t, token, r).Lines[0]
	testkit.Equal(t, "Logo side is the front", *line.ProductionNote)
	edit := func(note string) *string {
		t.Helper()
		return must(a.shop.UpdateCartLineConfiguration(a.ctx, token, line.LineId, update(flyers(500), note)))(t).Lines[0].ProductionNote
	}
	if note := edit("   "); note != nil {
		t.Errorf("a blank note became %q", *note)
	}
	edit("Match Pantone 286 C")
	order := a.order(t, token, onAccount(cart))
	testkit.Equal(t, "Match Pantone 286 C", *order.Lines[0].ProductionNote)

	mine, lineId := storefront.Mine{OrderId: order.Id}, order.Lines[0].LineId
	change := storefront.ProductionNoteRequest{Note: shared.Ptr("Cut tight to trim")}
	changed := must(a.shop.UpdateOrderLineProductionNote(a.ctx, token, mine, lineId, change))(t)
	testkit.Equal(t, change.Note, changed.Lines[0].ProductionNote)
	must(a.staff.AcceptOrder(a.ctx, admin, order.Id, nil))(t)
	_, err := a.shop.UpdateOrderLineProductionNote(a.ctx, token, mine, lineId, change)
	refused(t, storefront.OrderFailure{Cause: wire.Of[ordering.Error](ordering.ProductionNoteLocked{
		OrderId: order.Id, Status: ordering.StatusOf(ordering.Accepted{}),
	})}, err)
}
