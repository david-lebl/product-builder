// Package server runs the application behind HTTP: configuration, the system routes, and the server's life cycle.
package server

import (
	"fmt"
	"slices"
	"strings"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/customers/ares"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/notifications/email"
	"mpbuilder/modules/notifications/templates"
	"mpbuilder/platform/blob"
	"mpbuilder/platform/config"
	"mpbuilder/platform/db"
	"mpbuilder/platform/mail"
	"mpbuilder/shared"
)

type HttpConfig struct {
	Host       string
	Port       int    // 0 binds a free port; the environment accepts 1 to 65535 only
	CorsOrigin string // "*" or exactly one origin
}

func readHttp(r *config.Reader) HttpConfig {
	c := HttpConfig{
		Host:       config.Default(r, "HOST", "0.0.0.0", config.String),
		Port:       readPort(r, "PORT", 8080),
		CorsOrigin: "*",
	}
	switch origins := r.Csv("CORS_ORIGINS"); len(origins) {
	case 0:
	case 1:
		c.CorsOrigin = origins[0]
	default:
		r.Fail("CORS_ORIGINS accepts `*` or a single origin, got: %s", strings.Join(origins, ", "))
	}
	return c
}

func readPort(r *config.Reader, key string, fallback int) int {
	port := config.Default(r, key, fallback, config.Int)
	r.Check(port >= 1 && port <= 65535, "Invalid %s '%d' (expected port 1..65535)", key, port)
	return port
}

// readDatabase requires DATABASE_URL when there is no default.
func readDatabase(r *config.Reader, defaultUrl string) db.Config {
	var c db.Config
	if defaultUrl == "" {
		c.Url = config.Required(r, "DATABASE_URL", "e.g. postgresql://localhost:5432/printcraft", config.String)
	} else {
		c.Url = config.Default(r, "DATABASE_URL", defaultUrl, config.String)
	}
	c.User = config.Default(r, "DATABASE_USER", "printcraft", config.String)
	c.Password = config.Default(r, "DATABASE_PASSWORD", "printcraft", config.String)
	c.MaxPoolSize = config.Default(r, "DATABASE_POOL_SIZE", 10, config.Int)
	r.Check(c.MaxPoolSize > 0, "Invalid DATABASE_POOL_SIZE '%d' (expected positive integer)", c.MaxPoolSize)
	return c
}

// BlobConfig selects the store of uploaded files: a directory, or a bucket when Gcs is set.
type BlobConfig struct {
	Dir string
	Gcs *blob.GcsConfig
}

func readBlobs(r *config.Reader) BlobConfig {
	switch r.OneOf("BLOB_STORAGE", "file", "file", "gcs") {
	case "file":
		return BlobConfig{Dir: config.Default(r, "BLOB_DIR", "./data/blobs", config.String)}
	case "gcs":
		c := &blob.GcsConfig{
			Bucket:          config.Required(r, "GCS_BUCKET", "required when BLOB_STORAGE=gcs", config.String),
			ProjectId:       config.Default(r, "GCS_PROJECT_ID", "", config.String),
			KeyPrefix:       config.Default(r, "GCS_KEY_PREFIX", "", config.String),
			CredentialsFile: config.Default(r, "GCS_CREDENTIALS_FILE", "", config.String),
			CredentialsJson: config.Default(r, "GCS_CREDENTIALS_JSON", "", config.String),
			Endpoint:        config.Default(r, "GCS_ENDPOINT", "", config.String),
		}
		r.Check(c.CredentialsFile == "" || c.CredentialsJson == "",
			"Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON")
		return BlobConfig{Gcs: c}
	}
	return BlobConfig{}
}

func (c BlobConfig) open() (shared.BlobStorage, error) {
	if c.Gcs != nil {
		return blob.NewGcs(*c.Gcs)
	}
	return blob.NewLocal(c.Dir), nil
}

// MailConfig says how customer e-mails leave the server. With neither Dir nor Smtp they are only logged.
type MailConfig struct {
	Dir      string // receives every mail as a file (development only)
	Smtp     *mail.SmtpConfig
	Envelope email.Envelope
	// AllowSuffixes restricts the recipients, for staging systems with a real mail server.
	AllowSuffixes []string
}

// readMail reads the delivery mode, one of modes ("log" is the default).
func readMail(r *config.Reader, modes ...string) MailConfig {
	var c MailConfig
	switch r.OneOf("MAIL", "log", modes...) {
	case "file":
		c.Dir = config.Default(r, "MAIL_DIR", "./data/mail", config.String)
	case "smtp":
		c.Smtp = shared.Ptr(readSmtp(r))
	}
	c.Envelope = email.Envelope{
		From: mail.Mailbox{
			Email: config.Default(r, "MAIL_FROM", email.DefaultEnvelope.From.Email, shared.NewEmailAddress),
			Name:  config.Default(r, "MAIL_FROM_NAME", email.DefaultEnvelope.From.Name, config.String),
		},
		ReplyTo: config.Default(r, "MAIL_REPLY_TO", "", shared.NewEmailAddress),
	}
	for _, suffix := range r.Csv("MAIL_ALLOW_SUFFIXES") {
		if suffix = strings.ToLower(suffix); !slices.Contains(c.AllowSuffixes, suffix) {
			c.AllowSuffixes = append(c.AllowSuffixes, suffix)
		}
	}
	return c
}

