// Package memory keeps artwork records in process memory (demo and showcase servers, tests).
package memory

import (
	"cmp"
	"context"
	"slices"
	"sync"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/shared"
)

// New is an artwork service starting with initial, whose files must already be in blobs. Bytes always travel through
// the API.
func New(bus *shared.EventBus, blobs shared.BlobStorage, policy artwork.StoragePolicy, initial []*artwork.Submission) artwork.Service {
	return core.NewService(Repositories(initial), bus, blobs, policy, nil)
}

func Repositories(initial []*artwork.Submission) core.Repositories {
	subs := &submissions{byId: map[shared.ArtworkId]*artwork.Submission{}}
	for _, s := range initial {
		subs.byId[s.Id] = s
	}
	return core.Repositories{
		Submissions: subs,
		Uploads:     &stagedUploads{byId: map[artwork.UploadId]core.StagedUpload{}},
	}
}

type submissions struct {
	mu   sync.RWMutex
	byId map[shared.ArtworkId]*artwork.Submission
}

func (r *submissions) FindById(_ context.Context, id shared.ArtworkId) (*artwork.Submission, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *submissions) FindByOwner(_ context.Context, owner artwork.Owner) ([]*artwork.Submission, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []*artwork.Submission
	for _, s := range r.byId {
		if s.Owner == owner {
			found = append(found, s)
		}
	}
	slices.SortFunc(found, func(a, b *artwork.Submission) int { return cmp.Compare(a.Id, b.Id) })
	return found, nil
}

func (r *submissions) Save(_ context.Context, s *artwork.Submission) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[s.Id] = s
	return nil
}

func (r *submissions) Delete(_ context.Context, id shared.ArtworkId) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	delete(r.byId, id)
	return nil
}

type stagedUploads struct {
	mu   sync.RWMutex
	byId map[artwork.UploadId]core.StagedUpload
}

func (r *stagedUploads) Insert(_ context.Context, u core.StagedUpload) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[u.Id] = u
	return nil
}

func (r *stagedUploads) Find(_ context.Context, id artwork.UploadId) (*core.StagedUpload, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if u, ok := r.byId[id]; ok {
		return &u, nil
	}
	return nil, nil
}

func (r *stagedUploads) Transition(_ context.Context, id artwork.UploadId, from, to core.UploadState) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	u, ok := r.byId[id]
	if !ok || u.State != from {
		return false, nil
	}
	u.State = to
	r.byId[id] = u
	return true, nil
}

func (r *stagedUploads) Remove(_ context.Context, id artwork.UploadId) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	_, ok := r.byId[id]
	delete(r.byId, id)
	return ok, nil
}

func (r *stagedUploads) Expired(_ context.Context, now shared.Instant) ([]core.StagedUpload, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var expired []core.StagedUpload
	for _, u := range r.byId {
		if u.IsExpired(now) {
			expired = append(expired, u)
		}
	}
	slices.SortFunc(expired, func(a, b core.StagedUpload) int { return a.ExpiresAt.Compare(b.ExpiresAt) })
	return expired, nil
}

func (r *stagedUploads) CountOpen(_ context.Context, owner artwork.UploadOwner, now shared.Instant) (int, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	n := 0
	for _, u := range r.byId {
		if u.Owner == owner && !u.IsExpired(now) {
			n++
		}
	}
	return n, nil
}

func (r *stagedUploads) TransferOwner(_ context.Context, from, to artwork.UploadOwner) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	n := 0
	for id, u := range r.byId {
		if u.Owner == from {
			u.Owner = to
			r.byId[id] = u
			n++
		}
	}
	return n, nil
}
