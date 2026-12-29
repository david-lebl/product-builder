// Package memory keeps designs in process memory (demo and showcase servers, tests).
package memory

import (
	"cmp"
	"context"
	"fmt"
	"slices"
	"sync"

	"mpbuilder/modules/design"
	"mpbuilder/modules/design/internal/core"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// New are empty design services.
func New(blobs shared.BlobStorage, renderer design.PdfRenderer, bus *shared.EventBus) design.Services {
	return core.NewServices(Repositories(), blobs, renderer, bus)
}

func Repositories() core.Repositories {
	return core.Repositories{
		Projects:  &projects{byId: map[shared.DesignId]*design.Project{}},
		Assets:    &assets{byId: map[design.AssetId]design.AssetRecord{}, owned: map[shared.Shopper]map[design.AssetId]bool{}},
		Snapshots: &snapshots{byId: map[shared.DesignSnapshotId]*design.Snapshot{}},
		Outputs:   &outputs{byId: map[design.ProductionOutputId]outputEntry{}},
	}
}

type projects struct {
	mu   sync.RWMutex
	byId map[shared.DesignId]*design.Project
}

func (r *projects) FindById(_ context.Context, id shared.DesignId) (*design.Project, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *projects) FindByOwner(_ context.Context, owner shared.Shopper) ([]*design.Project, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []*design.Project
	for _, p := range r.byId {
		if p.Owner == owner {
			found = append(found, p)
		}
	}
	slices.SortFunc(found, func(a, b *design.Project) int {
		return cmp.Or(b.UpdatedAt.Compare(a.UpdatedAt), cmp.Compare(b.Id, a.Id))
	})
	return found, nil
}

func (r *projects) Insert(_ context.Context, p *design.Project) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.byId[p.Id] != nil {
		return false, nil
	}
	r.byId[p.Id] = p
	return true, nil
}

func (r *projects) Replace(_ context.Context, old, next *design.Project) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if !r.unchanged(old) {
		return false, nil
	}
	r.byId[old.Id] = next
	return true, nil
}

func (r *projects) Delete(_ context.Context, old *design.Project) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if !r.unchanged(old) {
		return false, nil
	}
	delete(r.byId, old.Id)
	return true, nil
}

func (r *projects) unchanged(old *design.Project) bool {
	current := r.byId[old.Id]
	return current != nil && current.Revision == old.Revision && current.Status.CaseName() == old.Status.CaseName()
}

func (r *projects) TransferOwner(_ context.Context, from, to shared.Shopper, now shared.Instant) (moved int, _ error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, p := range r.byId {
		if p.Owner != from {
			continue
		}
		next := *p
		next.Owner, next.UpdatedAt = to, now
		next.Revision++
		r.byId[id] = &next
		moved++
	}
	return moved, nil
}

type assets struct {
	mu    sync.RWMutex
	byId  map[design.AssetId]design.AssetRecord
	owned map[shared.Shopper]map[design.AssetId]bool
}

func (r *assets) Save(_ context.Context, asset *design.AssetRecord, owner shared.Shopper) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, known := r.byId[asset.Id]; !known {
		r.byId[asset.Id] = *asset
	}
	r.grant(owner, asset.Id)
	return nil
}

func (r *assets) grant(owner shared.Shopper, id design.AssetId) {
	if r.owned[owner] == nil {
		r.owned[owner] = map[design.AssetId]bool{}
	}
	r.owned[owner][id] = true
}

func (r *assets) FindOwnedById(_ context.Context, owner shared.Shopper, id design.AssetId) (*design.AssetRecord, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if !r.owned[owner][id] {
		return nil, nil
	}
	a := r.byId[id]
	return &a, nil
}

func (r *assets) FindOwnedBySha256s(_ context.Context, owner shared.Shopper, sha256s []shared.Sha256Digest) ([]design.AssetRecord, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []design.AssetRecord
	for id := range r.owned[owner] {
		if a := r.byId[id]; slices.Contains(sha256s, a.Sha256) {
			found = append(found, a)
		}
	}
	return found, nil
}

