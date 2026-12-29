// Package templates renders customer e-mails in English and Czech, as plain text and as inline-styled HTML that
// survives mail clients.
package templates

import (
	"strings"

	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

const DefaultShopName = "PrintCraft Studio"

type Branding struct {
	ShopName string
	// StorefrontUrl is the public base URL of the storefront. Without it mails carry no links.
	StorefrontUrl string
}

// orderUrl is the page to follow the order on, or "".
func (b Branding) orderUrl(page notifications.OrderPage) string {
	if b.StorefrontUrl == "" {
		return ""
	}
	base := strings.TrimSuffix(b.StorefrontUrl, "/")
	if guest, ok := page.V.(notifications.GuestPage); ok {
		return base + "/#/order/" + guest.AccessKey
	}
	return base + "/#/account"
}

type renderer struct{ branding Branding }

// New is a renderer for the e-mail channel only.
func New(branding Branding) notifications.Renderer { return renderer{branding} }

func (r renderer) Render(content notifications.Content, recipient notifications.Recipient) (notifications.RenderedMessage, error) {
	if recipient.Channel() != notifications.ChannelEmail {
		return notifications.RenderedMessage{}, notifications.UnsupportedChannel{Channel: recipient.Channel()}
	}
	t := translator(recipient.Language)
	m := compose(content, t, r.branding)
	m.greeting = t.s("Hello,", "Dobrý den,")
	if name := wire.Trim(recipient.Name); name != "" && recipient.Language == shared.En {
		m.greeting = "Hello " + name + "," // Czech would need the vocative
	}
	shop := r.branding.ShopName
	m.signOff = []string{
		t.s("Questions? Just reply to this e-mail.", "Máte dotaz? Stačí odpovědět na tento e-mail."),
		t.f("Thank you,\nthe %s team", "Děkujeme,\ntým %s", shop),
	}
	return notifications.RenderedMessage{V: notifications.EmailMessage{
		Subject: m.subject + " | " + shop,
		Text:    m.text(),
		Html:    m.html(shop, recipient.Language),
	}}, nil
}
