package server

import (
	"fmt"
	"strings"
	"testing"

	"mpbuilder/modules/notifications/email"
	"mpbuilder/modules/notifications/templates"
	"mpbuilder/platform/blob"
	"mpbuilder/platform/config"
	"mpbuilder/platform/db"
	"mpbuilder/platform/mail"
	"mpbuilder/testkit"
)

type env = map[string]string

const someDatabase = "postgresql://postgres:5432/printcraft"

func TestDefaults(t *testing.T) {
	local := Config{
		Http:     HttpConfig{Host: "0.0.0.0", Port: 8080, CorsOrigin: "*"},
		Mail:     MailConfig{Envelope: email.DefaultEnvelope},
		Branding: templates.Branding{ShopName: templates.DefaultShopName, StorefrontUrl: "http://localhost:3000/"},
	}
	memory, err := MemoryConfig(config.New(nil))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, local, memory)

	postgres, err := DevPostgresConfig(config.New(nil))
	if err != nil {
		t.Fatal(err)
	}
	local.Database = &db.Config{Url: "postgresql://localhost:5432/printcraft", User: "printcraft", Password: "printcraft", MaxPoolSize: 10}
	local.Blobs.Dir = "./data/blobs"
	local.DemoData = true
	testkit.Equal(t, local, postgres)

	prod, err := ProdConfig(config.New(env{"DATABASE_URL": someDatabase}))
	if err != nil {
		t.Fatal(err)
	}
	local.Database.Url = someDatabase
	local.DemoData = false
	local.Branding.StorefrontUrl = ""
	testkit.Equal(t, local, prod)
}

func TestStagingEnvironment(t *testing.T) {
	c, err := ProdConfig(config.New(env{
		"HOST": "127.0.0.1", "PORT": "9090", "CORS_ORIGINS": " https://shop.example.com ",
		"DATABASE_URL": someDatabase, "DATABASE_USER": "app", "DATABASE_PASSWORD": "db-super-secret", "DATABASE_POOL_SIZE": "16",
		"BLOB_DIR": "/data/blobs",
		"MAIL":     "smtp", "SMTP_HOST": "smtp.example.com", "SMTP_USER": "mailer", "SMTP_PASSWORD": "smtp-super-secret",
		"MAIL_FROM": "orders@staging.example.com", "MAIL_FROM_NAME": "PrintCraft Staging", "MAIL_REPLY_TO": "",
		"MAIL_ALLOW_SUFFIXES": " @Company.CZ, tester@gmail.com , , @company.cz ",
		"STOREFRONT_URL":      "   ",
	}))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, Config{
		Http:     HttpConfig{Host: "127.0.0.1", Port: 9090, CorsOrigin: "https://shop.example.com"},
		Database: &db.Config{Url: someDatabase, User: "app", Password: "db-super-secret", MaxPoolSize: 16},
		Blobs:    BlobConfig{Dir: "/data/blobs"},
		Mail: MailConfig{
			Smtp:          &mail.SmtpConfig{Host: "smtp.example.com", Port: 587, Username: "mailer", Password: "smtp-super-secret"},
			Envelope:      email.Envelope{From: mail.Mailbox{Email: "orders@staging.example.com", Name: "PrintCraft Staging"}},
			AllowSuffixes: []string{"@company.cz", "tester@gmail.com"},
		},
		Branding: templates.Branding{ShopName: templates.DefaultShopName},
	}, c)
	for _, shown := range []string{fmt.Sprintf("%+v", c), fmt.Sprintf("%v", c), fmt.Sprintf("%#v", c), c.String()} {
		if strings.Contains(shown, "super-secret") {
			t.Errorf("a secret is shown: %s", shown)
		}
	}
	if !strings.Contains(c.String(), "smtp.example.com") {
		t.Errorf("the mail server is not shown: %s", c)
	}
}

func TestDevelopmentChoices(t *testing.T) {
	c, err := MemoryConfig(config.New(env{"COMPANY_REGISTRY": "sample", "MAIL": "file", "MAIL_DIR": "/tmp/mail"}))
	if err != nil || !c.DemoCompanies || c.Mail.Dir != "/tmp/mail" {
		t.Errorf("got %+v, %v", c, err)
	}
	c, err = DevPostgresConfig(config.New(env{"SEED_DEMO_DATA": "false"}))
	if err != nil || c.DemoData {
		t.Errorf("got %+v, %v", c, err)
	}
}

