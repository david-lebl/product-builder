package core

import (
	"context"
	"sync"

	"mpbuilder/modules/artwork"
)

// senders tracks the requests that are sending parts, by upload, so that completing an upload does not run into other
// requests for it. A client that gave up on an answer sends the part again while the first request may still be running.
//
// This covers one process. Between servers the compare-and-set transitions keep the record right, and at worst a
// duplicate request is refused.
type senders struct {
	mu       sync.Mutex
	byUpload map[artwork.UploadId]*sending
}

type sending struct {
	requests int
	// overlapped is set for good once two requests were active together: each may have replaced the other's bytes.
	overlapped bool
	// completing holds a token while the upload is completed.
	completing chan struct{}
}

// enter registers a request, first waiting for a running completion. Pass the result to leave.
func (s *senders) enter(ctx context.Context, id artwork.UploadId) (*sending, error) {
	s.mu.Lock()
	u := s.byUpload[id]
	if u == nil {
		if s.byUpload == nil {
			s.byUpload = map[artwork.UploadId]*sending{}
		}
		u = &sending{completing: make(chan struct{}, 1)}
		s.byUpload[id] = u
	}
	u.requests++
	u.overlapped = u.overlapped || u.requests > 1
	s.mu.Unlock()
	if err := u.lock(ctx); err != nil {
		s.leave(id, u)
		return nil, err
	}
	u.unlock()
	return u, nil
}

func (s *senders) leave(id artwork.UploadId, u *sending) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if u.requests--; u.requests == 0 {
		delete(s.byUpload, id)
	}
}

func (s *senders) overlapped(u *sending) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return u.overlapped
}

func (u *sending) lock(ctx context.Context) error {
	select {
	case u.completing <- struct{}{}:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (u *sending) unlock() { <-u.completing }
