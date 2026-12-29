package blob

import (
	"bytes"
	"context"
	"errors"
	"io"
	"strings"
	"testing"
	"testing/iotest"

	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// store under test, with every object, sidecar, temporary file and open upload it holds.
type store struct {
	shared.BlobStorage
	leftovers func() []string
}

func TestContract(t *testing.T) {
	for name, fresh := range map[string]func(*testing.T) store{
		"memory": func(*testing.T) store { return store{shared.NewMemoryBlobs(), func() []string { return nil }} },
		"local":  localStore,
		"gcs":    func(t *testing.T) store { s, _ := gcsStore(t); return s },
	} {
		t.Run(name, func(t *testing.T) { contract(t, fresh) })
	}
}

// pdf returns deterministic bytes that shared.Ingest recognises as PDF.
func pdf(size int) []byte {
	b := make([]byte, size)
	for i := range b {
		b[i] = byte(i*31 + 7)
	}
	copy(b, "%PDF-1.7\n")
	return b
}

func contract(t *testing.T, fresh func(*testing.T) store) {
	put := func(t *testing.T, s store, key shared.BlobKey, mediaType shared.MediaType, data []byte) shared.BlobInfo {
		t.Helper()
		info, err := s.Put(t.Context(), key, mediaType, iotest.HalfReader(bytes.NewReader(data)))
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, shared.BlobInfo{Key: key, ContentType: mediaType, Size: shared.ByteSize(len(data))}, info)
		return info
	}
	// holds checks what is stored under key; nil data means nothing.
	holds := func(t *testing.T, s store, key shared.BlobKey, mediaType shared.MediaType, data []byte) {
		t.Helper()
		stat, err := s.Stat(t.Context(), key)
		if err != nil {
			t.Fatal(err)
		}
		content, err := s.Open(t.Context(), key)
		if err != nil {
			t.Fatal(err)
		}
		if data == nil {
			if stat != nil || content != nil {
				t.Errorf("%s exists: %v, %v", key, stat, content)
			}
			return
		}
		if stat == nil || content == nil {
			t.Fatalf("%s is missing", key)
		}
		defer content.Body.Close()
		want := shared.BlobInfo{Key: key, ContentType: mediaType, Size: shared.ByteSize(len(data))}
		testkit.Equal(t, want, *stat)
		testkit.Equal(t, want, content.Info)
		if got, err := io.ReadAll(content.Body); err != nil || !bytes.Equal(got, data) {
			t.Errorf("%s: read %d bytes, %v", key, len(got), err)
		}
	}

	t.Run("round trip", func(t *testing.T) {
		s := fresh(t)
		for _, size := range []int{0, 1, 4096, 8192, 200_000} { // 4096 is the fake GCS chunk size
			data := pdf(size)
			put(t, s, "orders/ord-1/art.pdf", shared.MediaPdf, data)
			holds(t, s, "orders/ord-1/art.pdf", shared.MediaPdf, data)
			holds(t, s, "orders/ord-1/art.pdf", shared.MediaPdf, data)
		}
	})

	t.Run("put replaces", func(t *testing.T) {
		s := fresh(t)
		put(t, s, "a/b", shared.MediaPdf, pdf(5_000))
		put(t, s, "a/b", shared.MediaOctetStream, []byte{1, 2, 3})
		holds(t, s, "a/b", shared.MediaOctetStream, []byte{1, 2, 3})
		holds(t, s, "a/missing", "", nil)
		holds(t, s, "a/b/below-an-object", "", nil)
	})

	t.Run("a failing body leaves nothing behind", func(t *testing.T) {
		s := fresh(t)
		rejection := shared.BlobRejected{Reason: wireOf(shared.ContentTooLarge{Max: shared.KiB})}
		failing := func() io.Reader {
			return io.MultiReader(bytes.NewReader(pdf(150_000)), iotest.ErrReader(rejection))
		}
		put(t, s, "keep/x", shared.MediaPdf, pdf(2_000))
		before := s.leftovers()
		for _, key := range []shared.BlobKey{"new/y", "keep/x"} {
			_, err := s.Put(t.Context(), key, shared.MediaOctetStream, failing())
			if reason, ok := shared.AsRejection(err); !ok || reason.CaseName() != "TooLarge" {
				t.Errorf("%s: %v", key, err)
			}
		}
		holds(t, s, "new/y", "", nil)
		holds(t, s, "keep/x", shared.MediaPdf, pdf(2_000))
		testkit.Equal(t, before, s.leftovers())
	})

	t.Run("a panicking body leaves nothing behind", func(t *testing.T) {
		s := fresh(t)
		func() {
			defer func() {
				if p := recover(); p != "boom" {
					t.Errorf("recovered %v", p)
				}
			}()
			body := io.MultiReader(bytes.NewReader(pdf(100_000)), readerFunc(func([]byte) (int, error) { panic("boom") }))
			_, _ = s.Put(t.Context(), "p/z", shared.MediaPdf, body)
		}()
		holds(t, s, "p/z", "", nil)
		testkit.Equal(t, []string(nil), s.leftovers())
	})

	t.Run("a cancelled put leaves nothing behind", func(t *testing.T) {
		s := fresh(t)
		ctx, cancel := context.WithCancel(t.Context())
		data := bytes.NewReader(pdf(100_000))
		body := readerFunc(func(p []byte) (int, error) {
			n, err := data.Read(p)
			if err == io.EOF {
				cancel()
			}
			return n, err
		})
		if _, err := s.Put(ctx, "i/u", shared.MediaPdf, body); !errors.Is(err, context.Canceled) {
			t.Errorf("got %v", err)
		}
		holds(t, s, "i/u", "", nil)
		testkit.Equal(t, []string(nil), s.leftovers())
	})

	t.Run("copy keeps the type, move changes it", func(t *testing.T) {
		s := fresh(t)
		data := pdf(70_000)
		size := shared.ByteSize(len(data))
		put(t, s, "staging/u1", shared.MediaOctetStream, data)
		copied, err := s.Copy(t.Context(), "staging/u1", "copies/u1")
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, shared.BlobInfo{Key: "copies/u1", ContentType: shared.MediaOctetStream, Size: size}, copied)
		moved, err := s.Move(t.Context(), "staging/u1", "final/u1.pdf", shared.MediaPdf)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, shared.BlobInfo{Key: "final/u1.pdf", ContentType: shared.MediaPdf, Size: size}, moved)
		holds(t, s, "staging/u1", "", nil)
		holds(t, s, "copies/u1", shared.MediaOctetStream, data)
		holds(t, s, "final/u1.pdf", shared.MediaPdf, data)

		if _, err := s.Move(t.Context(), "copies/u1", "copies/u1", shared.MediaPdf); err != nil {
			t.Fatal(err)
		}
		holds(t, s, "copies/u1", shared.MediaPdf, data)
	})

	t.Run("missing sources and idempotent delete", func(t *testing.T) {
		s := fresh(t)
		_, copyErr := s.Copy(t.Context(), "nope", "x")
		_, moveErr := s.Move(t.Context(), "nope", "x", shared.MediaPdf)
		for _, err := range []error{copyErr, moveErr} {
			if err != error(shared.BlobNotFound{Key: "nope"}) {
				t.Errorf("got %v", err)
			}
		}
		put(t, s, "d/1", shared.MediaPdf, pdf(1_000))
		for _, key := range []shared.BlobKey{"d/1", "d/1", "never/existed"} {
			if err := s.Delete(t.Context(), key); err != nil {
				t.Error(err)
			}
		}
		testkit.Equal(t, []string(nil), s.leftovers())
	})

	t.Run("ingest commits only verified bytes", func(t *testing.T) {
		s := fresh(t)
		rules := shared.ContentRules{AllowedFormats: []shared.FileFormat{shared.FormatPdf}, MaxSize: 64 * shared.KiB}
		ingest := func(key shared.BlobKey, data []byte) (shared.VerifiedContent, error) {
			_, verified, err := shared.Ingest(bytes.NewReader(data), rules, func(r io.Reader) (shared.BlobInfo, error) {
				return s.Put(t.Context(), key, shared.MediaPdf, r)
			})
			return verified, err
		}
		good := pdf(40_000)
		verified, err := ingest("in/ok", good)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, shared.VerifiedContent{Format: shared.FormatPdf, Size: 40_000, Sha256: shared.Sha256Of(good)}, verified)
		before := s.leftovers()
		if _, err := ingest("in/big", pdf(200_000)); err == nil || !strings.Contains(err.Error(), "64.kib") {
			t.Errorf("got %v", err)
		}
		holds(t, s, "in/big", "", nil)
		testkit.Equal(t, before, s.leftovers())
	})
}

type readerFunc func([]byte) (int, error)

func (f readerFunc) Read(p []byte) (int, error) { return f(p) }
