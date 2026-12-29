package templates

import (
	"fmt"

	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
)

// email is a mail before it is rendered as text and as HTML.
type email struct {
	subject, heading string
	greeting         string
	blocks           []block
	signOff          []string
}

type (
	block interface {
		text() string
		html() string
	}
	paragraph string
	// callout quotes what staff or the customer needs to see at once: a reason, notes, a sign-in code.
	callout struct{ label, body string }
	// table lists its rows and an emphasised total, if any.
	table struct {
		rows  []tableRow
		total *tableRow
	}
	tableRow struct{ label, value string }
	button   struct{ label, url string }
)

// translator picks the wording of one language.
type translator shared.Language

func (t translator) s(en, cs string) string {
	if t == translator(shared.Cs) {
		return cs
	}
	return en
}

func (t translator) f(en, cs string, args ...any) string { return fmt.Sprintf(t.s(en, cs), args...) }

func (t translator) para(en, cs string, args ...any) paragraph {
	return paragraph(t.f(en, cs, args...))
}

func (t translator) money(m shared.Money, c shared.Currency) string {
	return formatMoney(m, c, shared.Language(t))
}

func (t translator) reason(text string) callout { return callout{t.s("Reason", "Důvod"), text} }

func compose(content notifications.Content, t translator, branding Branding) email {
	switch c := content.V.(type) {
	case notifications.OrderReceived:
		return orderReceived(c, t, branding)

	case notifications.PaymentReceived:
		return email{
			subject: t.f("Payment received for order %s", "Platba za objednávku %s přijata", c.Order.Number),
			heading: t.s("Payment received", "Platba přijata"),
			blocks: withLink(c.Order, t, branding,
				t.para("We have received your payment of %s for order %s. Thank you!",
					"Obdrželi jsme platbu %s za objednávku %s. Děkujeme!", t.money(c.Amount, c.Currency), c.Order.Number)),
		}

	case notifications.OrderAccepted:
		return email{
			subject: t.f("Order %s accepted", "Objednávka %s je přijata ke zpracování", c.Order.Number),
			heading: t.s("Your order is accepted", "Objednávku jsme přijali ke zpracování"),
			blocks: withLink(c.Order, t, branding,
				t.para("The print files for order %s are fine and the order is heading into production.",
					"Podklady k objednávce %s jsou v pořádku a objednávka míří do výroby.", c.Order.Number)),
		}

	case notifications.OrderOnHold:
		return email{
			subject: t.f("Order %s is on hold", "Objednávka %s je pozastavena", c.Order.Number),
			heading: t.s("Your order is on hold", "Objednávku jsme pozastavili"),
			blocks: withLink(c.Order, t, branding,
				t.para("We had to put order %s on hold. We need your input to continue:",
					"Objednávku %s jsme museli pozastavit. Abychom mohli pokračovat, potřebujeme od vás reakci:", c.Order.Number),
				t.reason(c.Reason),
				t.para("Simply reply to this e-mail.", "Stačí odpovědět na tento e-mail.")),
		}

	case notifications.OrderResumed:
		return email{
			subject: t.f("Order %s resumed", "Objednávka %s pokračuje", c.Order.Number),
			heading: t.s("We are back on it", "Pokračujeme ve zpracování"),
			blocks: withLink(c.Order, t, branding,
				t.para("Order %s is no longer on hold and we are processing it again.",
					"Objednávka %s už není pozastavená a pokračujeme v jejím zpracování.", c.Order.Number)),
		}

	case notifications.ReadyForPickup:
		where := t.s("at our shop", "na naší provozovně")
		if c.Place != nil {
			where = c.Place.Name + ", " + c.Place.Address
		}
		blocks := []block{t.para("Order %s is done and waiting for you: %s.",
			"Objednávka %s je hotová a čeká na vás: %s.", c.Order.Number, where)}
		if c.Place != nil && c.Place.OpeningHours != nil {
			blocks = append(blocks, table{rows: []tableRow{{t.s("Opening hours", "Otevírací doba"), *c.Place.OpeningHours}}})
		}
		return email{
			subject: t.f("Order %s is ready for pickup", "Objednávka %s je připravena k vyzvednutí", c.Order.Number),
			heading: t.s("Ready for pickup", "Připraveno k vyzvednutí"),
			blocks:  withLink(c.Order, t, branding, blocks...),
		}

	case notifications.OrderDispatched:
		via := ""
		if c.Service != nil {
			via = t.f(" with %s", " přepravní službou %s", *c.Service)
		}
		return email{
			subject: t.f("Order %s is on its way", "Objednávka %s je na cestě", c.Order.Number),
			heading: t.s("Your order is on its way", "Objednávka je na cestě"),
			blocks: withLink(c.Order, t, branding,
				t.para("We have dispatched order %s%s.", "Objednávku %s jsme odeslali%s.", c.Order.Number, via)),
		}

	case notifications.OrderCancelled:
		return email{
			subject: t.f("Order %s was cancelled", "Objednávka %s byla zrušena", c.Order.Number),
			heading: t.s("Order cancelled", "Objednávka zrušena"),
			blocks: withLink(c.Order, t, branding,
				t.para("Order %s was cancelled.", "Objednávka %s byla zrušena.", c.Order.Number),
				t.reason(c.Reason),
				t.para("If you have already paid, we will refund you. If this is a mistake, please reply to this e-mail.",
					"Pokud jste již platili, peníze vám vrátíme. Pokud jde o omyl, odpovězte prosím na tento e-mail.")),
		}

	case notifications.ArtworkChangesRequested:
		var upload block = t.para("You can send the corrected file by replying to this e-mail.",
			"Upravený soubor nám můžete poslat odpovědí na tento e-mail.")
		if url := branding.orderUrl(c.Order.Page); url != "" {
			upload = button{t.s("Upload a corrected file", "Nahrát upravený soubor"), url}
		}
		return email{
			subject: t.f("Order %s: please upload new artwork", "Objednávka %s: potřebujeme upravené podklady", c.Order.Number),
			heading: t.s("We need updated artwork", "Potřebujeme upravené tiskové podklady"),
			blocks: []block{
				t.para("While checking the print file for “%s” in order %s we found a problem. Please upload a corrected file.",
					"Při kontrole podkladů k položce „%s“ objednávky %s jsme narazili na problém. Nahrajte prosím upravený soubor.",
					c.Item, c.Order.Number),
				callout{t.s("Notes from our prepress team", "Poznámka z předtiskové přípravy"), c.Notes},
				upload,
			},
		}

	case notifications.ArtworkRejected:
		return email{
			subject: t.f("Order %s: artwork rejected", "Objednávka %s: podklady nelze použít", c.Order.Number),
			heading: t.s("We cannot print this artwork", "Tiskové podklady nelze použít"),
			blocks: withLink(c.Order, t, branding,
				t.para("We cannot use the file for “%s” in order %s for printing.",
					"Soubor k položce „%s“ objednávky %s nemůžeme použít pro tisk.", c.Item, c.Order.Number),
				t.reason(c.Reason),
				t.para("Please reply to this e-mail so we can agree on how to proceed.",
					"Odpovězte prosím na tento e-mail a domluvíme se, jak dál.")),
		}

	case notifications.LoginOtp:
		return loginOtp(c, t)

	default:
		panic(fmt.Sprintf("unknown notification content %T", c))
	}
}

