package blob

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"testing/iotest"
	"time"

	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// failOnce makes the n-th request that matches (from 1) fail by how.
func (f *fakeGcs) failOnce(method string, n int, how func(http.ResponseWriter, *http.Request, http.Handler)) {
	f.intercept = func(w http.ResponseWriter, r *http.Request, next http.Handler) {
		if r.Method == method {
			n--
		}
		if r.Method == method && n == 0 {
			how(w, r, next)
			return
		}
		next.ServeHTTP(w, r)
	}
}

func unavailable(w http.ResponseWriter, _ *http.Request, _ http.Handler) { w.WriteHeader(503) }

func reset(http.ResponseWriter, *http.Request, http.Handler) { panic(http.ErrAbortHandler) }

// lostAnswer handles the request and then fails.
func lostAnswer(w http.ResponseWriter, r *http.Request, next http.Handler) {
	next.ServeHTTP(httptest.NewRecorder(), r)
	w.WriteHeader(503)
}

func TestGcsRetriesRequests(t *testing.T) {
	for name, how := range map[string]func(http.ResponseWriter, *http.Request, http.Handler){
		"503":         unavailable,
		"429":         func(w http.ResponseWriter, _ *http.Request, _ http.Handler) { w.WriteHeader(429) },
		"reset":       reset,
		"lost answer": lostAnswer,
		"cut answer": func(w http.ResponseWriter, _ *http.Request, _ http.Handler) {
			w.Header().Set("Content-Length", "100")
			_, _ = io.WriteString(w, `{"size":`)
		},
	} {
		t.Run(name, func(t *testing.T) {
			s, f := gcsStore(t)
			if _, err := s.Put(t.Context(), "a", shared.MediaPdf, strings.NewReader("x")); err != nil {
				t.Fatal(err)
			}
			f.failOnce("GET", 1, how)
			info, err := s.Stat(t.Context(), "a")
			if err != nil {
				t.Fatal(err)
			}
			testkit.Equal(t, &shared.BlobInfo{Key: "a", ContentType: shared.MediaPdf, Size: 1}, info)
			f.failOnce("POST", 2, how) // the second half of the rewrite
			if _, err := s.Move(t.Context(), "a", "b", shared.MediaPdf); err != nil {
				t.Fatal(err)
			}
			testkit.Equal(t, []string{"env/dev/b"}, s.leftovers())
		})
	}
}

