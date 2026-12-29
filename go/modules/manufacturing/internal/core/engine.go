package core

import (
	"fmt"
	"slices"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/shared"
)

// The transitions below return a changed copy of the workflow. The one passed in may be shared and stays as it is.

func claimStep(w manufacturing.Workflow, id manufacturing.StepId, employee manufacturing.Employee, machine *manufacturing.Machine, now shared.Instant) (manufacturing.Workflow, error) {
	i, err := findStep(w, id)
	if err != nil {
		return w, err
	}
	step := w.Steps[i]
	switch {
	case step.Status != manufacturing.StepReady:
		return w, manufacturing.StepNotReady{StepId: id, ActualStatus: step.Status}
	case !employee.IsActive:
		return w, manufacturing.EmployeeInactive{EmployeeId: employee.Id}
	case !slices.Contains(employee.StationCapabilities, step.StationType):
		return w, manufacturing.EmployeeNotCapable{EmployeeId: employee.Id, StationType: step.StationType}
	case machine != nil && machine.Status != manufacturing.MachineOnline:
		return w, manufacturing.MachineUnavailable{MachineId: machine.Id, Status: machine.Status}
	case machine != nil && machine.StationType != step.StationType:
		return w, manufacturing.MachineStationMismatch{
			MachineId: machine.Id, Expected: step.StationType, Actual: machine.StationType,
		}
	}
	step.Status = manufacturing.StepInProgress
	step.AssignedTo = &employee.Id
	step.AssignedMachine = nil
	if machine != nil {
		step.AssignedMachine = &machine.Id
	}
	step.StartedAt = &now
	w.Steps = slices.Clone(w.Steps)
	w.Steps[i] = step
	w.Status = workflowStatus(w.Steps)
	return w, nil
}

func completeStep(w manufacturing.Workflow, id manufacturing.StepId, notes string, now shared.Instant) (manufacturing.Workflow, error) {
	i, err := findStepInProgress(w, id)
	if err != nil {
		return w, err
	}
	w.Steps = slices.Clone(w.Steps)
	step := &w.Steps[i]
	step.Status = manufacturing.StepCompleted
	step.CompletedAt = &now
	if notes != "" {
		step.Notes = notes
	}
	unlockReadySteps(w.Steps)
	w.Status = workflowStatus(w.Steps)
	return w, nil
}

func failAndScheduleRework(w manufacturing.Workflow, id manufacturing.StepId, reason shared.NonEmptyString) (manufacturing.Workflow, error) {
	i, err := findStepInProgress(w, id)
	if err != nil {
		return w, err
	}
	failed := w.Steps[i]
	rework := manufacturing.WorkflowStep{
		Id:           manufacturing.StepId(fmt.Sprintf("%s-rework-%d", id, len(w.Steps)+1)),
		StationType:  failed.StationType,
		ComponentKey: failed.ComponentKey,
		DependsOn:    failed.DependsOn,
		Status:       manufacturing.StepReady,
		Notes:        fmt.Sprintf("Rework for %s: %s", id, reason),
		IsRework:     true,
	}
	w.Steps = slices.Clone(w.Steps)
	w.Steps[i].Status = manufacturing.StepFailed
	w.Steps[i].Notes = string(reason)
	for j, s := range w.Steps {
		if d := slices.Index(s.DependsOn, id); d >= 0 {
			w.Steps[j].DependsOn = append(slices.Delete(slices.Clone(s.DependsOn), d, d+1), rework.Id)
		}
	}
	w.Steps = append(w.Steps, rework)
	w.Status = manufacturing.WorkflowOnHold
	return w, nil
}

func findStep(w manufacturing.Workflow, id manufacturing.StepId) (int, error) {
	i := slices.IndexFunc(w.Steps, func(s manufacturing.WorkflowStep) bool { return s.Id == id })
	if i < 0 {
		return i, manufacturing.StepNotFound{StepId: id}
	}
	return i, nil
}

func findStepInProgress(w manufacturing.Workflow, id manufacturing.StepId) (int, error) {
	i, err := findStep(w, id)
	if err == nil && w.Steps[i].Status != manufacturing.StepInProgress {
		return i, manufacturing.StepNotInProgress{StepId: id, ActualStatus: w.Steps[i].Status}
	}
	return i, err
}

func isDone(s manufacturing.WorkflowStep) bool {
	return s.Status == manufacturing.StepCompleted || s.Status == manufacturing.StepSkipped
}

func unlockReadySteps(steps []manufacturing.WorkflowStep) {
	done := map[manufacturing.StepId]bool{}
	for _, s := range steps {
		done[s.Id] = isDone(s)
	}
	for i, s := range steps {
		blocked := slices.ContainsFunc(s.DependsOn, func(d manufacturing.StepId) bool { return !done[d] })
		if s.Status == manufacturing.StepWaiting && !blocked {
			steps[i].Status = manufacturing.StepReady
		}
	}
}

func workflowStatus(steps []manufacturing.WorkflowStep) manufacturing.WorkflowStatus {
	has := func(status manufacturing.StepStatus) bool {
		return slices.ContainsFunc(steps, func(s manufacturing.WorkflowStep) bool { return s.Status == status })
	}
	pending := func(s manufacturing.WorkflowStep) bool { return !isDone(s) }
	switch {
	case !slices.ContainsFunc(steps, pending):
		return manufacturing.WorkflowCompleted
	case has(manufacturing.StepInProgress), has(manufacturing.StepCompleted):
		return manufacturing.WorkflowInProgress
	case has(manufacturing.StepFailed):
		return manufacturing.WorkflowOnHold
	default:
		return manufacturing.WorkflowPending
	}
}
