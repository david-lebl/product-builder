package memory_test

import (
	"context"
	"fmt"
	"sync"
	"sync/atomic"
	"testing"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/manufacturing/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var start = shared.MustInstant("2026-03-10T10:00:00Z")

func flyers() manufacturing.ProductionSpec {
	return manufacturing.ProductionSpec{
		OrderId: "ord-1", CategoryId: "flyers", ProductLabel: "Flyers", Quantity: 100, Speed: shared.SpeedStandard,
		Components: []manufacturing.ProductionComponentSpec{{
			Key: shared.ComponentMain, MaterialName: "Silk 150g",
			PrintJob: &manufacturing.ComponentPrintJob{StationKind: manufacturing.PrintDigital, InkNotation: "4/4"},
		}},
	}
}

func newService(t *testing.T) (context.Context, manufacturing.Service, *shared.Recorder) {
	ctx, _ := shared.WithManualClock(t.Context(), start)
	machine := func(id string, station manufacturing.StationType, status manufacturing.MachineStatus) manufacturing.Machine {
		return manufacturing.Machine{Id: shared.MachineId(id), Name: "M", StationType: station, Status: status}
	}
	bus := shared.NewEventBus()
	return ctx, memory.New(bus, memory.Resources{
		Employees: []manufacturing.Employee{{Id: "emp-all", Name: "Eva", IsActive: true, StationCapabilities: manufacturing.StationTypes}},
		Machines: []manufacturing.Machine{
			machine("m-pre", manufacturing.Prepress, manufacturing.MachineOnline),
			machine("m-dig", manufacturing.DigitalPrinter, manufacturing.MachineOnline),
			machine("m-cut", manufacturing.Cutter, manufacturing.MachineOffline),
		},
		Policies: []manufacturing.SpeedAvailabilityPolicy{
			{CategoryId: "flyers", Speed: shared.SpeedEconomy},
			{
				CategoryId: "flyers", Speed: shared.SpeedExpress, Enabled: true,
				MaxQuantity: shared.Ptr(500), MaxComponents: shared.Ptr(1),
				BlockedMaterialIds: []shared.MaterialId{"mat-kraft"},
				BlockedFinishOps:   []manufacturing.FinishingOperation{manufacturing.Lamination},
			},
		},
	}), bus.Record()
}

func createJob(t *testing.T, ctx context.Context, s manufacturing.Service, id shared.JobId, specs ...manufacturing.ProductionSpec) *manufacturing.ProductionJobView {
	t.Helper()
	job, err := s.CreateJob(ctx, id, specs, nil)
	if err != nil {
		t.Fatal(err)
	}
	return job
}

func TestAJobRunsToCompletion(t *testing.T) {
	ctx, s, events := newService(t)
	job := createJob(t, ctx, s, "job", flyers(), flyers())
	testkit.Equal(t, []shared.DomainEvent{
		manufacturing.ProductionJobCreated{JobId: "job", OrderId: "ord-1", WorkflowCount: 2, At: start},
	}, events.Drain())
	testkit.Equal(t, manufacturing.PriorityNormal, job.Priority)
	testkit.Equal(t, manufacturing.FulfilmentChecklist{TotalLineCount: 2}, job.Fulfilment)

	for i, w := range job.Workflows {
		testkit.Equal(t, manufacturing.WorkflowId(fmt.Sprintf("job-wf-%d", i)), w.Id)
		for _, step := range w.Steps {
			if n := len(shared.DrainOf[manufacturing.ProductionJobCompleted](events)); n != 0 {
				t.Fatalf("job completed before step %s", step.Id)
			}
			ref := manufacturing.StepRef{JobId: "job", WorkflowId: w.Id, StepId: step.Id}
			if _, err := s.ClaimStep(ctx, ref, "emp-all", nil); err != nil {
				t.Fatal(err)
			}
			done, err := s.CompleteStep(ctx, ref, "")
			if err != nil {
				t.Fatal(err)
			}
			job = done
		}
		testkit.Equal(t, manufacturing.WorkflowCompleted, job.Workflows[i].Status)
	}
	testkit.Equal(t, []shared.DomainEvent{
		manufacturing.WorkflowStepCompleted{JobId: "job", WorkflowId: "job-wf-1", StepId: "job-wf-1-4", StationType: manufacturing.Packaging, At: start},
		manufacturing.ProductionJobCompleted{JobId: "job", OrderId: "ord-1", At: start},
	}, events.Drain())
}

func TestLookupFailuresAreReportedFromTheJobDown(t *testing.T) {
	ctx, s, _ := newService(t)
	createJob(t, ctx, s, "job", flyers())
	ref := manufacturing.StepRef{JobId: "job", WorkflowId: "job-wf-0", StepId: "job-wf-0-1"}
	nobody, nothing := shared.EmployeeId("nobody"), shared.Ptr(shared.MachineId("nothing"))
	claim := func(ref manufacturing.StepRef, e shared.EmployeeId, m *shared.MachineId, want error) {
		t.Helper()
		if _, err := s.ClaimStep(ctx, ref, e, m); err != want {
			t.Errorf("got %v, want %v", err, want)
		}
	}
	claim(manufacturing.StepRef{JobId: "x"}, nobody, nothing, manufacturing.JobNotFound{JobId: "x"})
	claim(manufacturing.StepRef{JobId: "job", WorkflowId: "x"}, nobody, nothing, manufacturing.WorkflowNotFound{WorkflowId: "x"})
	claim(ref, nobody, nothing, manufacturing.EmployeeInactive{EmployeeId: nobody})
	claim(ref, "emp-all", nothing, manufacturing.MachineUnavailable{MachineId: "nothing", Status: manufacturing.MachineOffline})
	if _, err := s.CompleteStep(ctx, manufacturing.StepRef{JobId: "x"}, ""); err != (manufacturing.JobNotFound{JobId: "x"}) {
		t.Error(err)
	}
	if _, err := s.FailStepAndScheduleRework(ctx, ref, "r"); err != (manufacturing.StepNotInProgress{StepId: ref.StepId, ActualStatus: manufacturing.StepReady}) {
		t.Error(err)
	}
}

func TestOnlyOneEmployeeGetsAStep(t *testing.T) {
	ctx, s, _ := newService(t)
	createJob(t, ctx, s, "job", flyers())
	var claimed atomic.Int32
	var wg sync.WaitGroup
	for range 20 {
		wg.Go(func() {
			if _, err := s.ClaimStep(ctx, manufacturing.StepRef{JobId: "job", WorkflowId: "job-wf-0", StepId: "job-wf-0-1"}, "emp-all", nil); err == nil {
				claimed.Add(1)
			}
		})
	}
	wg.Wait()
	testkit.Equal(t, int32(1), claimed.Load())
}

func TestCapacity(t *testing.T) {
	ctx, s, _ := newService(t)
	check := func(global string, want map[manufacturing.StationType]string) {
		t.Helper()
		c, err := s.CurrentCapacity(ctx)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, global, c.GlobalUtilisation.String())
		testkit.Equal(t, len(manufacturing.StationTypes), len(c.ByStation))
		for station, load := range want {
			u := c.ByStation[station]
			testkit.Equal(t, load, fmt.Sprintf("%d+%d on %d: %s", u.ActiveSteps, u.QueuedSteps, u.OnlineMachines, u.UtilisationRatio))
		}
	}
	check("0.00", map[manufacturing.StationType]string{manufacturing.Cutter: "0+0 on 0: 0"})
	for i := range 5 {
		createJob(t, ctx, s, shared.JobId(fmt.Sprintf("job-%d", i)), flyers())
	}
	check("0.50", map[manufacturing.StationType]string{
		manufacturing.Prepress:       "0+5 on 1: 1.00",
		manufacturing.DigitalPrinter: "0+0 on 1: 0.00",
	})
	ref := manufacturing.StepRef{JobId: "job-0", WorkflowId: "job-0-wf-0", StepId: "job-0-wf-0-1"}
	if _, err := s.ClaimStep(ctx, ref, "emp-all", nil); err != nil {
		t.Fatal(err)
	}
	check("0.50", map[manufacturing.StationType]string{manufacturing.Prepress: "1+4 on 1: 1.00"})
	if _, err := s.CompleteStep(ctx, ref, ""); err != nil {
		t.Fatal(err)
	}
	check("0.63", map[manufacturing.StationType]string{ // (1.00 + 0.25) / 2, rounded half up
		manufacturing.Prepress:       "0+4 on 1: 1.00",
		manufacturing.DigitalPrinter: "0+1 on 1: 0.25",
	})
}

