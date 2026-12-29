package blob

import (
	"bytes"
	"cmp"
	"context"
	"encoding/json/v2"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"mpbuilder/shared"
)

// GcsConfig selects a bucket and the credentials for it: CredentialsFile or CredentialsJson (a service-account key, or
// gcloud user credentials); with neither, none at all for a custom Endpoint (an emulator such as fake-gcs-server), and
// Application Default Credentials otherwise.
type GcsConfig struct {
	Bucket          string
	ProjectId       string // informational: object requests do not need it
	KeyPrefix       string // objects live under <prefix>/
	CredentialsFile string
	CredentialsJson string
	Endpoint        string // e.g. http://localhost:4443
}

func (c GcsConfig) String() string {
	or := func(s string) string { return cmp.Or(s, "-") }
	secret := "-"
	if c.CredentialsJson != "" {
		secret = "***"
	}
	return fmt.Sprintf("GcsBlobConfig(bucket=%s, projectId=%s, prefix=%s, credentialsFile=%s, credentialsJson=%s, endpoint=%s)",
		c.Bucket, or(c.ProjectId), or(c.KeyPrefix), or(c.CredentialsFile), secret, or(c.Endpoint))
}

func (c GcsConfig) GoString() string { return c.String() }

func (c GcsConfig) credentials() (tokenFetcher, error) {
	switch {
	case c.CredentialsFile != "" && c.CredentialsJson != "":
		return nil, errors.New("Specify at most one of credentialsFile or credentialsJson")
	case c.CredentialsFile != "":
		return credentialsFromFile(c.CredentialsFile)
	case c.CredentialsJson != "":
		return parseCredentials([]byte(c.CredentialsJson))
	case c.Endpoint != "":
		return nil, nil
	}
	return defaultCredentials()
}

// Gcs keeps objects in a Google Cloud Storage bucket, through its JSON API.
//
//   - Put streams into a resumable upload session and finalises it only once the body has ended. An abandoned session
//     never becomes an object.
//   - Copy and Move are server-side rewrites; Move then deletes the source.
type Gcs struct {
	http      *http.Client
	tokens    *tokenSource // nil: anonymous
	endpoint  string
	bucket    string
	prefix    string // "" or ends with "/"
	chunkSize int64
}

// Resumable uploads are sent in requests of this size (a multiple of 256 KiB), buffered in memory.
const uploadChunkSize = 8 << 20

func NewGcs(c GcsConfig) (*Gcs, error) {
	fetch, err := c.credentials()
	if err != nil {
		return nil, err
	}
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.DisableCompression = true // objects are served exactly as stored
	client := &http.Client{
		Transport:     transport,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }, // 308 is upload progress
	}
	g := &Gcs{
		http:      client,
		endpoint:  strings.TrimRight(cmp.Or(c.Endpoint, "https://storage.googleapis.com"), "/"),
		bucket:    c.Bucket,
		chunkSize: uploadChunkSize,
	}
	if prefix := strings.Trim(strings.TrimSpace(c.KeyPrefix), "/"); prefix != "" {
		g.prefix = prefix + "/"
	}
	if fetch != nil {
		g.tokens = newTokenSource(client, fetch)
	}
	return g, nil
}

// gcsObject is the part of the API's object resource this adapter reads.
type gcsObject struct {
	ContentType string `json:"contentType"`
	Size        int64  `json:"size,string"`
}

func (o gcsObject) info(key shared.BlobKey) shared.BlobInfo {
	contentType, err := shared.NewMediaType(o.ContentType)
	if err != nil { // written by another tool
		contentType = shared.MediaOctetStream
	}
	return shared.BlobInfo{Key: key, ContentType: contentType, Size: shared.ByteSize(o.Size)}
}

func (g *Gcs) objectUrl(key shared.BlobKey) string {
	return g.endpoint + "/storage/v1" + g.objectPath(key)
}

func (g *Gcs) objectPath(key shared.BlobKey) string {
	return "/b/" + url.PathEscape(g.bucket) + "/o/" + url.PathEscape(g.prefix+string(key))
}

