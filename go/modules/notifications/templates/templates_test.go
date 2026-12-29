package templates

import (
	"encoding/json/v2"
	"os"
	"strings"
	"testing"

	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func golden[T any](t *testing.T, file string) (cases []T) {
	t.Helper()
	b, err := os.ReadFile("testdata/" + file)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(b, &cases); err != nil {
		t.Fatal(err)
	}
	if len(cases) == 0 {
		t.Fatalf("%s is empty", file)
	}
	return cases
}

func TestMailsMatchTheScalaServer(t *testing.T) {
	seen := map[notifications.Kind]bool{}
	for _, c := range golden[struct {
		Content   notifications.Content   `json:"content"`
		Recipient notifications.Recipient `json:"recipient"`
		Branding  struct {
			ShopName      string  `json:"shopName"`
			StorefrontUrl *string `json:"storefrontUrl"`
		} `json:"branding"`
		Rendered notifications.RenderedMessage `json:"rendered"`
	}](t, "email_renders.json") {
		branding := Branding{ShopName: c.Branding.ShopName}
		if c.Branding.StorefrontUrl != nil {
			branding.StorefrontUrl = *c.Branding.StorefrontUrl
		}
		got, err := New(branding).Render(c.Content, c.Recipient)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, c.Rendered, got)
		seen[notifications.KindOf(c.Content)] = true
	}
	testkit.Equal(t, len(notifications.Kinds), len(seen))
}

func TestMoneyMatchesTheScalaServer(t *testing.T) {
	for _, c := range golden[struct {
		Amount    shared.Money    `json:"amount"`
		Currency  shared.Currency `json:"currency"`
		Language  shared.Language `json:"language"`
		Formatted string          `json:"formatted"`
	}](t, "money_format.json") {
		testkit.Equal(t, c.Formatted, formatMoney(c.Amount, c.Currency, c.Language))
	}
}

func render(t *testing.T, branding Branding, name string, content notifications.ContentCase) notifications.EmailMessage {
	t.Helper()
	m, err := New(branding).Render(notifications.Content{V: content}, notifications.Recipient{
		Name: name, Language: shared.En, Address: notifications.EmailTo("alice@example.com"),
	})
	if err != nil {
		t.Fatal(err)
	}
	return m.V.(notifications.EmailMessage)
}

var (
	accountOrder = notifications.OrderRef{Number: "ORD-2026-0042", Page: notifications.OrderPage{V: notifications.AccountPage{}}}
	guestOrder   = notifications.OrderRef{Number: "ORD-2026-0043", Page: notifications.OrderPage{V: notifications.GuestPage{AccessKey: "key-43"}}}
)

func contains(t *testing.T, s string, want bool, parts ...string) {
	t.Helper()
	for _, part := range parts {
		if strings.Contains(s, part) != want {
			t.Errorf("contains %q: want %v in\n%s", part, want, s)
		}
	}
}

func TestHtmlEscapesWhatPeopleTyped(t *testing.T) {
	order := accountOrder
	order.Number = `<img src=x>`
	mail := render(t, Branding{ShopName: "Print & <Craft>", StorefrontUrl: `https://shop.test/?a=1&b="2"`}, `Bob <b>"Admin"</b> & Co`,
		notifications.OrderOnHold{Order: order, Reason: `<script>alert("xss" & 'boom')</script>`})
	contains(t, mail.Html, false, "<script>", "<img", "<b>", "<Craft>", `b="2"`)
	contains(t, mail.Html, true,
		"&lt;script&gt;alert(&quot;xss&quot; &amp; &#39;boom&#39;)&lt;/script&gt;",
		"Hello Bob &lt;b&gt;&quot;Admin&quot;&lt;/b&gt; &amp; Co,",
		"Print &amp; &lt;Craft&gt;",
		"https://shop.test/?a=1&amp;b=&quot;2&quot;",
		"<title>Order &lt;img src=x&gt; is on hold</title>")
	contains(t, mail.Text, true, `<script>alert("xss" & 'boom')</script>`)
}

func TestPercentSignsAreKept(t *testing.T) {
	mail := render(t, Branding{ShopName: "100%s Print"}, "%d", notifications.OrderOnHold{Order: accountOrder, Reason: "50% %v grey"})
	contains(t, mail.Html, true, "100%s Print", "Hello %d,", "50% %v grey")
	contains(t, mail.Text+mail.Subject, true, "the 100%s Print team", "50% %v grey", "| 100%s Print")
}

func TestOrdersAreLinkedOnlyWithAStorefront(t *testing.T) {
	linked, plain := Branding{ShopName: "S", StorefrontUrl: "https://shop.test/"}, Branding{ShopName: "S"}
	account := render(t, linked, "A", notifications.OrderAccepted{Order: accountOrder})
	guest := render(t, linked, "A", notifications.OrderAccepted{Order: guestOrder})
	for _, body := range []string{account.Text, account.Html} {
		contains(t, body, true, "https://shop.test/#/account")
		contains(t, body, false, "#/order/")
	}
	for _, body := range []string{guest.Text, guest.Html} {
		contains(t, body, true, "https://shop.test/#/order/key-43")
	}
	contains(t, render(t, plain, "A", notifications.OrderAccepted{Order: guestOrder}).Html, false, "href", "key-43")

	changes := notifications.ArtworkChangesRequested{Order: guestOrder, Item: "Flyers", Notes: "Missing bleed"}
	contains(t, render(t, linked, "A", changes).Text, true, "Upload a corrected file: https://shop.test/#/order/key-43")
	contains(t, render(t, linked, "A", changes).Text, false, "replying to this e-mail")
	contains(t, render(t, plain, "A", changes).Text, true, "replying to this e-mail")
}

func TestGuestsAreToldToKeepTheLink(t *testing.T) {
	received := func(order notifications.OrderRef) notifications.OrderReceived {
		return notifications.OrderReceived{
			Order: order, TotalGross: shared.MoneyInt(100), Currency: shared.CZK,
			Delivery: notifications.DeliveryInfo{V: notifications.Courier{Service: "PPL", Address: "Praha"}},
			Payment:  notifications.PaymentInfo{V: notifications.Card{}},
		}
	}
	linked := Branding{ShopName: "S", StorefrontUrl: "https://shop.test"}
	contains(t, render(t, linked, "A", received(guestOrder)).Text, true, "Keep this e-mail")
	contains(t, render(t, linked, "A", received(accountOrder)).Text, false, "Keep this e-mail")
	contains(t, render(t, Branding{ShopName: "S"}, "A", received(guestOrder)).Text, false, "Keep this e-mail")
}

func TestOnlyEmailIsSupported(t *testing.T) {
	address, err := notifications.ParseRecipientAddress(notifications.ChannelSms, "+420777123456")
	if err != nil {
		t.Fatal(err)
	}
	_, err = New(Branding{}).Render(notifications.Content{V: notifications.OrderAccepted{Order: accountOrder}},
		notifications.Recipient{Name: "Bob", Language: shared.Cs, Address: address})
	if err != (notifications.UnsupportedChannel{Channel: notifications.ChannelSms}) {
		t.Errorf("got %v", err)
	}
}
