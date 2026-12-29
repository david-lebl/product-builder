package templates

import (
	"fmt"
	"regexp"
	"strings"
	"unicode/utf16"

	"mpbuilder/shared"
)

func (m email) text() string {
	parts := []string{m.greeting, m.heading}
	for _, b := range m.blocks {
		parts = append(parts, b.text())
	}
	return strings.Join(append(parts, m.signOff...), "\n\n") + "\n"
}

func (p paragraph) text() string { return string(p) }

func (c callout) text() string {
	quoted := c.label + ":\n"
	if c.body == "" {
		return quoted
	}
	body := strings.TrimSuffix(lineBreaks.Replace(c.body), "\n")
	return quoted + "> " + strings.ReplaceAll(body, "\n", "\n> ")
}

var lineBreaks = strings.NewReplacer("\r\n", "\n", "\r", "\n")

func (t table) text() string {
	rows := t.rows
	if t.total != nil {
		rows = append(rows[:len(rows):len(rows)], *t.total)
	}
	width := 0
	for _, r := range rows {
		width = max(width, utf16Len(r.label))
	}
	lines := make([]string, len(rows))
	for i, r := range rows {
		lines[i] = "  " + r.label + strings.Repeat(" ", width-utf16Len(r.label)) + "  " + r.value
	}
	return strings.Join(lines, "\n")
}

// utf16Len is the length in UTF-16 units, by which the Scala server aligns columns.
func utf16Len(s string) (n int) {
	for _, r := range s {
		n += utf16.RuneLen(r)
	}
	return n
}

func (b button) text() string { return b.label + ": " + b.url }

const (
	ink    = "#1f2937"
	muted  = "#6b7280"
	accent = "#4f46e5"
	line   = "#e5e7eb"

	paragraphStyle = "margin:0 0 16px;font-size:15px;line-height:1.55;color:" + ink
	cellStyle      = "padding:8px 0;border-bottom:1px solid " + line + ";font-size:14px;color:" + ink
	totalStyle     = "padding:10px 0;font-size:15px;font-weight:700;color:" + ink
	right          = ";text-align:right;white-space:nowrap"
)

// htmlEscaper writes the entities the Scala server does; html.EscapeString spells the quotation mark differently.
var htmlEscaper = strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", `"`, "&quot;", "'", "&#39;")

// markup fills a template with escaped values.
func markup(template string, values ...string) string {
	escaped := make([]any, len(values))
	for i, v := range values {
		escaped[i] = htmlEscaper.Replace(v)
	}
	return fmt.Sprintf(template, escaped...)
}

func (p paragraph) html() string {
	return markup(`<p style="`+paragraphStyle+`">%s</p>`, string(p))
}

func (c callout) html() string {
	return markup(`<div style="margin:0 0 16px;padding:12px 16px;border-left:4px solid #f59e0b;background:#fffbeb;border-radius:4px">`+
		`<div style="font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.04em;color:#92400e;margin-bottom:4px">%s</div>`+
		`<div style="font-size:15px;line-height:1.5;color:`+ink+`;white-space:pre-line">%s</div></div>`, c.label, c.body)
}

func (t table) html() string {
	var rows strings.Builder
	write := func(style string, r tableRow) {
		rows.WriteString(markup(`<tr><td style="`+style+`">%s</td><td style="`+style+right+`">%s</td></tr>`, r.label, r.value))
	}
	for _, r := range t.rows {
		write(cellStyle, r)
	}
	if t.total != nil {
		write(totalStyle, *t.total)
	}
	return `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin:0 0 16px">` +
		rows.String() + `</table>`
}

func (b button) html() string {
	return markup(`<p style="margin:8px 0 24px"><a href="%s" style="display:inline-block;padding:12px 20px;background:`+accent+
		`;color:#ffffff;text-decoration:none;border-radius:6px;font-weight:600;font-size:15px">%s</a></p>`, b.url, b.label)
}

// marginBar is a bar that starts a line. The Scala server drops it (with the blanks before it) even inside what people
// wrote; the outbox of both servers holds the same mails.
var marginBar = regexp.MustCompile(`([\r\n])[\x00-\x09\x0b\x0c\x0e-\x20]*\|`)

func (m email) html(shopName string, language shared.Language) string {
	var body, footer strings.Builder
	for _, b := range m.blocks {
		body.WriteString(b.html() + "\n")
	}
	for _, s := range m.signOff {
		footer.WriteString(markup(`<p style="margin:0 0 8px;font-size:14px;line-height:1.5;color:`+muted+`;white-space:pre-line">%s</p>`, s))
	}
	page := `<!doctype html>
<html lang="` + language.Code() + `"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">` +
		markup(`<title>%s</title>`, m.subject) + `</head>
<body style="margin:0;padding:0;background:#f3f4f6;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f3f4f6"><tr><td align="center" style="padding:24px 12px">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:600px;background:#ffffff;border-radius:8px;border:1px solid ` + line + `">
` + markup(`<tr><td style="padding:20px 28px;border-bottom:1px solid `+line+`;font-size:18px;font-weight:700;color:`+accent+`">%s</td></tr>`, shopName) + `
<tr><td style="padding:28px">
` + paragraph(m.greeting).html() + `
` + markup(`<h1 style="margin:0 0 16px;font-size:22px;line-height:1.3;color:`+ink+`">%s</h1>`, m.heading) + `
` + body.String() + `<div style="margin-top:24px;padding-top:16px;border-top:1px solid ` + line + `">` + footer.String() + `</div>
</td></tr></table>
</td></tr></table>
</body></html>
`
	return marginBar.ReplaceAllString(page, "$1")
}

// formatMoney writes money as customers read it: "1 234,50 Kč", "CZK 1,234.50".
func formatMoney(amount shared.Money, currency shared.Currency, language shared.Language) string {
	rounded := amount.Rounded().Value()
	whole, cents, _ := strings.Cut(rounded.Abs().String(), ".")
	groupSeparator, decimalPoint := ",", "."
	if language == shared.Cs {
		groupSeparator, decimalPoint = "\u00a0", ","
	}
	for i := len(whole) - 3; i > 0; i -= 3 {
		whole = whole[:i] + groupSeparator + whole[i:]
	}
	number := whole + decimalPoint + cents
	if rounded.Sign() < 0 {
		number = "−" + number
	}
	switch {
	case currency == shared.USD:
		return "$" + number
	case currency == shared.GBP:
		return "£" + number
	case language == shared.Cs && currency == shared.EUR:
		return number + "\u00a0€"
	case language == shared.Cs:
		return number + "\u00a0Kč"
	case currency == shared.EUR:
		return "€" + number
	default:
		return "CZK " + number
	}
}