// gcsError is a non-success answer; Code is 0 when there was none.
type gcsError struct {
	Code    int
	Message string
}

func (e gcsError) Error() string { return fmt.Sprintf("GCS (%d): %s", e.Code, e.Message) }

// do sends a request and returns the response if its status is in accept, with the caller closing the body.
func (g *Gcs) do(ctx context.Context, method, target string, header http.Header, body []byte, accept ...int) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, method, target, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	for name, values := range header {
		req.Header[name] = values
	}
	if g.tokens != nil {
		token, err := g.tokens.get(ctx)
		if err != nil {
			return nil, fmt.Errorf("GCS (401): %w", err)
		}
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := g.http.Do(req)
	if err != nil {
		return nil, fmt.Errorf("GCS (0): %w", err)
	}
	for _, status := range accept {
		if resp.StatusCode == status {
			return resp, nil
		}
	}
	defer resp.Body.Close()
	return nil, gcsError{resp.StatusCode, failureText(resp)}
}

// failureText is the API's error.message, else the body, else the status text.
func failureText(resp *http.Response) string {
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096)) // a truncated text is still the best explanation
	var parsed struct {
		Error struct {
			Message string `json:"message"`
		} `json:"error"`
	}
	if json.Unmarshal(raw, &parsed) == nil && parsed.Error.Message != "" {
		return parsed.Error.Message
	}
	return cmp.Or(strings.TrimSpace(string(raw)), http.StatusText(resp.StatusCode))
}

// call is do for a JSON answer.
func (g *Gcs) call(ctx context.Context, method, target string, body []byte, out any) error {
	resp, err := g.do(ctx, method, target, jsonHeader, body, http.StatusOK)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if err := json.UnmarshalRead(resp.Body, out); err != nil {
		return fmt.Errorf("GCS (200): %w", err)
	}
	return nil
}

var jsonHeader = http.Header{"Content-Type": {"application/json"}}

func notFound(err error) bool {
	e, ok := errors.AsType[gcsError](err)
	return ok && e.Code == http.StatusNotFound
}

func (g *Gcs) Stat(ctx context.Context, key shared.BlobKey) (*shared.BlobInfo, error) {
	var object gcsObject
	err := g.call(ctx, http.MethodGet, g.objectUrl(key), nil, &object)
	if notFound(err) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return shared.Ptr(object.info(key)), nil
}

func (g *Gcs) Open(ctx context.Context, key shared.BlobKey) (*shared.BlobContent, error) {
	resp, err := g.do(ctx, http.MethodGet, g.objectUrl(key)+"?alt=media", nil, nil, http.StatusOK)
	if notFound(err) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if resp.ContentLength < 0 {
		resp.Body.Close()
		return nil, gcsError{resp.StatusCode, "object '" + string(key) + "' was sent without its length"}
	}
	object := gcsObject{resp.Header.Get("Content-Type"), resp.ContentLength}
	return &shared.BlobContent{Info: object.info(key), Body: resp.Body}, nil
}

func (g *Gcs) Delete(ctx context.Context, key shared.BlobKey) error {
	resp, err := g.do(ctx, http.MethodDelete, g.objectUrl(key), nil, nil, http.StatusOK, http.StatusNoContent, http.StatusNotFound)
	if err != nil {
		return err
	}
	return resp.Body.Close()
}

func (g *Gcs) Copy(ctx context.Context, from, to shared.BlobKey) (shared.BlobInfo, error) {
	return g.rewrite(ctx, from, to, map[string]string{})
}

func (g *Gcs) Move(ctx context.Context, from, to shared.BlobKey, contentType shared.MediaType) (shared.BlobInfo, error) {
	info, err := g.rewrite(ctx, from, to, map[string]string{"contentType": string(contentType)})
	if err == nil && from != to {
		err = g.Delete(ctx, from)
	}
	return info, err
}