func TestSmtpPortFollowsTheSecurity(t *testing.T) {
	for _, c := range []struct {
		security, port string
		want           mail.SmtpConfig
	}{
		{"", "", mail.SmtpConfig{Host: "h", Port: 587, Security: mail.StartTls}},
		{"smtps", "", mail.SmtpConfig{Host: "h", Port: 465, Security: mail.Tls}},
		{"TLS", "", mail.SmtpConfig{Host: "h", Port: 465, Security: mail.Tls}},
		{"plain", "1025", mail.SmtpConfig{Host: "h", Port: 1025, Security: mail.Plain}},
	} {
		r := config.New(env{"SMTP_HOST": "h", "SMTP_SECURITY": c.security, "SMTP_PORT": c.port})
		testkit.Equal(t, c.want, readSmtp(r))
		if err := r.Err(); err != nil {
			t.Error(err)
		}
	}
}

func TestGcs(t *testing.T) {
	c, err := ProdConfig(config.New(env{
		"DATABASE_URL": someDatabase, "BLOB_STORAGE": "gcs", "GCS_BUCKET": "printcraft-blobs", "GCS_KEY_PREFIX": "prod",
		"GCS_CREDENTIALS_JSON": `{"private_key":"super-secret"}`, "GCS_ENDPOINT": "http://localhost:4443",
	}))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, BlobConfig{Gcs: &blob.GcsConfig{
		Bucket: "printcraft-blobs", KeyPrefix: "prod", Endpoint: "http://localhost:4443",
		CredentialsJson: `{"private_key":"super-secret"}`,
	}}, c.Blobs)
	if strings.Contains(c.String(), "super-secret") {
		t.Errorf("a secret is shown: %s", c)
	}
}

func TestInvalidConfigurationsAreExplained(t *testing.T) {
	prod, postgres := ProdConfig, DevPostgresConfig
	for _, c := range []struct {
		read func(*config.Reader) (Config, error)
		env  env
		want string
	}{
		{prod, env{}, "DATABASE_URL is not set (e.g. postgresql://localhost:5432/printcraft)"},
		{postgres, env{"DATABASE_POOL_SIZE": "0"}, "Invalid DATABASE_POOL_SIZE '0' (expected positive integer)"},
		{postgres, env{"MAIL": "smtp", "SMTP_PORT": "70000", "SMTP_SECURITY": "ssl2"},
			"SMTP_HOST is not set (required when MAIL=smtp); " +
				"Unknown SMTP_SECURITY 'ssl2' (expected one of: starttls, tls, smtps, plain); " +
				"Invalid SMTP_PORT '70000' (expected port 1..65535)"},
		{postgres, env{"BLOB_STORAGE": "gcs"}, "GCS_BUCKET is not set (required when BLOB_STORAGE=gcs)"},
		{postgres, env{"BLOB_STORAGE": "s3"}, "Unknown BLOB_STORAGE 's3' (expected one of: file, gcs)"},
		{postgres, env{"BLOB_STORAGE": "gcs", "GCS_BUCKET": "b", "GCS_CREDENTIALS_FILE": "/sa.json", "GCS_CREDENTIALS_JSON": "{}"},
			"Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON"},
		{prod, env{"DATABASE_URL": someDatabase, "MAIL": "file"}, "Unknown MAIL 'file' (expected one of: log, smtp)"},
		{postgres, env{"CORS_ORIGINS": "https://a.test,https://b.test"},
			"CORS_ORIGINS accepts `*` or a single origin, got: https://a.test, https://b.test"},
		{postgres, env{"PORT": "not-a-port"}, "Invalid PORT 'not-a-port'"},
		{postgres, env{"PORT": "0"}, "Invalid PORT '0' (expected port 1..65535)"},
		{postgres, env{"SEED_DEMO_DATA": "nope"}, "Invalid SEED_DEMO_DATA 'nope'"},
		{postgres, env{"COMPANY_REGISTRY": "magic"}, "Unknown COMPANY_REGISTRY 'magic' (expected one of: ares, sample)"},
		{prod, env{"PORT": "x", "MAIL": "smtp", "MAIL_FROM": "nope"},
			"Invalid PORT 'x'; DATABASE_URL is not set (e.g. postgresql://localhost:5432/printcraft); " +
				"SMTP_HOST is not set (required when MAIL=smtp); Invalid MAIL_FROM 'nope'"},
	} {
		_, err := c.read(config.New(c.env))
		if err == nil || err.Error() != c.want {
			t.Errorf("%v:\n got %v\nwant %s", c.env, err, c.want)
		}
	}
}
