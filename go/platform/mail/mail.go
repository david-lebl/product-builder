// Package mail sends e-mail: over SMTP, or into a directory during development.
package mail

import (
	"bytes"
	"context"
	"log/slog"
	"maps"
	"mime"
	"mime/multipart"
	"mime/quotedprintable"
	"net/mail"
	"net/textproto"
	"slices"
	"strings"
	"time"

	"mpbuilder/shared"
)

type Mailbox struct {
	Email shared.EmailAddress
	Name  string // optional
}

// Message is one e-mail with a plain-text and an HTML alternative.
type Message struct {
	From, To Mailbox
	ReplyTo  shared.EmailAddress // optional
	Subject  string
	Text     string
	Html     string
	Headers  map[string]string // additional headers
}

// Error is why a mail could not be handed over. Do not retry a permanent one (an SMTP 5xx reply to the message).
type Error struct {
	Message   string
	Permanent bool
}

func (e Error) Error() string { return e.Message }

// Client hands mail to a transport; it fails with an [Error].
type Client interface {
	Send(ctx context.Context, m Message) error
}

// render writes the RFC 5322 message. extra headers come after the address headers.
func render(m Message, extra ...string) ([]byte, error) {
	var out bytes.Buffer
	header := func(name, value string) { out.WriteString(name + ": " + value + "\r\n") }
	header("From", address(m.From))
	header("To", address(m.To))
	if m.ReplyTo != "" {
		header("Reply-To", string(m.ReplyTo))
	}
	header("Subject", encodeText(m.Subject))
	for i := 0; i+1 < len(extra); i += 2 {
		header(extra[i], extra[i+1])
	}
	for _, name := range slices.Sorted(maps.Keys(m.Headers)) {
		header(textproto.TrimString(name), encodeText(m.Headers[name]))
	}
	body := multipart.NewWriter(&out)
	header("MIME-Version", "1.0")
	header("Content-Type", mime.FormatMediaType("multipart/alternative", map[string]string{"boundary": body.Boundary()}))
	out.WriteString("\r\n")
	for _, alternative := range []struct{ mediaType, text string }{{"text/plain", m.Text}, {"text/html", m.Html}} {
		part, err := body.CreatePart(textproto.MIMEHeader{
			"Content-Type":              {alternative.mediaType + "; charset=UTF-8"},
			"Content-Transfer-Encoding": {"quoted-printable"},
		})
		if err != nil {
			return nil, err
		}
		text := quotedprintable.NewWriter(part)
		if _, err := text.Write([]byte(alternative.text)); err != nil {
			return nil, err
		}
		if err := text.Close(); err != nil {
			return nil, err
		}
	}
	err := body.Close()
	return out.Bytes(), err
}

func address(m Mailbox) string {
	if m.Name == "" {
		return string(m.Email)
	}
	return (&mail.Address{Name: m.Name, Address: string(m.Email)}).String()
}

// encodeText encodes anything but printable ASCII as RFC 2047 words, one per line. Line breaks are encoded too, so a
// value cannot inject headers.
func encodeText(s string) string {
	return strings.ReplaceAll(mime.BEncoding.Encode("UTF-8", s), "?= =?", "?=\r\n =?")
}

func now(ctx context.Context) time.Time { return shared.Now(ctx).Time() }

func date(ctx context.Context) string { return now(ctx).Format(time.RFC1123Z) }

// Filtered forwards only mail whose recipient ends with one of suffixes ("@company.cz", "tester@gmail.com"; case is
// ignored). It logs and drops the rest, so a staging system can use a real server without mailing real customers.
// Without suffixes it is client itself.
func Filtered(client Client, suffixes []string) Client {
	var normalized []string
	for _, s := range suffixes {
		if s = strings.ToLower(strings.TrimSpace(s)); s != "" && !slices.Contains(normalized, s) {
			normalized = append(normalized, s)
		}
	}
	if len(normalized) == 0 {
		return client
	}
	return filtered{client, normalized}
}

type filtered struct {
	client   Client
	suffixes []string
}

func (f filtered) Send(ctx context.Context, m Message) error {
	to := strings.ToLower(string(m.To.Email))
	if slices.ContainsFunc(f.suffixes, func(s string) bool { return strings.HasSuffix(to, s) }) {
		return f.client.Send(ctx, m)
	}
	slog.InfoContext(ctx, "mail suppressed by the recipient allowlist", "to", to, "subject", m.Subject, "allowed", f.suffixes)
	return nil
}