func orderReceived(c notifications.OrderReceived, t translator, branding Branding) email {
	total := t.money(c.TotalGross, c.Currency)
	pieces := t.s("pcs", "ks")
	rows := make([]tableRow, len(c.Lines))
	for i, l := range c.Lines {
		quantity := fmt.Sprintf("%d %s", l.Quantity, pieces)
		if l.Copies > 1 {
			quantity = fmt.Sprintf("%d × %s", l.Copies, quantity)
		}
		rows[i] = tableRow{l.Description, quantity}
	}
	blocks := []block{
		t.para("We have received your order. Before it goes to production we check your print files — if anything needs fixing, we will get in touch.",
			"Vaši objednávku jsme přijali. Než ji pošleme do výroby, zkontrolujeme tiskové podklady — pokud bude něco potřeba upravit, ozveme se."),
		table{rows, &tableRow{t.s("Total incl. VAT & delivery", "Celkem vč. DPH a dopravy"), total}},
		delivery(c.Delivery, t),
	}
	blocks = append(blocks, payment(c.Payment, t, total)...)
	if _, guest := c.Order.Page.V.(notifications.GuestPage); guest && branding.StorefrontUrl != "" {
		blocks = append(blocks, t.para(
			"Keep this e-mail: the button below opens your order, where you can follow its progress and upload print files. Anyone with the link can see the order, so do not share it.",
			"Tento e-mail si uschovejte: tlačítko níže otevře vaši objednávku, kde můžete sledovat její průběh a nahrávat tisková data. Objednávku uvidí každý, kdo má odkaz, proto jej nikomu nepřeposílejte."))
	}
	return email{
		subject: t.f("We received your order %s", "Přijali jsme vaši objednávku %s", c.Order.Number),
		heading: t.f("Thank you for your order %s", "Děkujeme za objednávku %s", c.Order.Number),
		blocks:  withLink(c.Order, t, branding, blocks...),
	}
}

