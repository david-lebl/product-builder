package storefront_test

import (
	"slices"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
)

func TestGuestOrderOpensByItsLink(t *testing.T) {
	a := emptyShop(t)
	buyer, admin := a.guest(t), a.admin(t)
	source := quick(quickItem(flyers(500)))
	order, other := a.order(t, buyer, byTransfer(source)), a.order(t, buyer, byTransfer(source))
	link, otherLink := storefront.Link{Key: *order.AccessKey}, storefront.Link{Key: *other.AccessKey}
	if link == otherLink {
		t.Fatal("two orders share a key")
	}

	// The e-mail is opened later, in another browser.
	token := a.guest(t)
	testkit.Equal(t, order.Id, must(a.shop.GetOrder(a.ctx, token, link))(t).Id)
	payment := must(a.shop.GetOrderPaymentInstructions(a.ctx, token, link))(t)
	testkit.Equal(t, order.Totals.GrandTotalGross, payment.V.(ordering.BankTransferQR).Amount)
	view := must(a.shop.UploadOrderLineArtwork(a.ctx, token, link, forLine(0, a.upload(t, token, "flyer.pdf"))))(t)
	listed := must(a.shop.ListOrderArtworks(a.ctx, token, link))(t)
	testkit.Equal(t, 1, len(listed))
	testkit.Equal(t, view.Id, listed[0].Id)
	noted := must(a.shop.UpdateOrderLineProductionNote(a.ctx, token, link, order.Lines[0].LineId,
		storefront.ProductionNoteRequest{Note: shared.Ptr("Matte look please")}))(t)
	testkit.Equal(t, ordering.OrderActor{V: ordering.CustomerActor{Name: anna.FullName}},
		noted.StatusHistory[len(noted.StatusHistory)-1].Actor)

	_, err := a.shop.GetOrder(a.ctx, token, storefront.Link{Key: unknownKey})
	refused(t, linkNotFound, err)
	_, err = a.shop.GetOrder(a.ctx, token, storefront.Mine{OrderId: order.Id})
	refused(t, storefront.NotACustomerSession{}, err)
	_, err = a.shop.ReuploadOrderArtwork(a.ctx, token, otherLink, view.Id, a.upload(t, token, "cross.pdf"))
	refused(t, storefront.OrderNotOwned{OrderId: other.Id}, err)

	must(a.staff.AcceptOrder(a.ctx, admin, order.Id, nil))(t)
	must(a.staff.RequestArtworkChanges(a.ctx, admin, view.Id, "Please add 3 mm bleed"))(t)
	fixed := must(a.shop.ReuploadOrderArtwork(a.ctx, token, link, view.Id, a.upload(t, token, "flyer-v2.pdf")))(t)
	testkit.Equal(t, 2, fixed.RevisionCount)

	customer := a.signIn(t, b2bEmail).Token()
	testkit.Equal(t, order.Id, must(a.shop.GetOrder(a.ctx, customer, link))(t).Id)
	testkit.Equal(t, 0, len(must(a.shop.ListMyOrders(a.ctx, customer))(t)))
	_, err = a.shop.GetOrder(a.ctx, customer, storefront.Mine{OrderId: order.Id})
	refused(t, storefront.OrderNotOwned{OrderId: order.Id}, err)
}

func TestCustomerClaimsAGuestOrder(t *testing.T) {
	a := emptyShop(t)
	guest := a.guest(t)
	order := a.order(t, guest, byTransfer(quick(quickItem(flyers(500)))))
	link := storefront.Link{Key: *order.AccessKey}
	_, err := a.shop.LinkGuestOrderToAccount(a.ctx, guest, link)
	refused(t, storefront.NotACustomerSession{}, err)

	session := a.signIn(t, b2bEmail)
	token := session.Token()
	_, err = a.shop.LinkGuestOrderToAccount(a.ctx, token, storefront.Link{Key: unknownKey})
	refused(t, linkNotFound, err)
	linked := must(a.shop.LinkGuestOrderToAccount(a.ctx, token, link))(t)
	testkit.Equal(t, &session.Customer.Id, linked.Customer.CustomerId)
	if linked.AccessKey != nil {
		t.Error("the link was not revoked")
	}
	testkit.Equal(t, order.Id, must(a.shop.GetOrder(a.ctx, token, storefront.Mine{OrderId: order.Id}))(t).Id)
	if mine := must(a.shop.ListMyOrders(a.ctx, token))(t); !slices.ContainsFunc(mine, func(o *ordering.OrderView) bool {
		return o.Id == order.Id
	}) {
		t.Error("not among the customer's orders")
	}
	_, err = a.shop.GetOrder(a.ctx, token, link)
	refused(t, linkNotFound, err)
	_, err = a.shop.LinkGuestOrderToAccount(a.ctx, token, link)
	refused(t, linkNotFound, err)
}
