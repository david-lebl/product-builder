// Package memory keeps production jobs in process. Every server uses it: manufacturing has no database adapter.
package memory

import (
	"context"
	"slices"
	"sync"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/manufacturing/internal/core"
	"mpbuilder/shared"
)

// Resources are the shop's people, machines and speed policies; they do not change while the server runs.
type Resources struct {
	Employees []manufacturing.Employee
	Machines  []manufacturing.Machine
	Policies  []manufacturing.SpeedAvailabilityPolicy
}

// New is a manufacturing service without jobs. It takes ownership of r.
func New(bus *shared.EventBus, r Resources) manufacturing.Service {
	return core.NewService(&jobs{byId: map[shared.JobId]*manufacturing.ProductionJobView{}}, resources{r}, bus)
}

type jobs struct {
	mu   sync.RWMutex
	byId map[shared.JobId]*manufacturing.ProductionJobView
}

func (r *jobs) FindById(_ context.Context, id shared.JobId) (*manufacturing.ProductionJobView, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *jobs) ListActive(context.Context) ([]*manufacturing.ProductionJobView, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var active []*manufacturing.ProductionJobView
	for _, job := range r.byId {
		if !core.IsCompleted(job) {
			active = append(active, job)
		}
	}
	return active, nil
}

func (r *jobs) Save(_ context.Context, job *manufacturing.ProductionJobView) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[job.Id] = job
	return nil
}

func (r *jobs) Update(_ context.Context, id shared.JobId, change func(*manufacturing.ProductionJobView) (*manufacturing.ProductionJobView, error)) (*manufacturing.ProductionJobView, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	job, err := change(r.byId[id])
	if err != nil {
		return nil, err
	}
	r.byId[id] = job
	return job, nil
}

type resources struct{ Resources }

func (r resources) FindEmployee(_ context.Context, id shared.EmployeeId) (*manufacturing.Employee, error) {
	return find(r.Employees, func(e manufacturing.Employee) bool { return e.Id == id }), nil
}

func (r resources) FindMachine(_ context.Context, id shared.MachineId) (*manufacturing.Machine, error) {
	return find(r.Machines, func(m manufacturing.Machine) bool { return m.Id == id }), nil
}

func (r resources) ListMachines(context.Context) ([]manufacturing.Machine, error) {
	return r.Machines, nil
}

func (r resources) FindSpeedPolicy(_ context.Context, category shared.CategoryId, speed shared.ManufacturingSpeed) (*manufacturing.SpeedAvailabilityPolicy, error) {
	return find(r.Policies, func(p manufacturing.SpeedAvailabilityPolicy) bool {
		return p.CategoryId == category && p.Speed == speed
	}), nil
}

func find[T any](items []T, matches func(T) bool) *T {
	if i := slices.IndexFunc(items, matches); i >= 0 {
		return &items[i]
	}
	return nil
}
