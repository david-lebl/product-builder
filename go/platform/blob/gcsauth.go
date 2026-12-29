package blob

import (
	"cmp"
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json/v2"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	"mpbuilder/shared"
)

const (
	storageScope    = "https://www.googleapis.com/auth/devstorage.full_control"
	defaultTokenUri = "https://oauth2.googleapis.com/token"
)

// tokenFetcher builds the request that yields an OAuth 2 access token.
type tokenFetcher interface {
	request(ctx context.Context) (*http.Request, error)
}

type serviceAccount struct {
	email, keyId, tokenUri string
	key                    *rsa.PrivateKey
}

// gcloudUser is what `gcloud auth application-default login` stores.
type gcloudUser struct{ clientId, clientSecret, refreshToken, tokenUri string }

// metadataServer is the token endpoint on GCE, Cloud Run and GKE (Workload Identity).
type metadataServer struct{ host string }

func credentialsFromFile(path string) (tokenFetcher, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	return parseCredentials(raw)
}

func parseCredentials(raw []byte) (tokenFetcher, error) {
	var c struct {
		Type         string `json:"type"`
		ClientEmail  string `json:"client_email"`
		PrivateKey   string `json:"private_key"`
		PrivateKeyId string `json:"private_key_id"`
		TokenUri     string `json:"token_uri"`
		ClientId     string `json:"client_id"`
		ClientSecret string `json:"client_secret"`
		RefreshToken string `json:"refresh_token"`
	}
	if err := json.Unmarshal(raw, &c); err != nil {
		return nil, errors.New("Invalid credentials JSON") // the cause could quote the secret
	}
	tokenUri := cmp.Or(c.TokenUri, defaultTokenUri)
	switch c.Type {
	case "service_account":
		if c.ClientEmail == "" || c.PrivateKey == "" {
			return nil, errors.New("Service account credentials need client_email and private_key")
		}
		key, err := parsePrivateKey(c.PrivateKey)
		if err != nil {
			return nil, fmt.Errorf("Invalid service account private key: %w", err)
		}
		return serviceAccount{c.ClientEmail, c.PrivateKeyId, tokenUri, key}, nil
	case "authorized_user":
		if c.ClientId == "" || c.ClientSecret == "" || c.RefreshToken == "" {
			return nil, errors.New("User credentials need client_id, client_secret and refresh_token")
		}
		return gcloudUser{c.ClientId, c.ClientSecret, c.RefreshToken, tokenUri}, nil
	}
	return nil, fmt.Errorf("Unsupported credentials type: '%s'", c.Type)
}

func parsePrivateKey(text string) (*rsa.PrivateKey, error) {
	block, _ := pem.Decode([]byte(text))
	if block == nil {
		return nil, errors.New("not a PEM block")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, err
	}
	key, ok := parsed.(*rsa.PrivateKey)
	if !ok {
		return nil, fmt.Errorf("want an RSA key, got %T", parsed)
	}
	return key, nil
}

// defaultCredentials resolves Application Default Credentials in Google's order.
func defaultCredentials() (tokenFetcher, error) {
	if path := os.Getenv("GOOGLE_APPLICATION_CREDENTIALS"); path != "" {
		return credentialsFromFile(path)
	}
	config := os.Getenv("CLOUDSDK_CONFIG")
	if config == "" {
		if home, err := os.UserHomeDir(); err == nil {
			config = filepath.Join(home, ".config", "gcloud")
		}
	}
	c, err := credentialsFromFile(filepath.Join(config, "application_default_credentials.json"))
	if errors.Is(err, os.ErrNotExist) {
		return metadataServer{cmp.Or(os.Getenv("GCE_METADATA_HOST"), "metadata.google.internal")}, nil
	}
	return c, err
}

func (a serviceAccount) request(ctx context.Context) (*http.Request, error) {
	assertion, err := a.assertion(shared.Now(ctx).Time())
	if err != nil {
		return nil, err
	}
	return postForm(ctx, a.tokenUri, url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"}, "assertion": {assertion},
	})
}

