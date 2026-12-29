package core

import (
	"context"
	"fmt"
	"slices"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type service struct {
	jobs      JobRepository
	resources ResourceRepository
	bus       *shared.EventBus
}

func NewService(jobs JobRepository, resources ResourceRepository, bus *shared.EventBus) manufacturing.Service {
	return &service{jobs, resources, bus}
}

func (s *service) CreateJob(ctx context.Context, id shared.JobId, specs wire.NonEmpty[manufacturing.ProductionSpec], deadline *shared.Instant) (*manufacturing.ProductionJobView, error) {
	now := shared.Now(ctx)
	workflows := make([]manufacturing.Workflow, len(specs))
	for i, spec := range specs {
		workflows[i] = generateWorkflow(spec, manufacturing.WorkflowId(fmt.Sprintf("%s-wf-%d", id, i)), deadline, now)
	}
	job := &manufacturing.ProductionJobView{
		Id:         id,
		OrderId:    specs[0].OrderId,
		Speed:      specs[0].Speed,
		Priority:   manufacturing.PriorityOf(specs[0].Speed),
		Workflows:  workflows,
		Fulfilment: manufacturing.FulfilmentChecklist{TotalLineCount: len(specs)},
		Deadline:   deadline,
		CreatedAt:  now,
	}
	if err := s.jobs.Save(ctx, job); err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, manufacturing.ProductionJobCreated{
		JobId: id, OrderId: job.OrderId, WorkflowCount: len(workflows), At: now,
	})
	return job, nil
}

func (s *service) ClaimStep(ctx context.Context, ref manufacturing.StepRef, employeeId shared.EmployeeId, machineId *shared.MachineId) (*manufacturing.ProductionJobView, error) {
	// A wrong job or workflow is reported before a wrong employee or machine.
	job, err := s.jobs.FindById(ctx, ref.JobId)
	if err != nil {
		return nil, err
	}
	if _, err := findWorkflow(job, ref); err != nil {
		return nil, err
	}
	employee, err := s.resources.FindEmployee(ctx, employeeId)
	if err != nil {
		return nil, err
	}
	if employee == nil {
		return nil, manufacturing.EmployeeInactive{EmployeeId: employeeId}
	}
	var machine *manufacturing.Machine
	if machineId != nil {
		if machine, err = s.resources.FindMachine(ctx, *machineId); err != nil {
			return nil, err
		}
		if machine == nil {
			return nil, manufacturing.MachineUnavailable{MachineId: *machineId, Status: manufacturing.MachineOffline}
		}
	}
	now := shared.Now(ctx)
	return s.updateWorkflow(ctx, ref, func(w manufacturing.Workflow) (manufacturing.Workflow, error) {
		return claimStep(w, ref.StepId, *employee, machine, now)
	})
}

func (s *service) CompleteStep(ctx context.Context, ref manufacturing.StepRef, notes string) (*manufacturing.ProductionJobView, error) {
	now := shared.Now(ctx)
	var station manufacturing.StationType
	job, err := s.updateWorkflow(ctx, ref, func(w manufacturing.Workflow) (manufacturing.Workflow, error) {
		if i, err := findStep(w, ref.StepId); err == nil {
			station = w.Steps[i].StationType
		}
		return completeStep(w, ref.StepId, notes, now)
	})
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, manufacturing.WorkflowStepCompleted{
		JobId: ref.JobId, WorkflowId: ref.WorkflowId, StepId: ref.StepId, StationType: station, At: now,
	})
	if IsCompleted(job) {
		s.bus.Publish(ctx, manufacturing.ProductionJobCompleted{JobId: job.Id, OrderId: job.OrderId, At: now})
	}
	return job, nil
}

func (s *service) FailStepAndScheduleRework(ctx context.Context, ref manufacturing.StepRef, reason shared.NonEmptyString) (*manufacturing.ProductionJobView, error) {
	return s.updateWorkflow(ctx, ref, func(w manufacturing.Workflow) (manufacturing.Workflow, error) {
		return failAndScheduleRework(w, ref.StepId, reason)
	})
}

