package blob

import (
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func wireOf(reason shared.ContentRejectionCase) shared.ContentRejection { return wire.Of(reason) }

func filesUnder(t *testing.T, root string) (files []string) {
	t.Helper()
	err := filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		if err == nil && !d.IsDir() {
			relative, _ := filepath.Rel(root, path)
			files = append(files, filepath.ToSlash(relative))
		}
		return err
	})
	if err != nil {
		t.Fatal(err)
	}
	return files
}

func localStore(t *testing.T) store {
	root := t.TempDir()
	return store{NewLocal(root), func() []string { return filesUnder(t, root) }}
}

func TestLocalLayout(t *testing.T) {
	root := t.TempDir()
	if _, err := NewLocal(root).Put(t.Context(), "a/b.pdf", shared.MediaPdf, strings.NewReader("x")); err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, []string{"a/b.pdf", "a/b.pdf.meta"}, filesUnder(t, root))
	meta, err := os.ReadFile(filepath.Join(root, "a/b.pdf.meta"))
	if err != nil || string(meta) != "application/pdf" {
		t.Errorf("%q, %v", meta, err)
	}
}

func TestLocalRefusesKeysOutsideTheRoot(t *testing.T) {
	root := t.TempDir()
	s := NewLocal(filepath.Join(root, "store"))
	_, put := s.Put(t.Context(), "../escape", shared.MediaOctetStream, strings.NewReader("x"))
	_, stat := s.Stat(t.Context(), "a/../../b")
	_, from := s.Copy(t.Context(), "../x", "y")
	_, to := s.Move(t.Context(), "y", "../x", shared.MediaPdf)
	for want, err := range map[error]error{
		shared.InvalidBlobKey{Raw: "../escape"}: put, shared.InvalidBlobKey{Raw: "a/../../b"}: stat, shared.InvalidBlobKey{Raw: "../x"}: from,
	} {
		if err != want {
			t.Errorf("got %v, want %v", err, want)
		}
	}
	if to == nil {
		t.Error("moved")
	}
	testkit.Equal(t, []string(nil), filesUnder(t, root))
}

func TestLocalMetadata(t *testing.T) {
	root := t.TempDir()
	for name, content := range map[string]string{"plain": "x", "corrupt": "x", "corrupt.meta": "?"} {
		if err := os.WriteFile(filepath.Join(root, name), []byte(content), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	s := NewLocal(root)
	info, err := s.Stat(t.Context(), "plain")
	if err != nil || info.ContentType != shared.MediaOctetStream {
		t.Errorf("%v, %v", info, err)
	}
	if _, err := s.Stat(t.Context(), "corrupt"); err == nil || err.Error() != "Corrupt metadata for 'corrupt': Invalid media type: '?'" {
		t.Error(err)
	}
}