func readSmtp(r *config.Reader) mail.SmtpConfig {
	c := mail.SmtpConfig{Host: config.Required(r, "SMTP_HOST", "required when MAIL=smtp", config.String)}
	switch r.OneOf("SMTP_SECURITY", "starttls", "starttls", "tls", "smtps", "plain") {
	case "tls", "smtps":
		c.Security = mail.Tls
	case "plain":
		c.Security = mail.Plain
	}
	c.Port = readPort(r, "SMTP_PORT", c.Security.DefaultPort())
	c.Username = config.Default(r, "SMTP_USER", "", config.String)
	c.Password = config.Default(r, "SMTP_PASSWORD", "", config.String)
	return c
}

func (c MailConfig) sender() notifications.Sender {
	var client mail.Client
	switch {
	case c.Smtp != nil:
		client = mail.NewSmtp(*c.Smtp)
	case c.Dir != "":
		client = mail.NewFileDrop(c.Dir)
	default:
		return notifications.LoggingSender{}
	}
	return email.NewSender(mail.Filtered(client, c.AllowSuffixes), c.Envelope)
}

// Config is the configuration of one server. Its text form hides every secret.
type Config struct {
	Http     HttpConfig
	Database *db.Config // nil keeps everything in memory, with demo data
	Blobs    BlobConfig // of a server with a database
	Mail     MailConfig
	Branding templates.Branding

	DemoCompanies bool // answers company lookups offline instead of asking ARES
	DemoData      bool // seeds a database with demo data as well
}

// String follows the pointers, which %+v would print as addresses.
func (c Config) String() string {
	stores := "memory"
	if c.Database != nil {
		stores = fmt.Sprintf("%v, files in %q", c.Database, c.Blobs.Dir)
		if c.Blobs.Gcs != nil {
			stores = fmt.Sprintf("%v, files in %v", c.Database, c.Blobs.Gcs)
		}
	}
	delivery := "log"
	switch {
	case c.Mail.Smtp != nil:
		delivery = c.Mail.Smtp.String()
	case c.Mail.Dir != "":
		delivery = c.Mail.Dir
	}
	return fmt.Sprintf("http=%+v storage={%s} mail={%s from=%s only=%v} storefront=%q demoData=%t demoCompanies=%t",
		c.Http, stores, delivery, c.Mail.Envelope.From.Email, c.Mail.AllowSuffixes, c.Branding.StorefrontUrl,
		c.DemoData, c.DemoCompanies)
}

func (c Config) GoString() string { return c.String() }

const (
	localStorefront = "http://localhost:3000/"
	localDatabase   = "postgresql://localhost:5432/printcraft"
)

// ProdConfig requires a database. It offers no demo data, offline company registry or mail files.
func ProdConfig(r *config.Reader) (Config, error) {
	c := Config{
		Http:     readHttp(r),
		Database: shared.Ptr(readDatabase(r, "")),
		Blobs:    readBlobs(r),
		Mail:     readMail(r, "log", "smtp"),
		Branding: readBranding(r, ""),
	}
	return c, r.Err()
}

// MemoryConfig needs no environment variables at all.
func MemoryConfig(r *config.Reader) (Config, error) {
	c := Config{Http: readHttp(r)}
	readDevelopment(r, &c)
	return c, r.Err()
}

// DevPostgresConfig defaults to the database of docker-compose.yml.
func DevPostgresConfig(r *config.Reader) (Config, error) {
	c := Config{
		Http:     readHttp(r),
		Database: shared.Ptr(readDatabase(r, localDatabase)),
		Blobs:    readBlobs(r),
		DemoData: config.Default(r, "SEED_DEMO_DATA", true, config.Bool),
	}
	readDevelopment(r, &c)
	return c, r.Err()
}

func readDevelopment(r *config.Reader, c *Config) {
	c.DemoCompanies = r.OneOf("COMPANY_REGISTRY", "ares", "ares", "sample") == "sample"
	c.Mail = readMail(r, "log", "file", "smtp")
	c.Branding = readBranding(r, localStorefront)
}

func readBranding(r *config.Reader, storefront string) templates.Branding {
	return templates.Branding{
		ShopName:      templates.DefaultShopName,
		StorefrontUrl: config.Default(r, "STOREFRONT_URL", storefront, config.String),
	}
}

const (
	companyCacheTtl     = 6 * time.Hour
	companyCacheEntries = 1000
)

// registry is nil for the demo companies.
func (c Config) registry() customers.CompanyRegistry {
	if c.DemoCompanies {
		return nil
	}
	return customers.CachedRegistry(ares.New(), companyCacheTtl, companyCacheEntries)
}