func (s *service) updateWorkflow(ctx context.Context, ref manufacturing.StepRef, change func(manufacturing.Workflow) (manufacturing.Workflow, error)) (*manufacturing.ProductionJobView, error) {
	return s.jobs.Update(ctx, ref.JobId, func(job *manufacturing.ProductionJobView) (*manufacturing.ProductionJobView, error) {
		i, err := findWorkflow(job, ref)
		if err != nil {
			return nil, err
		}
		changed, err := change(job.Workflows[i])
		if err != nil {
			return nil, err
		}
		updated := *job
		updated.Workflows = slices.Clone(job.Workflows)
		updated.Workflows[i] = changed
		return &updated, nil
	})
}

// findWorkflow accepts a nil job, which was not found.
func findWorkflow(job *manufacturing.ProductionJobView, ref manufacturing.StepRef) (int, error) {
	if job == nil {
		return -1, manufacturing.JobNotFound{JobId: ref.JobId}
	}
	i := slices.IndexFunc(job.Workflows, func(w manufacturing.Workflow) bool { return w.Id == ref.WorkflowId })
	if i < 0 {
		return i, manufacturing.WorkflowNotFound{WorkflowId: ref.WorkflowId}
	}
	return i, nil
}

// stepsPerMachine is the number of ready and running steps that fully load one machine.
const stepsPerMachine = 4

func (s *service) CurrentCapacity(ctx context.Context) (manufacturing.CapacitySnapshot, error) {
	jobs, err := s.jobs.ListActive(ctx)
	if err != nil {
		return manufacturing.CapacitySnapshot{}, err
	}
	machines, err := s.resources.ListMachines(ctx)
	if err != nil {
		return manufacturing.CapacitySnapshot{}, err
	}
	stations := make(map[manufacturing.StationType]manufacturing.StationUtilisation, len(manufacturing.StationTypes))
	for _, t := range manufacturing.StationTypes {
		stations[t] = manufacturing.StationUtilisation{StationType: t}
	}
	for _, m := range machines {
		if m.Status == manufacturing.MachineOnline {
			u := stations[m.StationType]
			u.OnlineMachines++
			stations[m.StationType] = u
		}
	}
	for _, job := range jobs {
		for _, w := range job.Workflows {
			for _, step := range w.Steps {
				u := stations[step.StationType]
				switch step.Status {
				case manufacturing.StepInProgress:
					u.ActiveSteps++
				case manufacturing.StepReady:
					u.QueuedSteps++
				}
				stations[step.StationType] = u
			}
		}
	}

	var sum shared.Decimal
	online := int64(0)
	for t, u := range stations {
		if u.OnlineMachines == 0 {
			continue
		}
		load := shared.Dec(int64(u.ActiveSteps + u.QueuedSteps)).Div(shared.Dec(int64(u.OnlineMachines * stepsPerMachine)))
		u.UtilisationRatio = load.Min(shared.One).Round(2)
		stations[t] = u
		sum = sum.Add(u.UtilisationRatio)
		online++
	}
	snapshot := manufacturing.CapacitySnapshot{ByStation: stations, CapturedAt: shared.Now(ctx)}
	if online > 0 {
		snapshot.GlobalUtilisation = sum.Div(shared.Dec(online)).Round(2)
	}
	return snapshot, nil
}

func (s *service) CheckSpeedAvailability(ctx context.Context, r manufacturing.SpeedRequest) error {
	p, err := s.resources.FindSpeedPolicy(ctx, r.CategoryId, r.Speed)
	if p == nil || err != nil {
		return err
	}
	reason := ""
	switch {
	case !p.Enabled:
		reason = fmt.Sprintf("%s tier is disabled for this category", r.Speed)
	case p.MaxQuantity != nil && int(r.Quantity) > *p.MaxQuantity:
		reason = fmt.Sprintf("Quantity %d exceeds max %d", r.Quantity, *p.MaxQuantity)
	case p.MaxComponents != nil && r.ComponentCount > *p.MaxComponents:
		reason = fmt.Sprintf("Component count %d exceeds max %d", r.ComponentCount, *p.MaxComponents)
	case intersect(p.BlockedMaterialIds, r.MaterialIds):
		reason = "Selected material is not eligible for this speed tier"
	case intersect(p.BlockedFinishOps, r.FinishingOperations):
		reason = "Selected finishing operation cannot be rushed"
	default:
		return nil
	}
	return manufacturing.SpeedTierUnavailable{CategoryId: r.CategoryId, Speed: r.Speed, Reason: reason}
}

func intersect[T comparable](a, b []T) bool {
	return slices.ContainsFunc(a, func(x T) bool { return slices.Contains(b, x) })
}