func delivery(d notifications.DeliveryInfo, t translator) block {
	switch d := d.V.(type) {
	case notifications.Pickup:
		hours := ""
		if d.Place.OpeningHours != nil {
			hours = t.f(" (Opening hours: %s)", " (Otevírací doba: %s)", *d.Place.OpeningHours)
		}
		return t.para("Pickup at %s, %s%s.", "Vyzvednutí: %s, %s%s.", d.Place.Name, d.Place.Address, hours)
	case notifications.Courier:
		return t.para("Delivery by %s to %s.", "Doručí %s na adresu %s.", d.Service, d.Address)
	default:
		panic(fmt.Sprintf("unknown delivery %T", d))
	}
}

func payment(p notifications.PaymentInfo, t translator, total string) []block {
	switch p := p.V.(type) {
	case notifications.BankTransfer:
		rows := []tableRow{{t.s("Account (IBAN)", "Účet (IBAN)"), p.Iban}}
		if p.Bic != nil {
			rows = append(rows, tableRow{"BIC", *p.Bic})
		}
		rows = append(rows,
			tableRow{t.s("Account holder", "Majitel účtu"), p.AccountHolder},
			tableRow{t.s("Variable symbol", "Variabilní symbol"), p.VariableSymbol})
		return []block{
			t.para("Please pay by bank transfer. We will let you know as soon as the payment arrives.",
				"Objednávku prosím uhraďte bankovním převodem. Jakmile platbu přijmeme, dáme vám vědět."),
			table{rows, &tableRow{t.s("Amount", "Částka"), total}},
		}
	case notifications.Card:
		return []block{t.para("Card payment: we will confirm the payment separately.",
			"Platba kartou: potvrzení platby vám pošleme zvlášť.")}
	case notifications.OnAccount:
		due := ""
		if p.DueDays != nil {
			due = t.f(", due in %d days", " se splatností %d dní", *p.DueDays)
		}
		return []block{t.para("We will invoice your account%s.", "Fakturu vystavíme na váš účet%s.", due)}
	default:
		panic(fmt.Sprintf("unknown payment %T", p))
	}
}

func loginOtp(c notifications.LoginOtp, t translator) email {
	minutes := t.s("minutes", "minut")
	switch {
	case c.ExpiresInMinutes == 1:
		minutes = t.s("minute", "minutu")
	case c.ExpiresInMinutes >= 2 && c.ExpiresInMinutes <= 4:
		minutes = t.s("minutes", "minuty")
	}
	return email{
		subject: t.f("Your sign-in code: %s", "Váš přihlašovací kód: %s", c.Code),
		heading: t.s("Your sign-in code", "Přihlašovací kód"),
		blocks: []block{
			t.para("Use this one-time code to sign in to your account. It expires in %d %s.",
				"Pro přihlášení do svého účtu zadejte tento jednorázový kód. Kód je platný %d %s.", c.ExpiresInMinutes, minutes),
			callout{t.s("One-time code", "Jednorázový kód"), c.Code},
			t.para("If you did not request this code, you can safely ignore this e-mail.",
				"Pokud jste o přihlášení nežádali, můžete tento e-mail bezpečně ignorovat."),
		},
	}
}

// withLink ends the mail with a button to the order, when there is a storefront to link to.
func withLink(order notifications.OrderRef, t translator, branding Branding, blocks ...block) []block {
	if url := branding.orderUrl(order.Page); url != "" {
		blocks = append(blocks, button{t.s("View your order", "Zobrazit objednávku"), url})
	}
	return blocks
}
