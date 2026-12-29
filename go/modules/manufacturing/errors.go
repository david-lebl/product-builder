package manufacturing

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the manufacturing context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	manufacturingError()
}

type (
	JobNotFound struct {
		JobId shared.JobId `json:"jobId"`
	}
	WorkflowNotFound struct {
		WorkflowId WorkflowId `json:"workflowId"`
	}
	StepNotFound struct {
		StepId StepId `json:"stepId"`
	}
	StepNotReady struct {
		StepId       StepId     `json:"stepId"`
		ActualStatus StepStatus `json:"actualStatus"`
	}
	StepNotInProgress struct {
		StepId       StepId     `json:"stepId"`
		ActualStatus StepStatus `json:"actualStatus"`
	}
	EmployeeNotCapable struct {
		EmployeeId  shared.EmployeeId `json:"employeeId"`
		StationType StationType       `json:"stationType"`
	}
	EmployeeInactive struct {
		EmployeeId shared.EmployeeId `json:"employeeId"`
	}
	MachineUnavailable struct {
		MachineId shared.MachineId `json:"machineId"`
		Status    MachineStatus    `json:"status"`
	}
	MachineStationMismatch struct {
		MachineId shared.MachineId `json:"machineId"`
		Expected  StationType      `json:"expected"`
		Actual    StationType      `json:"actual"`
	}
	SpeedTierUnavailable struct {
		CategoryId shared.CategoryId         `json:"categoryId"`
		Speed      shared.ManufacturingSpeed `json:"speed"`
		Reason     string                    `json:"reason"`
	}
	NotReadyForDispatch struct {
		JobId shared.JobId `json:"jobId"`
	}
)

var _ = wire.Register(
	wire.Case[JobNotFound, Error]("JobNotFound"),
	wire.Case[WorkflowNotFound, Error]("WorkflowNotFound"),
	wire.Case[StepNotFound, Error]("StepNotFound"),
	wire.Case[StepNotReady, Error]("StepNotReady"),
	wire.Case[StepNotInProgress, Error]("StepNotInProgress"),
	wire.Case[EmployeeNotCapable, Error]("EmployeeNotCapable"),
	wire.Case[EmployeeInactive, Error]("EmployeeInactive"),
	wire.Case[MachineUnavailable, Error]("MachineUnavailable"),
	wire.Case[MachineStationMismatch, Error]("MachineStationMismatch"),
	wire.Case[SpeedTierUnavailable, Error]("SpeedTierUnavailable"),
	wire.Case[NotReadyForDispatch, Error]("NotReadyForDispatch"),
)

func (JobNotFound) manufacturingError()            {}
func (WorkflowNotFound) manufacturingError()       {}
func (StepNotFound) manufacturingError()           {}
func (StepNotReady) manufacturingError()           {}
func (StepNotInProgress) manufacturingError()      {}
func (EmployeeNotCapable) manufacturingError()     {}
func (EmployeeInactive) manufacturingError()       {}
func (MachineUnavailable) manufacturingError()     {}
func (MachineStationMismatch) manufacturingError() {}
func (SpeedTierUnavailable) manufacturingError()   {}
func (NotReadyForDispatch) manufacturingError()    {}

func (e JobNotFound) Error() string { return fmt.Sprintf("Production job '%s' not found", e.JobId) }

func (e WorkflowNotFound) Error() string { return fmt.Sprintf("Workflow '%s' not found", e.WorkflowId) }

func (e StepNotFound) Error() string { return fmt.Sprintf("Step '%s' not found", e.StepId) }

func (e StepNotReady) Error() string {
	return fmt.Sprintf("Step '%s' is in status %s, expected Ready", e.StepId, e.ActualStatus)
}

func (e StepNotInProgress) Error() string {
	return fmt.Sprintf("Step '%s' is in status %s, expected InProgress", e.StepId, e.ActualStatus)
}

func (e EmployeeNotCapable) Error() string {
	return fmt.Sprintf("Employee '%s' is not qualified for station %s", e.EmployeeId, e.StationType)
}

func (e EmployeeInactive) Error() string {
	return fmt.Sprintf("Employee '%s' is inactive", e.EmployeeId)
}

func (e MachineUnavailable) Error() string {
	return fmt.Sprintf("Machine '%s' is unavailable (%s)", e.MachineId, e.Status)
}

func (e MachineStationMismatch) Error() string {
	return fmt.Sprintf("Machine '%s' is for %s, step requires %s", e.MachineId, e.Actual, e.Expected)
}

func (e SpeedTierUnavailable) Error() string {
	return fmt.Sprintf("Speed %s unavailable for '%s': %s", e.Speed, e.CategoryId, e.Reason)
}

func (e NotReadyForDispatch) Error() string {
	return fmt.Sprintf("Production job '%s' is not ready for dispatch", e.JobId)
}
