package manufacturing

import (
	"context"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// StepRef addresses one workflow step.
type StepRef struct {
	JobId      shared.JobId
	WorkflowId WorkflowId
	StepId     StepId
}

// SpeedRequest is an order line whose turnaround speed is to be checked.
type SpeedRequest struct {
	CategoryId          shared.CategoryId
	Speed               shared.ManufacturingSpeed
	Quantity            shared.Quantity
	ComponentCount      int
	MaterialIds         []shared.MaterialId
	FinishingOperations []FinishingOperation
}

type StationUtilisation struct {
	StationType    StationType
	ActiveSteps    int
	QueuedSteps    int
	OnlineMachines int
	// UtilisationRatio is between 0 and 1; 0 without an online machine.
	UtilisationRatio shared.Decimal
}

// CapacitySnapshot is the load of the shop floor. ByStation has an entry for every station type.
type CapacitySnapshot struct {
	// GlobalUtilisation is the mean ratio of the stations with an online machine.
	GlobalUtilisation shared.Decimal
	ByStation         map[StationType]StationUtilisation
	CapturedAt        shared.Instant
}

type ProductionJobCreated struct {
	JobId         shared.JobId
	OrderId       shared.OrderId
	WorkflowCount int
	At            shared.Instant
}

type WorkflowStepCompleted struct {
	JobId       shared.JobId
	WorkflowId  WorkflowId
	StepId      StepId
	StationType StationType
	At          shared.Instant
}

// ProductionJobCompleted is published when the last step of the last workflow is done.
type ProductionJobCompleted struct {
	JobId   shared.JobId
	OrderId shared.OrderId
	At      shared.Instant
}

func (e ProductionJobCreated) OccurredAt() shared.Instant   { return e.At }
func (e WorkflowStepCompleted) OccurredAt() shared.Instant  { return e.At }
func (e ProductionJobCompleted) OccurredAt() shared.Instant { return e.At }

// Service is the public API of the manufacturing context. Refusals are [Error]s. Returned views are shared and must not
// be modified.
type Service interface {
	// CreateJob plans one workflow per spec. The first spec decides the order, speed and priority of the job.
	CreateJob(ctx context.Context, id shared.JobId, specs wire.NonEmpty[ProductionSpec], deadline *shared.Instant) (*ProductionJobView, error)
	// ClaimStep starts a ready step. The employee must be qualified for the station; a machine, if any, must be online
	// and belong to it. An unknown employee counts as inactive, an unknown machine as offline.
	ClaimStep(ctx context.Context, step StepRef, employee shared.EmployeeId, machine *shared.MachineId) (*ProductionJobView, error)
	// CompleteStep finishes a step in progress and readies the steps that waited for it. Empty notes keep the present
	// ones.
	CompleteStep(ctx context.Context, step StepRef, notes string) (*ProductionJobView, error)
	// FailStepAndScheduleRework replaces a step in progress by a new, ready one and puts the workflow on hold.
	FailStepAndScheduleRework(ctx context.Context, step StepRef, reason shared.NonEmptyString) (*ProductionJobView, error)

	CurrentCapacity(ctx context.Context) (CapacitySnapshot, error)
	// CheckSpeedAvailability fails with [SpeedTierUnavailable] when the category's policy excludes the request.
	CheckSpeedAvailability(ctx context.Context, r SpeedRequest) error
}
