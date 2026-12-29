package core

import (
	"context"
	"errors"
	"io"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

func (s *service) BeginUpload(ctx context.Context, cmd artwork.BeginUploadCmd) (*artwork.UploadTicket, error) {
	if cmd.Size == 0 {
		return nil, artwork.FileRejected{Reason: shared.ContentRejection{V: shared.ContentEmpty{}}}
	}
	if limit := s.policy.MaxFileBytes(cmd.Purpose, cmd.Uploader); cmd.Size > limit {
		return nil, artwork.FileTooLarge{Size: cmd.Size, Max: limit}
	}
	now := shared.Now(ctx)
	open, err := s.Uploads.CountOpen(ctx, cmd.Owner, now)
	if err != nil {
		return nil, err
	}
	if open >= s.policy.MaxOpenUploads {
		return nil, artwork.TooManyOpenUploads{Max: s.policy.MaxOpenUploads}
	}
	staged := StagedUpload{
		Id: artwork.RandomUploadId(), Owner: cmd.Owner, Purpose: cmd.Purpose, FileName: cmd.FileName,
		DeclaredSize: cmd.Size, State: Receiving{}, CreatedAt: now, ExpiresAt: now.Plus(s.policy.UploadTtl),
	}
	var target artwork.UploadTargetCase
	if s.direct != nil {
		request, err := s.direct.PresignUpload(ctx, stagingKey(staged.Id), cmd.Size, staged.ExpiresAt)
		if err != nil {
			return nil, storageError(ctx, err)
		}
		target = artwork.Direct{Request: request}
	} else {
		staged.PartSize = shared.Ptr(s.policy.UploadPartSize)
		target = artwork.ThroughApi{PartSize: s.policy.UploadPartSize}
	}
	if err := s.Uploads.Insert(ctx, staged); err != nil {
		return nil, err
	}
	return &artwork.UploadTicket{
		Id: staged.Id, Target: artwork.UploadTarget{V: target}, Size: cmd.Size, ExpiresAt: staged.ExpiresAt,
	}, nil
}

func (s *service) findUpload(ctx context.Context, id artwork.UploadId) (*StagedUpload, error) {
	staged, err := s.Uploads.Find(ctx, id)
	if err == nil && staged == nil {
		err = artwork.UploadNotFound{Id: id}
	}
	return staged, err
}

func (s *service) ReceiveUpload(ctx context.Context, id artwork.UploadId, owner artwork.UploadOwner, part artwork.PartNumber, body io.Reader) (artwork.UploadProgress, error) {
	source := &bodyReader{Reader: body}
	progress, err := s.receivePart(ctx, id, owner, part, source)
	if err != nil && source.err != nil {
		return nil, source.err
	}
	return progress, err
}

// bodyReader remembers why the request body could not be read, to tell that from a failure of the store.
type bodyReader struct {
	io.Reader
	err error
}

func (r *bodyReader) Read(p []byte) (int, error) {
	n, err := r.Reader.Read(p)
	if err != nil && err != io.EOF {
		r.err = err
	}
	return n, err
}

func (s *service) receivePart(ctx context.Context, id artwork.UploadId, owner artwork.UploadOwner, part artwork.PartNumber, body io.Reader) (artwork.UploadProgress, error) {
	sending, err := s.senders.enter(ctx, id)
	if err != nil {
		return nil, err
	}
	defer s.senders.leave(id, sending)

	staged, err := s.findUpload(ctx, id)
	if err != nil {
		return nil, err
	}
	now := shared.Now(ctx)
	if content, ok := staged.replayed(owner, part, now); ok {
		if _, err := io.Copy(io.Discard, body); err != nil {
			return nil, storageError(ctx, err)
		}
		return staged.completed(content), nil
	}
	size, err := staged.acceptPart(owner, part, now)
	if err != nil {
		return nil, err
	}
	key := partKey(id, part)
	verified, err := s.storePart(ctx, staged, part, size, key, body)
	if err != nil {
		return nil, storageError(ctx, err)
	}
	stored := Receiving{Next: part + 1}
	// The bytes are stored: record them even if the client has gone away meanwhile.
	if err := s.advance(context.WithoutCancel(ctx), id, part, staged.State, stored, key); err != nil {
		return nil, err
	}
	if !staged.parts().IsLast(part) {
		return artwork.PartStored{Id: id, Next: part + 1}, nil
	}
	return s.complete(ctx, sending, staged, stored, verified)
}

func (u *StagedUpload) completed(content shared.VerifiedContent) artwork.UploadProgress {
	return artwork.UploadComplete{Upload: artwork.ReceivedUpload{Id: u.Id, FileName: u.FileName, Content: content}}
}

// storePart stores one part atomically. The first one is also held to the format rules, so a wrong type is refused
// before the rest is sent; it returns what was verified, which for an upload of one part is the whole file.
func (s *service) storePart(ctx context.Context, staged *StagedUpload, part artwork.PartNumber, size shared.ByteSize, key shared.BlobKey, body io.Reader) (*shared.VerifiedContent, error) {
	put := func(r io.Reader) (shared.BlobInfo, error) {
		return s.blobs.Put(ctx, key, shared.MediaOctetStream, r)
	}
	if part > 0 {
		_, err := put(shared.Exactly(body, size))
		return nil, err
	}
	_, content, err := shared.Ingest(body, s.policy.ContentRules(staged.Purpose, size), put)
	return &content, err
}

// advance records that bytes were written to key. When another request changed the state first, that is fine if it is
// now the wanted one (the same part sent twice), and a conflict otherwise.
//
// The written bytes are deleted once nothing can use them: when the upload is gone, and for a part also when the upload
// has been received. The staging key is left alone then, because it belongs to the winner.
func (s *service) advance(ctx context.Context, id artwork.UploadId, part artwork.PartNumber, from, to UploadState, key shared.BlobKey) error {
	moved, err := s.Uploads.Transition(ctx, id, from, to)
	if moved || err != nil {
		return err
	}
	current, err := s.Uploads.Find(ctx, id)
	if err != nil {
		return err
	}
	if current == nil {
		s.deleteFiles(ctx, []shared.BlobKey{key})
		return artwork.UploadNotFound{Id: id}
	}
	if current.State == to {
		return nil
	}
	if _, receiving := current.State.(Receiving); !receiving && key != stagingKey(id) {
		s.deleteFiles(ctx, []shared.BlobKey{key})
	}
	return current.conflict(part)
}

// complete assembles the stored parts into the verified file and records it. A refused file discards the parts and
// restarts the upload; after a storage failure the last part may be sent again.
func (s *service) complete(ctx context.Context, sending *sending, staged *StagedUpload, stored Receiving, verified *shared.VerifiedContent) (artwork.UploadProgress, error) {
	if err := sending.lock(ctx); err != nil {
		return nil, err
	}
	defer sending.unlock()
	last := stored.Next - 1
	if s.senders.overlapped(sending) {
		current, err := s.findUpload(ctx, staged.Id)
		if err != nil {
			return nil, err
		}
		if done, ok := current.State.(Received); ok {
			return staged.completed(done.Content), nil
		}
		if current.State != UploadState(stored) {
			return nil, current.conflict(last)
		}
		verified = nil // it may describe bytes that the other request replaced
	}

	partKeys := staged.partKeys()
	content, err := s.assemble(ctx, staged, partKeys, verified)
	requestCtx := ctx
	ctx = context.WithoutCancel(ctx)
	if err != nil {
		failure := storageError(requestCtx, err)
		if _, refused := shared.AsRejection(err); refused {
			if _, err := s.Uploads.Transition(ctx, staged.Id, stored, Receiving{}); err != nil {
				return nil, err
			}
			s.deleteFiles(ctx, partKeys)
			return nil, failure
		}
		// Another server may have completed the upload and deleted the parts under our hands.
		if current, findErr := s.Uploads.Find(ctx, staged.Id); findErr == nil && current != nil {
			if done, ok := current.State.(Received); ok {
				return staged.completed(done.Content), nil
			}
		}
		return nil, failure
	}
	if err := s.advance(ctx, staged.Id, last, stored, Received{*content}, stagingKey(staged.Id)); err != nil {
		return nil, err
	}
	s.deleteFiles(ctx, partKeys)
	return staged.completed(*content), nil
}

// assemble puts the whole file under the staging key. A single part that was verified as it arrived only moves there.
func (s *service) assemble(ctx context.Context, staged *StagedUpload, parts []shared.BlobKey, verified *shared.VerifiedContent) (*shared.VerifiedContent, error) {
	target := stagingKey(staged.Id)
	if len(parts) == 1 && verified != nil {
		_, err := s.blobs.Move(ctx, parts[0], target, shared.MediaOctetStream)
		return verified, err
	}
	whole := &concatenation{ctx: ctx, blobs: s.blobs, keys: parts}
	defer whole.Close()
	rules := s.policy.ContentRules(staged.Purpose, staged.DeclaredSize)
	_, content, err := shared.Ingest(whole, rules, func(r io.Reader) (shared.BlobInfo, error) {
		return s.blobs.Put(ctx, target, shared.MediaOctetStream, r)
	})
	return &content, err
}

// concatenation reads stored objects back to back, opening each when the previous one is done.
type concatenation struct {
	ctx   context.Context
	blobs shared.BlobStorage
	keys  []shared.BlobKey
	open  io.ReadCloser
}

func (c *concatenation) Read(p []byte) (int, error) {
	for {
		if c.open == nil {
			if len(c.keys) == 0 {
				return 0, io.EOF
			}
			content, err := c.blobs.Open(c.ctx, c.keys[0])
			if err != nil {
				return 0, err
			}
			if content == nil {
				return 0, shared.BlobNotFound{Key: c.keys[0]}
			}
			c.keys, c.open = c.keys[1:], content.Body
		}
		n, err := c.open.Read(p)
		if err == io.EOF {
			err = c.Close()
		}
		if n > 0 || err != nil {
			return n, err
		}
	}
}

func (c *concatenation) Close() error {
	if c.open == nil {
		return nil
	}
	err := c.open.Close()
	c.open = nil
	return err
}

func (s *service) PurgeExpiredUploads(ctx context.Context) (int, error) {
	expired, err := s.Uploads.Expired(ctx, shared.Now(ctx))
	if err != nil {
		return 0, err
	}
	purged := 0
	var failures []error
	for _, staged := range expired {
		removed, err := s.Uploads.Remove(ctx, staged.Id)
		if err != nil {
			failures = append(failures, err)
			continue
		}
		if removed {
			s.deleteFiles(ctx, staged.allKeys())
			purged++
		}
	}
	return purged, errors.Join(failures...)
}