// assertion is a signed JWT claiming the account for the storage scope, valid for an hour.
func (a serviceAccount) assertion(now time.Time) (string, error) {
	header := map[string]string{"alg": "RS256", "typ": "JWT"}
	if a.keyId != "" {
		header["kid"] = a.keyId
	}
	claims := map[string]any{
		"iss": a.email, "scope": storageScope, "aud": a.tokenUri, "iat": now.Unix(), "exp": now.Add(time.Hour).Unix(),
	}
	var parts []string
	for _, part := range []any{header, claims} {
		raw, err := json.Marshal(part)
		if err != nil {
			return "", err
		}
		parts = append(parts, base64.RawURLEncoding.EncodeToString(raw))
	}
	signed := strings.Join(parts, ".")
	digest := sha256.Sum256([]byte(signed))
	signature, err := rsa.SignPKCS1v15(rand.Reader, a.key, crypto.SHA256, digest[:])
	if err != nil {
		return "", err
	}
	return signed + "." + base64.RawURLEncoding.EncodeToString(signature), nil
}

func (u gcloudUser) request(ctx context.Context) (*http.Request, error) {
	return postForm(ctx, u.tokenUri, url.Values{
		"grant_type": {"refresh_token"}, "client_id": {u.clientId}, "client_secret": {u.clientSecret}, "refresh_token": {u.refreshToken},
	})
}

func (m metadataServer) request(ctx context.Context) (*http.Request, error) {
	target := "http://" + m.host + "/computeMetadata/v1/instance/service-accounts/default/token?scopes=" + url.QueryEscape(storageScope)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Metadata-Flavor", "Google")
	return req, nil
}

func postForm(ctx context.Context, target string, form url.Values) (*http.Request, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, target, strings.NewReader(form.Encode()))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	return req, nil
}

// tokenSource caches the access token until shortly before it expires.
type tokenSource struct {
	http    *http.Client
	fetcher tokenFetcher
	retries *retries
	turn    chan struct{} // held while reading or fetching; a mutex that respects ctx
	token   string
	expires shared.Instant
}

func newTokenSource(client *http.Client, fetcher tokenFetcher, retries *retries) *tokenSource {
	return &tokenSource{http: client, fetcher: fetcher, retries: retries, turn: make(chan struct{}, 1)}
}

func (s *tokenSource) get(ctx context.Context) (string, error) {
	select {
	case s.turn <- struct{}{}:
	case <-ctx.Done():
		return "", ctx.Err()
	}
	defer func() { <-s.turn }()
	now := shared.Now(ctx)
	if s.token != "" && now.Plus(time.Minute).Before(s.expires) {
		return s.token, nil
	}
	if err := s.retries.do(ctx, func() (bool, error) { return s.fetch(ctx, now) }); err != nil {
		return "", err
	}
	return s.token, nil
}

// fetch is one attempt to replace the token; again tells whether another one may succeed.
func (s *tokenSource) fetch(ctx context.Context, now shared.Instant) (again bool, _ error) {
	req, err := s.fetcher.request(ctx)
	if err != nil {
		return false, err
	}
	resp, err := s.http.Do(req)
	if err != nil {
		return ctx.Err() == nil, fmt.Errorf("Failed to obtain an access token: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return transient(resp.StatusCode), fmt.Errorf("Failed to obtain an access token: HTTP %d: %s", resp.StatusCode, failureText(resp))
	}
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		return ctx.Err() == nil, fmt.Errorf("Failed to obtain an access token: %w", err)
	}
	var answer struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int64  `json:"expires_in"`
	}
	if err := json.Unmarshal(raw, &answer); err != nil || answer.AccessToken == "" {
		return false, errors.New("Invalid token response")
	}
	s.token, s.expires = answer.AccessToken, now.Plus(time.Duration(cmp.Or(answer.ExpiresIn, 3600))*time.Second)
	return false, nil
}
