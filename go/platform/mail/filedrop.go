package mail

import (
	"context"
	"fmt"
	"log/slog"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

// FileDrop writes every mail into a directory instead of sending it: <time>-<id>.html to open in a browser and
// <time>-<id>.eml, the complete message for a mail client. The id is the X-Notification-Id header, else the subject.
type FileDrop struct{ dir string }

func NewFileDrop(dir string) FileDrop { return FileDrop{dir} }

func (d FileDrop) Send(ctx context.Context, m Message) error {
	html, err := d.write(ctx, m)
	if err != nil {
		return Error{Message: fmt.Sprintf("Cannot write mail to %s: %v", d.dir, err)}
	}
	slog.WarnContext(ctx, "[DEV E-MAIL]", "to", m.To.Email, "subject", m.Subject, "file", html)
	return nil
}

func (d FileDrop) write(ctx context.Context, m Message) (fileUrl string, err error) {
	id := fileId(m)
	message, err := render(m, "Date", date(ctx), "Message-ID", "<"+id+"@mpbuilder>")
	if err != nil {
		return "", err
	}
	dir, err := filepath.Abs(d.dir)
	if err != nil {
		return "", err
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return "", err
	}
	stamp := strings.Replace(now(ctx).Format("20060102-150405.000"), ".", "-", 1)
	base := filepath.Join(dir, stamp+"-"+id)
	if err := os.WriteFile(base+".html", []byte(m.Html), 0o644); err != nil {
		return "", err
	}
	if err := os.WriteFile(base+".eml", message, 0o644); err != nil {
		return "", err
	}
	return (&url.URL{Scheme: "file", Path: base + ".html"}).String(), nil
}

var unsafeInFileName = regexp.MustCompile(`[^A-Za-z0-9._-]+`)

func fileId(m Message) string {
	raw := strings.TrimSpace(m.Headers["X-Notification-Id"])
	if raw == "" {
		raw = m.Subject
	}
	id := unsafeInFileName.ReplaceAllString(raw, "_")
	id = strings.TrimSuffix(strings.TrimPrefix(id, "_"), "_")
	if id == "" {
		return "mail"
	}
	return id
}
