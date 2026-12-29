package mail

import (
	"bufio"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"errors"
	"fmt"
	"net"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// fakeSmtp serves one connection.
type fakeSmtp struct {
	greeting, rcpt, auth string   // replies
	extensions           []string // announced by EHLO
	cert                 *tls.Certificate
	implicitTls          bool

	listener net.Listener
	done     chan struct{}
	commands []string
	data     string
}

func (f *fakeSmtp) start(t *testing.T) *fakeSmtp {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	f.listener, f.done = l, make(chan struct{})
	go func() {
		defer close(f.done)
		conn, err := l.Accept()
		if err != nil {
			return
		}
		if f.implicitTls {
			conn = tls.Server(conn, &tls.Config{Certificates: []tls.Certificate{*f.cert}})
		}
		f.serve(conn)
	}()
	t.Cleanup(func() { l.Close(); <-f.done })
	return f
}

func (f *fakeSmtp) serve(conn net.Conn) {
	defer func() { conn.Close() }()
	in := bufio.NewReader(conn)
	reply := func(s string) { fmt.Fprint(conn, s+"\r\n") }
	or := func(s, fallback string) string {
		if s == "" {
			return fallback
		}
		return s
	}
	line := func() (string, bool) {
		s, err := in.ReadString('\n')
		return strings.TrimRight(s, "\r\n"), err == nil
	}
	reply(or(f.greeting, "220 fake.smtp ESMTP"))
	for {
		command, ok := line()
		if !ok {
			return
		}
		f.commands = append(f.commands, command)
		switch verb, rest, _ := strings.Cut(command, " "); strings.ToUpper(verb) {
		case "EHLO":
			reply("250-fake.smtp")
			for _, e := range f.extensions {
				reply("250-" + e)
			}
			reply("250 HELP")
		case "STARTTLS":
			reply("220 go")
			conn = tls.Server(conn, &tls.Config{Certificates: []tls.Certificate{*f.cert}})
			in = bufio.NewReader(conn)
		case "AUTH":
			if rest == "LOGIN" {
				for _, prompt := range []string{"Username:", "Password:"} {
					reply("334 " + base64.StdEncoding.EncodeToString([]byte(prompt)))
					answer, _ := line()
					plain, _ := base64.StdEncoding.DecodeString(answer)
					f.commands = append(f.commands, prompt+string(plain))
				}
			}
			reply(or(f.auth, "235 ok"))
		case "RCPT":
			reply(or(f.rcpt, "250 OK"))
		case "DATA":
			reply("354 go ahead")
			for l, ok := line(); ok && l != "."; l, ok = line() {
				f.data += l + "\r\n"
			}
			reply("250 queued")
		case "QUIT":
			reply("221 bye")
			return
		default:
			reply("250 OK")
		}
	}
}

func (f *fakeSmtp) config() SmtpConfig {
	return SmtpConfig{Host: "127.0.0.1", Port: f.listener.Addr().(*net.TCPAddr).Port, Security: Plain, Timeout: 5 * time.Second}
}

// wait blocks until the connection has ended, after which commands and data may be read.
func (f *fakeSmtp) wait() { <-f.done }

func (f *fakeSmtp) received(prefix string) bool {
	for _, c := range f.commands {
		if strings.HasPrefix(c, prefix) {
			return true
		}
	}
	return false
}

func TestSmtpDeliversOneMessage(t *testing.T) {
	f := (&fakeSmtp{}).start(t)
	if err := NewSmtp(f.config()).Send(t.Context(), order); err != nil {
		t.Fatal(err)
	}
	f.wait()
	if !f.received("MAIL FROM:<orders@shop.test>") || !f.received("RCPT TO:<jana@example.cz>") || !f.received("QUIT") {
		t.Errorf("commands %q", f.commands)
	}
	checkMessage(t, []byte(f.data), order)
}

func TestSmtpClassifiesFailures(t *testing.T) {
	closed, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	unreachable := &fakeSmtp{listener: closed}
	closed.Close()
	for name, c := range map[string]struct {
		server    *fakeSmtp
		user      string
		permanent bool
		message   string
	}{
		"5xx recipient":  {(&fakeSmtp{rcpt: "550 5.1.1 no such user"}).start(t), "", true, "SMTP: 550 5.1.1 no such user"},
		"4xx recipient":  {(&fakeSmtp{rcpt: "451 4.3.0 try again later"}).start(t), "", false, "SMTP: 451 4.3.0 try again later"},
		"refused server": {(&fakeSmtp{greeting: "554 go away"}).start(t), "", false, "SMTP: 554 go away"},
		"authentication": {(&fakeSmtp{extensions: []string{"AUTH PLAIN"}, auth: "535 5.7.8 bad credentials"}).start(t), "u", false,
			"SMTP authentication failed: 535 5.7.8 bad credentials"},
		"unreachable": {unreachable, "", false, "SMTP: dial tcp"},
	} {
		config := c.server.config()
		config.Username = c.user
		err := NewSmtp(config).Send(t.Context(), order)
		e, ok := errors.AsType[Error](err)
		if !ok || e.Permanent != c.permanent || !strings.HasPrefix(e.Message, c.message) {
			t.Errorf("%s: %#v", name, err)
		}
	}
}

func TestSmtpAuthenticates(t *testing.T) {
	for extension, want := range map[string]string{
		"AUTH LOGIN PLAIN": "AUTH PLAIN " + base64.StdEncoding.EncodeToString([]byte("\x00user\x00secret")),
		"AUTH LOGIN":       "Password:secret",
		"8BITMIME":         "MAIL FROM", // the server offers no authentication: send without
	} {
		f := (&fakeSmtp{extensions: []string{extension}}).start(t)
		config := f.config()
		config.Username, config.Password = "user", "secret"
		if err := NewSmtp(config).Send(t.Context(), order); err != nil {
			t.Error(err)
		}
		f.wait()
		if !f.received(want) {
			t.Errorf("%s: %q", extension, f.commands)
		}
	}
}

func TestSmtpEncryption(t *testing.T) {
	web := httptest.NewUnstartedServer(nil)
	web.StartTLS()
	defer web.Close()
	cert := web.TLS.Certificates[0]
	trusted := x509.NewCertPool()
	trusted.AddCert(web.Certificate())

	for name, c := range map[string]struct {
		server   fakeSmtp
		security SmtpSecurity
		roots    *x509.CertPool
		want     string // error prefix
	}{
		"starttls":             {fakeSmtp{extensions: []string{"STARTTLS"}}, StartTls, trusted, ""},
		"implicit":             {fakeSmtp{implicitTls: true}, Tls, trusted, ""},
		"starttls is required": {fakeSmtp{}, StartTls, trusted, "SMTP: STARTTLS is required"},
		"unknown authority":    {fakeSmtp{implicitTls: true}, Tls, nil, "SMTP: tls: "},
	} {
		f := c.server
		f.cert = &cert
		f.start(t)
		config := f.config()
		config.Security, config.Tls = c.security, &tls.Config{RootCAs: c.roots}
		err := NewSmtp(config).Send(t.Context(), order)
		if c.want == "" && err != nil || c.want != "" && (err == nil || !strings.HasPrefix(err.Error(), c.want)) {
			t.Errorf("%s: %v", name, err)
		}
	}
}

func TestSmtpStopsWhenCancelled(t *testing.T) {
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	ctx, cancel := context.WithCancel(t.Context())
	go func() {
		conn, err := l.Accept()
		if err == nil {
			defer conn.Close()
			cancel() // the client waits for a greeting that never comes
			<-t.Context().Done()
		}
	}()
	f := fakeSmtp{listener: l}
	config := f.config()
	config.Timeout = time.Hour
	if err := NewSmtp(config).Send(ctx, order); err == nil {
		t.Error("sent")
	}
}

func TestSmtpConfigHidesThePassword(t *testing.T) {
	c := SmtpConfig{Host: "relay", Username: "u", Password: "secret"}
	want := "SmtpConfig(relay:587, StartTls, user=u, password=***)"
	if got := fmt.Sprintf("%v", c); got != want {
		t.Error(got)
	}
	if got := fmt.Sprintf("%#v", c); got != want {
		t.Error(got)
	}
}
