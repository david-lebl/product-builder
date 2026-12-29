// Package core implements the manufacturing service over its repository ports.
package core

import (
	"context"
	"slices"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/shared"
)

// JobRepository returns shared values, which must not be modified.
type JobRepository interface {
	// FindById returns nil when there is no such job.
	FindById(ctx context.Context, id shared.JobId) (*manufacturing.ProductionJobView, error)
	// ListActive leaves out the jobs whose workflows are all completed.
	ListActive(ctx context.Context) ([]*manufacturing.ProductionJobView, error)
	Save(ctx context.Context, job *manufacturing.ProductionJobView) error
	// Update atomically replaces a job by the one change returns, unless change fails. change gets nil when there is no
	// such job; it must be quick and must not call back into the repository.
	Update(ctx context.Context, id shared.JobId, change func(*manufacturing.ProductionJobView) (*manufacturing.ProductionJobView, error)) (*manufacturing.ProductionJobView, error)
}

// ResourceRepository returns nil when nothing matches.
type ResourceRepository interface {
	FindEmployee(ctx context.Context, id shared.EmployeeId) (*manufacturing.Employee, error)
	FindMachine(ctx context.Context, id shared.MachineId) (*manufacturing.Machine, error)
	ListMachines(ctx context.Context) ([]manufacturing.Machine, error)
	FindSpeedPolicy(ctx context.Context, category shared.CategoryId, speed shared.ManufacturingSpeed) (*manufacturing.SpeedAvailabilityPolicy, error)
}

// IsCompleted reports whether every workflow of the job is completed.
func IsCompleted(job *manufacturing.ProductionJobView) bool {
	return !slices.ContainsFunc(job.Workflows, func(w manufacturing.Workflow) bool {
		return w.Status != manufacturing.WorkflowCompleted
	})
}