func TestSpeedAvailability(t *testing.T) {
	ctx, s, _ := newService(t)
	kraft := []shared.MaterialId{"mat-x", "mat-kraft"}
	laminated := []manufacturing.FinishingOperation{manufacturing.Lamination}
	for _, c := range []struct {
		request manufacturing.SpeedRequest
		reason  string
	}{
		{manufacturing.SpeedRequest{Speed: shared.SpeedStandard, Quantity: 99_999, ComponentCount: 9}, ""},
		{manufacturing.SpeedRequest{Speed: shared.SpeedEconomy, Quantity: 1, ComponentCount: 1}, "Economy tier is disabled for this category"},
		{manufacturing.SpeedRequest{Speed: shared.SpeedExpress, Quantity: 501, ComponentCount: 9}, "Quantity 501 exceeds max 500"},
		{manufacturing.SpeedRequest{Speed: shared.SpeedExpress, Quantity: 500, ComponentCount: 2, MaterialIds: kraft}, "Component count 2 exceeds max 1"},
		{manufacturing.SpeedRequest{Speed: shared.SpeedExpress, Quantity: 500, ComponentCount: 1, MaterialIds: kraft, FinishingOperations: laminated}, "Selected material is not eligible for this speed tier"},
		{manufacturing.SpeedRequest{Speed: shared.SpeedExpress, Quantity: 500, ComponentCount: 1, FinishingOperations: laminated}, "Selected finishing operation cannot be rushed"},
		{manufacturing.SpeedRequest{Speed: shared.SpeedExpress, Quantity: 500, ComponentCount: 1}, ""},
	} {
		c.request.CategoryId = "flyers"
		var want error
		if c.reason != "" {
			want = manufacturing.SpeedTierUnavailable{CategoryId: "flyers", Speed: c.request.Speed, Reason: c.reason}
		}
		if err := s.CheckSpeedAvailability(ctx, c.request); err != want {
			t.Errorf("got %v, want %v", err, want)
		}
	}
}