func (r *assets) FindByIds(_ context.Context, ids []design.AssetId) ([]design.AssetRecord, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []design.AssetRecord
	for _, id := range ids {
		if a, ok := r.byId[id]; ok {
			found = append(found, a)
		}
	}
	return found, nil
}

func (r *assets) TransferOwner(_ context.Context, from, to shared.Shopper) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	moving := r.owned[from]
	delete(r.owned, from)
	for id := range moving {
		r.grant(to, id)
	}
	return len(moving), nil
}

type snapshots struct {
	mu   sync.RWMutex
	byId map[shared.DesignSnapshotId]*design.Snapshot
}

func (r *snapshots) Insert(_ context.Context, s *design.Snapshot) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.byId[s.Id] != nil {
		return fmt.Errorf("design snapshot %s already exists", s.Id)
	}
	r.byId[s.Id] = s
	return nil
}

func (r *snapshots) FindById(_ context.Context, id shared.DesignSnapshotId) (*design.Snapshot, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *snapshots) FindByOrder(_ context.Context, orderId shared.OrderId) ([]*design.Snapshot, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []*design.Snapshot
	for _, s := range r.byId {
		if s.OrderId == orderId {
			found = append(found, s)
		}
	}
	slices.SortFunc(found, func(a, b *design.Snapshot) int {
		return cmp.Or(cmp.Compare(a.LineIndex, b.LineIndex), a.CreatedAt.Compare(b.CreatedAt), cmp.Compare(a.Id, b.Id))
	})
	return found, nil
}

type outputs struct {
	mu   sync.RWMutex
	byId map[design.ProductionOutputId]outputEntry
}

type outputEntry struct {
	*design.ProductionOutput
	startedAt shared.Instant // of a job that is or was Generating
}

func (e outputEntry) withStatus(s design.ProductionOutputStatusCase) *design.ProductionOutput {
	o := *e.ProductionOutput
	o.Status = wire.Of(s)
	return &o
}

func (r *outputs) Save(ctx context.Context, o *design.ProductionOutput) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	startedAt := r.byId[o.Id].startedAt
	switch o.Status.V.(type) {
	case design.Generating:
		if startedAt.IsZero() {
			startedAt = shared.Now(ctx)
		}
	case design.Queued:
		startedAt = shared.Instant{}
	}
	r.byId[o.Id] = outputEntry{o, startedAt}
	return nil
}

func (r *outputs) FindById(_ context.Context, id design.ProductionOutputId) (*design.ProductionOutput, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id].ProductionOutput, nil
}

func (r *outputs) FindByOrder(_ context.Context, orderId shared.OrderId) ([]*design.ProductionOutput, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var found []*design.ProductionOutput
	for _, o := range r.byId {
		if o.OrderId == orderId {
			found = append(found, o.ProductionOutput)
		}
	}
	slices.SortFunc(found, func(a, b *design.ProductionOutput) int { return byAge(b, a) })
	return found, nil
}

func byAge(a, b *design.ProductionOutput) int {
	return cmp.Or(a.CreatedAt.Compare(b.CreatedAt), cmp.Compare(a.Id, b.Id))
}

func (r *outputs) ClaimQueued(ctx context.Context, limit int) ([]*design.ProductionOutput, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var claimed []*design.ProductionOutput
	for _, e := range r.byId {
		if _, queued := e.Status.V.(design.Queued); queued {
			claimed = append(claimed, e.withStatus(design.Generating{}))
		}
	}
	slices.SortFunc(claimed, byAge)
	claimed = claimed[:min(len(claimed), limit)]
	now := shared.Now(ctx)
	for _, o := range claimed {
		r.byId[o.Id] = outputEntry{o, now}
	}
	return claimed, nil
}

func (r *outputs) RequeueStaleGenerating(_ context.Context, olderThan shared.Instant) (requeued int, _ error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, e := range r.byId {
		if _, generating := e.Status.V.(design.Generating); generating && e.startedAt.Before(olderThan) {
			r.byId[id] = outputEntry{ProductionOutput: e.withStatus(design.Queued{})}
			requeued++
		}
	}
	return requeued, nil
}
