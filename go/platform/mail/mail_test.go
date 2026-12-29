package mail

import (
	"bytes"
	"context"
	"io"
	"mime"
	"mime/multipart"
	"mime/quotedprintable"
	"net/mail"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var order = Message{
	From:    Mailbox{"orders@shop.test", "PrintCraft Studio"},
	To:      Mailbox{"jana@example.cz", "Jana Nováková"},
	ReplyTo: "help@shop.test",
	Subject: "Objednávka ORD-2026-0007 byla pozastavena, potvrďte prosím barvu výseku",
	Text:    "Dobrý den,\n\nPotvrďte prosím barvu.",
	Html:    "<p>Dobrý den,</p><p>Potvrďte prosím barvu.</p>",
	Headers: map[string]string{"X-Notification-Id": "order/ord-7/status/OnHold/1", "X-Custom-Trace": "trace-42"},
}

// checkMessage parses a rendered message the way a mail program does and compares it with m.
func checkMessage(t *testing.T, raw []byte, m Message) {
	t.Helper()
	parsed, err := mail.ReadMessage(bytes.NewReader(raw))
	if err != nil {
		t.Fatalf("%v\n%s", err, raw)
	}
	for name, want := range map[string]Mailbox{"From": m.From, "To": m.To} {
		a, err := parsed.Header.AddressList(name)
		if err != nil || len(a) != 1 || a[0].Address != string(want.Email) || a[0].Name != want.Name {
			t.Errorf("%s: %v, %v", name, a, err)
		}
	}
	decoder := mime.WordDecoder{}
	if got, err := decoder.DecodeHeader(parsed.Header.Get("Subject")); err != nil || got != m.Subject {
		t.Errorf("Subject: %q, %v", got, err)
	}
	if got := parsed.Header.Get("Reply-To"); got != string(m.ReplyTo) {
		t.Errorf("Reply-To: %q", got)
	}
	if _, err := parsed.Header.Date(); err != nil {
		t.Error(err)
	}
	for name, want := range m.Headers {
		if got := parsed.Header.Get(name); got != want {
			t.Errorf("%s: %q", name, got)
		}
	}
	mediaType, params, err := mime.ParseMediaType(parsed.Header.Get("Content-Type"))
	if err != nil || mediaType != "multipart/alternative" {
		t.Fatalf("Content-Type: %s, %v", mediaType, err)
	}
	parts := multipart.NewReader(parsed.Body, params["boundary"])
	for _, want := range [][2]string{{"text/plain; charset=UTF-8", m.Text}, {"text/html; charset=UTF-8", m.Html}} {
		part, err := parts.NextRawPart()
		if err != nil {
			t.Fatal(err)
		}
		body, err := io.ReadAll(quotedprintable.NewReader(part))
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, want, [2]string{part.Header.Get("Content-Type"), strings.ReplaceAll(string(body), "\r\n", "\n")})
	}
	for line := range bytes.Lines(raw) {
		if len(line) > 200 || !bytes.HasSuffix(line, []byte("\r\n")) {
			t.Errorf("bad line %q", line)
		}
	}
}

func dropped(t *testing.T, m Message) (names []string, eml, html []byte) {
	t.Helper()
	dir := filepath.Join(t.TempDir(), "nested")
	ctx, _ := shared.WithManualClock(context.Background(), shared.MustInstant("2025-06-15T12:00:00.123Z"))
	if err := NewFileDrop(dir).Send(ctx, m); err != nil {
		t.Fatal(err)
	}
	files, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range files {
		names = append(names, f.Name())
		b, err := os.ReadFile(filepath.Join(dir, f.Name()))
		if err != nil {
			t.Fatal(err)
		}
		if strings.HasSuffix(f.Name(), ".eml") {
			eml = b
		} else {
			html = b
		}
	}
	return names, eml, html
}

func TestFileDropWritesHtmlAndMessage(t *testing.T) {
	names, eml, html := dropped(t, order)
	testkit.Equal(t, []string{
		"20250615-120000-123-order_ord-7_status_OnHold_1.eml", "20250615-120000-123-order_ord-7_status_OnHold_1.html",
	}, names)
	testkit.Equal(t, order.Html, string(html))
	checkMessage(t, eml, order)
}

func TestFileDropFallsBackToTheSubject(t *testing.T) {
	m := order
	m.Subject, m.Headers = "Order #42 Ready!", nil
	names, _, _ := dropped(t, m)
	testkit.Equal(t, []string{"20250615-120000-123-Order_42_Ready.eml", "20250615-120000-123-Order_42_Ready.html"}, names)
}

func TestFileDropReportsAnUnusableDirectory(t *testing.T) {
	file := filepath.Join(t.TempDir(), "file")
	if err := os.WriteFile(file, nil, 0o600); err != nil {
		t.Fatal(err)
	}
	err := NewFileDrop(file).Send(t.Context(), order)
	if e, ok := err.(Error); !ok || e.Permanent || !strings.HasPrefix(e.Message, "Cannot write mail to "+file) {
		t.Errorf("got %#v", err)
	}
}

func TestLineBreaksCannotInjectHeaders(t *testing.T) {
	m := order
	m.Subject = "Hi\r\nBcc: evil@example.com"
	m.From.Name = "Shop\r\nBcc: evil@example.com"
	m.Headers = map[string]string{"X-Note": "a\nBcc: evil@example.com"}
	_, eml, _ := dropped(t, m)
	if bytes.Contains(eml, []byte("\nBcc")) {
		t.Errorf("injected:\n%s", eml)
	}
}

type recorder struct{ to []string }

func (r *recorder) Send(_ context.Context, m Message) error {
	r.to = append(r.to, string(m.To.Email))
	return nil
}

func TestFilteredForwardsMatchingRecipientsOnly(t *testing.T) {
	r := &recorder{}
	client := Filtered(r, []string{" @Company.CZ ", "tester@gmail.com"})
	for _, to := range []string{"Alice@company.cz", "TESTER@GMAIL.COM", "jan@printshoppro.cz", "other@gmail.com"} {
		email, err := shared.NewEmailAddress(to)
		if err != nil {
			t.Fatal(err)
		}
		if err := client.Send(t.Context(), Message{To: Mailbox{Email: email}}); err != nil {
			t.Error(err)
		}
	}
	testkit.Equal(t, []string{"alice@company.cz", "tester@gmail.com"}, r.to)
}

func TestFilteredWithoutSuffixesIsTheClient(t *testing.T) {
	r := &recorder{}
	if Filtered(r, nil) != Client(r) || Filtered(r, slices.Repeat([]string{" "}, 2)) != Client(r) {
		t.Error("wrapped")
	}
}
