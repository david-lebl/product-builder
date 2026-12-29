package mail

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/smtp"
	"net/textproto"
	"os"
	"strconv"
	"strings"
	"time"
)

// SmtpSecurity is how the connection is protected.
type SmtpSecurity int

const (
	// StartTls upgrades a plain connection and refuses a server that cannot (port 587, the usual submission setup).
	StartTls SmtpSecurity = iota
	// Tls encrypts from the first byte (port 465).
	Tls
	// Plain does not encrypt; only for a local catcher such as Mailpit.
	Plain
)

func (s SmtpSecurity) DefaultPort() int { return [...]int{StartTls: 587, Tls: 465, Plain: 25}[s] }

func (s SmtpSecurity) String() string { return [...]string{"StartTls", "Tls", "Plain"}[s] }

type SmtpConfig struct {
	Host     string
	Port     int // 0 means the security mode's default port
	Security SmtpSecurity
	Username string // empty: no authentication
	Password string
	Timeout  time.Duration // of the connect and of every read and write; 0 means 20 s
	// Tls overrides the TLS settings (tests).
	Tls *tls.Config
}

func (c SmtpConfig) String() string {
	user, password := "-", "-"
	if c.Username != "" {
		user = c.Username
	}
	if c.Password != "" {
		password = "***"
	}
	return fmt.Sprintf("SmtpConfig(%s, %s, user=%s, password=%s)", c.address(), c.Security, user, password)
}

func (c SmtpConfig) GoString() string { return c.String() }

func (c SmtpConfig) address() string {
	port := c.Port
	if port == 0 {
		port = c.Security.DefaultPort()
	}
	return net.JoinHostPort(c.Host, strconv.Itoa(port))
}

func (c SmtpConfig) tls() *tls.Config {
	t := &tls.Config{}
	if c.Tls != nil {
		t = c.Tls.Clone()
	}
	t.ServerName = c.Host
	return t
}

// Smtp sends each message over its own connection. A 5xx reply to the sender, the recipient or the message is a
// permanent [Error]; everything else (connection, 4xx, authentication) may be retried.
type Smtp struct{ config SmtpConfig }

func NewSmtp(config SmtpConfig) *Smtp {
	if config.Timeout == 0 {
		config.Timeout = 20 * time.Second
	}
	return &Smtp{config}
}

func (s *Smtp) Send(ctx context.Context, m Message) error {
	_, domain, _ := strings.Cut(string(m.From.Email), "@")
	message, err := render(m, "Date", date(ctx), "Message-ID", "<"+rand.Text()+"@"+domain+">")
	if err != nil {
		return Error{Message: "SMTP: " + reason(err)}
	}
	c, err := s.connect(ctx)
	if err != nil {
		return err
	}
	defer c.Close()
	if err := deliver(c, string(m.From.Email), string(m.To.Email), message); err != nil {
		reply, ok := errors.AsType[*textproto.Error](err)
		return Error{Message: "SMTP: " + reason(err), Permanent: ok && reply.Code >= 500}
	}
	_ = c.Quit() // the message is already accepted
	return nil
}

// reason is the server's own reply ("550 5.1.1 no such user"), else the error's text.
func reason(err error) string {
	if reply, ok := errors.AsType[*textproto.Error](err); ok {
		return fmt.Sprintf("%d %s", reply.Code, reply.Msg)
	}
	return err.Error()
}

func deliver(c *smtp.Client, from, to string, message []byte) error {
	if err := c.Mail(from); err != nil {
		return err
	}
	if err := c.Rcpt(to); err != nil {
		return err
	}
	w, err := c.Data()
	if err != nil {
		return err
	}
	if _, err := w.Write(message); err != nil {
		return err
	}
	return w.Close()
}

// connect opens an encrypted and authenticated session, as configured.
func (s *Smtp) connect(ctx context.Context) (*smtp.Client, error) {
	dialer := net.Dialer{Timeout: s.config.Timeout}
	raw, err := dialer.DialContext(ctx, "tcp", s.config.address())
	if err != nil {
		return nil, Error{Message: "SMTP: " + reason(err)}
	}
	var conn net.Conn = &timedConn{raw, s.config.Timeout, ctx}
	if s.config.Security == Tls {
		conn = tls.Client(conn, s.config.tls())
	}
	c, err := smtp.NewClient(conn, s.config.Host)
	if err != nil {
		raw.Close()
		return nil, Error{Message: "SMTP: " + reason(err)}
	}
	if err := s.prepare(c); err != nil {
		c.Close()
		return nil, err
	}
	return c, nil
}

func (s *Smtp) prepare(c *smtp.Client) error {
	if name, err := os.Hostname(); err == nil && name != "" {
		if err := c.Hello(name); err != nil {
			return Error{Message: "SMTP: " + reason(err)}
		}
	}
	if s.config.Security == StartTls {
		if ok, _ := c.Extension("STARTTLS"); !ok {
			return Error{Message: "SMTP: STARTTLS is required but host does not support STARTTLS"}
		}
		if err := c.StartTLS(s.config.tls()); err != nil {
			return Error{Message: "SMTP: " + reason(err)}
		}
	}
	if s.config.Username == "" {
		return nil
	}
	if ok, _ := c.Extension("AUTH"); !ok {
		return nil
	}
	if err := c.Auth(credentials{s.config.Username, s.config.Password}); err != nil {
		return Error{Message: "SMTP authentication failed: " + reason(err)}
	}
	return nil
}

// credentials implements PLAIN and, for servers without it, LOGIN. Unlike smtp.PlainAuth it accepts an unencrypted
// connection: only the Plain security mode has one.
type credentials struct{ username, password string }

func (a credentials) Start(server *smtp.ServerInfo) (string, []byte, error) {
	for _, mechanism := range server.Auth {
		if strings.EqualFold(mechanism, "PLAIN") {
			return "PLAIN", []byte("\x00" + a.username + "\x00" + a.password), nil
		}
	}
	return "LOGIN", nil, nil
}

func (a credentials) Next(challenge []byte, more bool) ([]byte, error) {
	if !more {
		return nil, nil
	}
	switch strings.ToLower(strings.TrimRight(string(challenge), ": ")) {
	case "username", "user name":
		return []byte(a.username), nil
	case "password":
		return []byte(a.password), nil
	}
	return nil, fmt.Errorf("unexpected server challenge %q", challenge)
}

// timedConn gives every read and write its own deadline and fails them once ctx is done.
type timedConn struct {
	net.Conn
	timeout time.Duration
	ctx     context.Context
}

func (c *timedConn) Read(p []byte) (int, error) {
	stop, err := c.arm()
	if err != nil {
		return 0, err
	}
	defer stop()
	return c.Conn.Read(p)
}

func (c *timedConn) Write(p []byte) (int, error) {
	stop, err := c.arm()
	if err != nil {
		return 0, err
	}
	defer stop()
	return c.Conn.Write(p)
}

func (c *timedConn) arm() (func() bool, error) {
	if err := c.Conn.SetDeadline(time.Now().Add(c.timeout)); err != nil {
		return nil, err
	}
	return context.AfterFunc(c.ctx, func() { c.Conn.SetDeadline(time.Unix(1, 0)) }), c.ctx.Err()
}
