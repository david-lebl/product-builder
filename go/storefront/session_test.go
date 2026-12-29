package storefront_test

import (
	"testing"

	"mpbuilder/demodata"
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestSignInWithOneTimeCode(t *testing.T) {
	a := emptyShop(t)
	request := func(who identity.LoginIdentifierCase) (identity.OtpChallengeView, error) {
		return a.shop.RequestCustomerOtp(a.ctx, storefront.OtpRequest{Identifier: identity.LoginIdentifier{V: who}, Language: shared.En})
	}
	challenge := must(request(identity.CompanyRegNo{RegistrationNumber: "12345601"}))(t)
	code, _ := a.Otp.CodeFor(challenge.ChallengeId)
	guest := a.guest(t)
	signedIn := must(a.shop.VerifyOtp(a.ctx, guest, storefront.OtpVerifyRequest{ChallengeId: challenge.ChallengeId, Code: code}))(t)
	testkit.Equal(t, "Print Shop Pro s.r.o.", string(signedIn.Session.Customer.Company.LegalName))

	_, err := a.shop.CurrentSession(a.ctx, guest)
	refused(t, sessionNotFound, err)
	if _, err := request(identity.Email{Email: "karel@suspendedco.cz"}); err == nil {
		t.Error("a suspended customer got a code")
	}
}

func TestStaffCannotSignIn(t *testing.T) {
	a := emptyShop(t)
	guest := a.guest(t)
	_, err := a.shop.LoginWithPassword(a.ctx, guest, login("admin@printshop.cz", demodata.EmployeePassword))
	refused(t, storefront.NotAShopperSession{}, err)
	if kept := must(a.shop.CurrentSession(a.ctx, guest))(t); kept.Customer != nil {
		t.Error("the guest was signed in")
	}
}

func TestSignInCarriesTheGuestsWorkOver(t *testing.T) {
	a := emptyShop(t)
	guest := a.guest(t)
	draft := a.draft(t, guest)
	guestCart := a.add(t, guest, addRequest(flyers(250)))
	pending := a.upload(t, guest, "flyer.pdf")

	if _, err := a.shop.LoginWithPassword(a.ctx, guest, login(b2bEmail, "wrong")); err == nil {
		t.Fatal("signed in with a wrong password")
	}
	testkit.Equal(t, guest, must(a.shop.CurrentSession(a.ctx, guest))(t).Token())

	signedIn := must(a.shop.LoginWithPassword(a.ctx, guest, login(b2bEmail, demodata.CustomerPassword)))(t)
	token, owner := signedIn.Session.Token(), shared.CustomerShopper(signedIn.Session.Customer.Id)
	testkit.Equal(t, 0, len(signedIn.DroppedCartLines))
	testkit.Equal(t, artwork.DraftOf(owner), must(a.Artwork.GetById(a.ctx, draft.Id))(t).Owner)
	testkit.Equal(t, artwork.DraftOf(owner), must(a.shop.UploadDraftArtwork(a.ctx, token, draftRequest(pending)))(t).Owner)

	r := addRequest(flyers(500))
	r.ArtworkIds = onMain(draft.Id)
	added := a.add(t, token, r)
	testkit.Equal(t, owner, added.Owner)
	testkit.Equal(t, 2, len(added.Lines))
	testkit.Equal(t, guestCart.Lines[0].LineId, added.Lines[0].LineId)
	testkit.Equal(t, onMain(draft.Id), added.Lines[1].ArtworkIds)

	_, err := a.shop.UploadDraftArtwork(a.ctx, guest, draftRequest(pending))
	refused(t, sessionNotFound, err)

	signedOut := must(a.shop.Logout(a.ctx, token))(t)
	if signedOut.Customer != nil || signedOut.Token() == token {
		t.Errorf("signed out as %+v", signedOut)
	}
	_, err = a.shop.CurrentSession(a.ctx, token)
	refused(t, sessionNotFound, err)
	if c := must(a.shop.GetCart(a.ctx, signedOut.Token()))(t); c.Cart != nil {
		t.Error("the new guest sees the customer's cart")
	}
}

func TestCompanyLookup(t *testing.T) {
	a := emptyShop(t)
	guest := a.guest(t)
	company := must(a.shop.LookupCompany(a.ctx, guest, "289 911 25"))(t)
	testkit.Equal(t, "Atelier Nova s.r.o.", string(company.LegalName))
	testkit.Equal(t, company, must(a.shop.LookupCompany(a.ctx, guest, "cz28991125"))(t))

	_, err := a.shop.LookupCompany(a.ctx, guest, "87654334")
	refused(t, storefront.CompanyLookupFailure{Cause: wire.Of[customers.CompanyLookupError](
		customers.CompanyNotFound{RegistrationNumber: "87654334"})}, err)
	_, err = a.shop.LookupCompany(a.ctx, guest, "28991126")
	refusedWith[storefront.CompanyLookupFailure](t, err)
	_, err = a.shop.LookupCompany(a.ctx, noSuchToken, "28991125")
	refused(t, sessionNotFound, err)
}
