// Package blob implements shared.BlobStorage on the local file system and on Google Cloud Storage.
package blob

import (
	"context"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"syscall"

	"mpbuilder/shared"
)

// Local keeps each object in <root>/<key> and its content type in <root>/<key>.meta.
//
// Writes go to a temporary dot-file beside the target and are committed by an atomic rename. No key segment starts
// with a dot, so a temporary file cannot be addressed.
type Local struct{ root string }

func NewLocal(root string) Local { return Local{root} }

const metaSuffix = ".meta"

// path fails for a key that was not validated and could leave the root.
func (s Local) path(key shared.BlobKey) (string, error) {
	if _, err := shared.NewBlobKey(string(key)); err != nil {
		return "", err
	}
	return filepath.Join(s.root, filepath.FromSlash(string(key))), nil
}

// replace writes a file atomically: it appears only when write succeeds.
func replace(path string, write func(io.Writer) error) (err error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(path), ".upload-*.tmp")
	if err != nil {
		return err
	}
	committed := false
	defer func() { // also when write panics
		if !committed {
			tmp.Close()
			os.Remove(tmp.Name())
		}
	}()
	if err := write(tmp); err != nil {
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmp.Name(), path); err != nil {
		return err
	}
	committed = true
	return nil
}

func writeMeta(path string, contentType shared.MediaType) error {
	return replace(path+metaSuffix, func(w io.Writer) error {
		_, err := io.WriteString(w, string(contentType))
		return err
	})
}

func (s Local) Put(ctx context.Context, key shared.BlobKey, contentType shared.MediaType, body io.Reader) (shared.BlobInfo, error) {
	path, err := s.path(key)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	return write(ctx, path, key, contentType, body)
}

func write(ctx context.Context, path string, key shared.BlobKey, contentType shared.MediaType, body io.Reader) (shared.BlobInfo, error) {
	info := shared.BlobInfo{Key: key, ContentType: contentType}
	err := replace(path, func(w io.Writer) error {
		n, err := io.Copy(w, body)
		if err != nil {
			return err
		}
		if err := ctx.Err(); err != nil {
			return err
		}
		info.Size = shared.ByteSize(n)
		// The type is in place before the bytes become visible, and stays as it was when the body fails.
		return writeMeta(path, contentType)
	})
	if err != nil {
		return shared.BlobInfo{}, err
	}
	return info, nil
}

func missing(err error) bool {
	return errors.Is(err, fs.ErrNotExist) || errors.Is(err, syscall.ENOTDIR) // a parent of the key is an object
}

func (s Local) Open(_ context.Context, key shared.BlobKey) (*shared.BlobContent, error) {
	path, err := s.path(key)
	if err != nil {
		return nil, err
	}
	f, err := os.Open(path)
	if missing(err) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	info, err := describe(f, key)
	if info == nil || err != nil {
		f.Close()
		return nil, err
	}
	return &shared.BlobContent{Info: *info, Body: f}, nil
}

// describe returns nil for a directory.
func describe(f *os.File, key shared.BlobKey) (*shared.BlobInfo, error) {
	stat, err := f.Stat()
	if err != nil || !stat.Mode().IsRegular() {
		return nil, err
	}
	info := &shared.BlobInfo{Key: key, ContentType: shared.MediaOctetStream, Size: shared.ByteSize(stat.Size())}
	raw, err := os.ReadFile(f.Name() + metaSuffix)
	if missing(err) {
		return info, nil
	}
	if err != nil {
		return nil, err
	}
	info.ContentType, err = shared.NewMediaType(string(raw))
	if err != nil {
		return nil, fmt.Errorf("Corrupt metadata for '%s': %w", key, err)
	}
	return info, nil
}

func (s Local) Stat(ctx context.Context, key shared.BlobKey) (*shared.BlobInfo, error) {
	content, err := s.Open(ctx, key)
	if content == nil || err != nil {
		return nil, err
	}
	content.Body.Close()
	return &content.Info, nil
}

func (s Local) Copy(ctx context.Context, from, to shared.BlobKey) (shared.BlobInfo, error) {
	target, err := s.path(to)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	source, err := s.Open(ctx, from)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	if source == nil {
		return shared.BlobInfo{}, shared.BlobNotFound{Key: from}
	}
	defer source.Body.Close()
	return write(ctx, target, to, source.Info.ContentType, source.Body)
}

func (s Local) Move(ctx context.Context, from, to shared.BlobKey, contentType shared.MediaType) (shared.BlobInfo, error) {
	info, err := s.Stat(ctx, from)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	if info == nil {
		return shared.BlobInfo{}, shared.BlobNotFound{Key: from}
	}
	source, err := s.path(from)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	target, err := s.path(to)
	if err != nil {
		return shared.BlobInfo{}, err
	}
	if err := writeMeta(target, contentType); err != nil {
		return shared.BlobInfo{}, err
	}
	if source != target {
		if err := os.Rename(source, target); err != nil {
			return shared.BlobInfo{}, err
		}
		if err := remove(source + metaSuffix); err != nil {
			return shared.BlobInfo{}, err
		}
	}
	return shared.BlobInfo{Key: to, ContentType: contentType, Size: info.Size}, nil
}

func (s Local) Delete(_ context.Context, key shared.BlobKey) error {
	path, err := s.path(key)
	if err != nil {
		return err
	}
	if err := remove(path); err != nil {
		return err
	}
	return remove(path + metaSuffix)
}

func remove(path string) error {
	if err := os.Remove(path); err != nil && !missing(err) {
		return err
	}
	return nil
}