// rewrite copies on the server; metadata overrides the source's. A large object takes several calls.
func (g *Gcs) rewrite(ctx context.Context, from, to shared.BlobKey, metadata map[string]string) (shared.BlobInfo, error) {
	body, err := json.Marshal(metadata)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	target := g.objectUrl(from) + "/rewriteTo" + g.objectPath(to)
	query := ""
	for {
		var progress struct {
			Done         bool      `json:"done"`
			RewriteToken string    `json:"rewriteToken"`
			Resource     gcsObject `json:"resource"`
		}
		err := g.call(ctx, http.MethodPost, target+query, body, &progress)
		if notFound(err) {
			return shared.BlobInfo{}, shared.BlobNotFound{Key: from}
		}
		if err != nil {
			return shared.BlobInfo{}, err
		}
		if progress.Done {
			return progress.Resource.info(to), nil
		}
		query = "?rewriteToken=" + url.QueryEscape(progress.RewriteToken)
	}
}

func (g *Gcs) Put(ctx context.Context, key shared.BlobKey, contentType shared.MediaType, body io.Reader) (shared.BlobInfo, error) {
	session, err := g.startUpload(ctx, key, contentType)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	committed := false
	defer func() { // also when body panics
		if !committed {
			g.cancelUpload(ctx, session)
		}
	}()
	var chunk bytes.Buffer
	for offset := int64(0); ; offset += int64(chunk.Len()) {
		chunk.Reset()
		_, err := io.CopyN(&chunk, body, g.chunkSize)
		last := err == io.EOF
		if err != nil && !last {
			return shared.BlobInfo{}, err
		}
		if err := g.sendChunk(ctx, session, offset, chunk.Bytes(), last); err != nil {
			return shared.BlobInfo{}, err
		}
		if last {
			committed = true
			size := shared.ByteSize(offset + int64(chunk.Len()))
			return shared.BlobInfo{Key: key, ContentType: contentType, Size: size}, nil
		}
	}
}

func (g *Gcs) startUpload(ctx context.Context, key shared.BlobKey, contentType shared.MediaType) (session string, err error) {
	name := g.prefix + string(key)
	target := g.endpoint + "/upload/storage/v1/b/" + url.PathEscape(g.bucket) + "/o?uploadType=resumable&name=" + url.QueryEscape(name)
	body, err := json.Marshal(map[string]string{"name": name, "contentType": string(contentType)})
	if err != nil {
		return "", err
	}
	header := http.Header{"Content-Type": {"application/json"}, "X-Upload-Content-Type": {string(contentType)}}
	resp, err := g.do(ctx, http.MethodPost, target, header, body, http.StatusOK, http.StatusCreated)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if session = resp.Header.Get("Location"); session == "" {
		return "", gcsError{resp.StatusCode, "no resumable session URI"}
	}
	return session, nil
}

func (g *Gcs) sendChunk(ctx context.Context, session string, offset int64, chunk []byte, last bool) error {
	end := offset + int64(len(chunk))
	total, accept := "*", http.StatusPermanentRedirect
	if last {
		total, accept = strconv.FormatInt(end, 10), http.StatusOK
	}
	span := "*"
	if len(chunk) > 0 {
		span = fmt.Sprintf("%d-%d", offset, end-1)
	}
	header := http.Header{"Content-Range": {"bytes " + span + "/" + total}}
	resp, err := g.do(ctx, http.MethodPut, session, header, chunk, accept, http.StatusCreated)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if last {
		return nil
	}
	if want := fmt.Sprintf("bytes=0-%d", end-1); resp.Header.Get("Range") != want {
		return gcsError{resp.StatusCode, fmt.Sprintf("the upload stored %q, want %q", resp.Header.Get("Range"), want)}
	}
	return nil
}

// cancelUpload tells GCS to forget the session. It would expire by itself, so a failure does not matter.
func (g *Gcs) cancelUpload(ctx context.Context, session string) {
	ctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
	defer cancel()
	const clientClosedRequest = 499 // the documented answer
	if resp, err := g.do(ctx, http.MethodDelete, session, nil, nil, http.StatusNoContent, clientClosedRequest); err == nil {
		resp.Body.Close()
	}
}