func TestGcsResumesUploads(t *testing.T) {
	const last = 3 // of the requests with the 10 000 bytes, in chunks of 4096
	partial := func(w http.ResponseWriter, r *http.Request, next http.Handler) { next.ServeHTTP(w, r) }
	for name, c := range map[string]struct {
		at     int
		keep   int
		how    func(http.ResponseWriter, *http.Request, http.Handler)
		ranges []string
	}{
		"nothing stored": {2, 0, unavailable, []string{
			"bytes 0-4095/*", "bytes */*", "bytes 4096-8191/*", "bytes 8192-9999/10000"}},
		"connection reset": {2, 0, reset, []string{
			"bytes 0-4095/*", "bytes */*", "bytes 4096-8191/*", "bytes 8192-9999/10000"}},
		"stored, answer lost": {2, 0, lostAnswer, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes */*", "bytes 8192-9999/10000"}},
		"first chunk not stored": {1, 0, unavailable, []string{
			"bytes */*", "bytes 0-4095/*", "bytes 4096-8191/*", "bytes 8192-9999/10000"}},
		"partly stored": {2, 1000, partial, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes 5096-8191/*", "bytes 8192-9999/10000"}},
		"partly stored, answer lost": {2, 1000, lostAnswer, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes */*", "bytes 5096-8191/*", "bytes 8192-9999/10000"}},
		"last chunk not stored": {last, 0, unavailable, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes */10000", "bytes 8192-9999/10000"}},
		"last chunk partly stored": {last, 1000, partial, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes 8192-9999/10000", "bytes 9192-9999/10000"}},
		"committed, answer lost": {last, 0, lostAnswer, []string{
			"bytes 0-4095/*", "bytes 4096-8191/*", "bytes 8192-9999/10000", "bytes */10000"}},
	} {
		t.Run(name, func(t *testing.T) {
			s, f := gcsStore(t)
			f.failOnce("PUT", c.at, func(w http.ResponseWriter, r *http.Request, next http.Handler) {
				f.keep = c.keep
				c.how(w, r, next)
			})
			data := pdf(10_000)
			info, err := s.Put(t.Context(), "a", shared.MediaPdf, strings.NewReader(string(data)))
			if err != nil {
				t.Fatal(err)
			}
			testkit.Equal(t, shared.ByteSize(10_000), info.Size)
			testkit.Equal(t, string(data), string(f.objects["env/dev/a"].data))
			testkit.Equal(t, c.ranges, f.ranges)
		})
	}
}

func TestGcsRetriesNeverCommitARejectedBody(t *testing.T) {
	s, f := gcsStore(t)
	f.failOnce("PUT", 2, lostAnswer)
	rejected := errors.New("rejected")
	body := io.MultiReader(strings.NewReader(string(pdf(8192))), iotest.ErrReader(rejected))
	if _, err := s.Put(t.Context(), "a", shared.MediaPdf, body); !errors.Is(err, rejected) {
		t.Errorf("got %v", err)
	}
	testkit.Equal(t, []string{"bytes 0-4095/*", "bytes 4096-8191/*", "bytes */*"}, f.ranges)
	testkit.Equal(t, []string(nil), s.leftovers())
}

func TestGcsGivesUp(t *testing.T) {
	s, f := gcsStore(t)
	var delays []time.Duration
	s.BlobStorage.(*Gcs).retries.sleep = func(_ context.Context, d time.Duration) error {
		delays = append(delays, d)
		return nil
	}
	status, requests := 503, 0
	f.intercept = func(w http.ResponseWriter, r *http.Request, next http.Handler) {
		if r.Method == "POST" || r.Method == "DELETE" {
			next.ServeHTTP(w, r)
			return
		}
		requests++
		f.refuse(w, status, "Backend Error")
	}
	stat := func() error { _, err := s.Stat(t.Context(), "a"); return err }
	put := func() error {
		_, err := s.Put(t.Context(), "a", shared.MediaPdf, strings.NewReader("x"))
		return err
	}
	for _, call := range []func() error{stat, put} {
		requests, delays = 0, nil
		if err := call(); err == nil || err.Error() != "GCS (503): Backend Error" {
			t.Errorf("got %v", err)
		}
		testkit.Equal(t, maxAttempts, requests)
		testkit.Equal(t, maxAttempts-1, len(delays))
		for i, d := range delays {
			if longest := firstDelay << i; d < longest/2 || d > longest {
				t.Errorf("delay %d is %v", i, d)
			}
		}
	}
	testkit.Equal(t, []string(nil), s.leftovers())

	status = 403 // is not going to change
	for _, call := range []func() error{stat, put} {
		requests = 0
		if err := call(); err == nil || err.Error() != "GCS (403): Backend Error" {
			t.Errorf("got %v", err)
		}
		testkit.Equal(t, 1, requests)
	}
}

func TestGcsRetryRespectsCancellation(t *testing.T) {
	s, f := gcsStore(t)
	s.BlobStorage.(*Gcs).retries.sleep = sleep
	ctx, cancel := context.WithCancel(t.Context())
	f.intercept = func(w http.ResponseWriter, r *http.Request, next http.Handler) {
		if r.Method == "PUT" {
			w.WriteHeader(503)
			w.(http.Flusher).Flush()
			cancel()
			return
		}
		next.ServeHTTP(w, r)
	}
	if _, err := s.Put(ctx, "a", shared.MediaPdf, strings.NewReader("x")); !errors.Is(err, context.Canceled) {
		t.Errorf("got %v", err)
	}
	testkit.Equal(t, []string(nil), s.leftovers())
	if err := sleep(ctx, time.Hour); err != context.Canceled {
		t.Errorf("got %v", err)
	}
}

func TestGcsRetriesTokenFetches(t *testing.T) {
	status, requests, failures := 0, 0, 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		requests++
		if requests <= failures {
			w.WriteHeader(status)
			return
		}
		_, _ = io.WriteString(w, `{"access_token":"t"}`)
	}))
	defer server.Close()
	for _, c := range []struct {
		status, failures, requests int
		ok                         bool
	}{{503, 2, 3, true}, {503, 100, maxAttempts, false}, {400, 100, 1, false}} {
		status, failures, requests = c.status, c.failures, 0
		noWait := &retries{func(context.Context, time.Duration) error { return nil }}
		tokens := newTokenSource(http.DefaultClient, metadataServer{strings.TrimPrefix(server.URL, "http://")}, noWait)
		if token, err := tokens.get(t.Context()); (err == nil) != c.ok || (token == "t") != c.ok {
			t.Errorf("%+v: %q, %v", c, token, err)
		}
		testkit.Equal(t, c.requests, requests)
	}
}
