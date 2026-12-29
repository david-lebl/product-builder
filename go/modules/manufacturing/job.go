package manufacturing

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type WorkflowId string

func NewWorkflowId(raw string) (WorkflowId, error) {
	return wire.NonBlank[WorkflowId]("WorkflowId", raw)
}

func (x *WorkflowId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "WorkflowId", b, NewWorkflowId)
}

type StepId string

func NewStepId(raw string) (StepId, error) { return wire.NonBlank[StepId]("StepId", raw) }

func (x *StepId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "StepId", b, NewStepId) }

type PrintStationKind string

const (
	PrintDigital           PrintStationKind = "Digital"
	PrintOffset            PrintStationKind = "Offset"
	PrintLetterpress       PrintStationKind = "Letterpress"
	PrintLargeFormatInkjet PrintStationKind = "LargeFormatInkjet"
	PrintScreenPrint       PrintStationKind = "ScreenPrint"
	PrintDTG               PrintStationKind = "DTG"
	PrintSublimation       PrintStationKind = "Sublimation"
)

var PrintStationKinds = []PrintStationKind{
	PrintDigital, PrintOffset, PrintLetterpress, PrintLargeFormatInkjet, PrintScreenPrint, PrintDTG, PrintSublimation,
}

func (x *PrintStationKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PrintStationKind", b, PrintStationKinds)
}

type ComponentPrintJob struct {
	StationKind           PrintStationKind
	InkNotation           string
	SheetsToPrint         int
	RequiresGuillotineCut bool
}

type ProductionComponentSpec struct {
	Key          shared.ComponentKey
	MaterialName string
	// PrintJob is nil for unprinted hardware (stands, boxes), which is only assembled.
	PrintJob            *ComponentPrintJob
	FinishingOperations []FinishingOperation
}

// ProductionSpec describes one order line to produce, in the terms of the shop floor.
type ProductionSpec struct {
	OrderId              shared.OrderId
	OrderLineIndex       int
	CategoryId           shared.CategoryId
	ProductLabel         string
	Quantity             shared.Quantity
	Speed                shared.ManufacturingSpeed
	Components           wire.NonEmpty[ProductionComponentSpec]
	HasFolding           bool
	BindingLabel         *string
	CustomerInstructions *string // shown on the prepress step
}

type StepStatus string

const (
	StepWaiting    StepStatus = "Waiting"
	StepReady      StepStatus = "Ready"
	StepInProgress StepStatus = "InProgress"
	StepCompleted  StepStatus = "Completed"
	StepSkipped    StepStatus = "Skipped"
	StepFailed     StepStatus = "Failed"
)

var StepStatuses = []StepStatus{StepWaiting, StepReady, StepInProgress, StepCompleted, StepSkipped, StepFailed}

func (x *StepStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "StepStatus", b, StepStatuses)
}

type WorkflowStatus string

const (
	WorkflowPending    WorkflowStatus = "Pending"
	WorkflowInProgress WorkflowStatus = "InProgress"
	WorkflowCompleted  WorkflowStatus = "Completed"
	WorkflowOnHold     WorkflowStatus = "OnHold"
	WorkflowCancelled  WorkflowStatus = "Cancelled"
)

var WorkflowStatuses = []WorkflowStatus{
	WorkflowPending, WorkflowInProgress, WorkflowCompleted, WorkflowOnHold, WorkflowCancelled,
}

func (x *WorkflowStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "WorkflowStatus", b, WorkflowStatuses)
}

type Priority string

const (
	PriorityRush   Priority = "Rush"
	PriorityNormal Priority = "Normal"
	PriorityLow    Priority = "Low"
)

var Priorities = []Priority{PriorityRush, PriorityNormal, PriorityLow}

func (x *Priority) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "Priority", b, Priorities)
}

func PriorityOf(speed shared.ManufacturingSpeed) Priority {
	switch speed {
	case shared.SpeedExpress:
		return PriorityRush
	case shared.SpeedEconomy:
		return PriorityLow
	default:
		return PriorityNormal
	}
}

type WorkflowStep struct {
	Id              StepId
	StationType     StationType
	ComponentKey    *shared.ComponentKey // nil for steps on the whole product
	DependsOn       []StepId
	Status          StepStatus
	AssignedTo      *shared.EmployeeId
	AssignedMachine *shared.MachineId
	StartedAt       *shared.Instant
	CompletedAt     *shared.Instant
	Notes           string
	IsRework        bool
}

// Workflow is the production of one order line: steps that become ready once the steps they depend on are done.
type Workflow struct {
	Id             WorkflowId
	OrderId        shared.OrderId
	OrderLineIndex int
	Steps          wire.NonEmpty[WorkflowStep]
	Status         WorkflowStatus
	Priority       Priority
	Deadline       *shared.Instant
	CreatedAt      shared.Instant
}

func (w Workflow) ReadySteps() []WorkflowStep {
	var ready []WorkflowStep
	for _, s := range w.Steps {
		if s.Status == StepReady {
			ready = append(ready, s)
		}
	}
	return ready
}

type PackagingType string

const (
	PackagingBox      PackagingType = "Box"
	PackagingEnvelope PackagingType = "Envelope"
	PackagingRoll     PackagingType = "Roll"
	PackagingTube     PackagingType = "Tube"
	PackagingCustom   PackagingType = "Custom"
)

var PackagingTypes = []PackagingType{
	PackagingBox, PackagingEnvelope, PackagingRoll, PackagingTube, PackagingCustom,
}

func (x *PackagingType) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PackagingType", b, PackagingTypes)
}

type DispatchRecord struct {
	TrackingNumber shared.NonEmptyString
	DispatchedAt   shared.Instant
	DispatchedBy   shared.EmployeeId
}

type FulfilmentChecklist struct {
	CollectedLineIndices []int
	TotalLineCount       int
	QualitySignedBy      *shared.EmployeeId
	PackagingType        *PackagingType
	Dispatch             *DispatchRecord
}

// ProductionJobView is the production of one order, with a workflow per order line.
type ProductionJobView struct {
	Id         shared.JobId
	OrderId    shared.OrderId
	Speed      shared.ManufacturingSpeed
	Priority   Priority
	Workflows  wire.NonEmpty[Workflow]
	Fulfilment FulfilmentChecklist
	Deadline   *shared.Instant
	CreatedAt  shared.Instant
}
