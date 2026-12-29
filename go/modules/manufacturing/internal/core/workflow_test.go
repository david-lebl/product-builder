package core

import (
	"slices"
	"strings"
	"testing"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var now = shared.MustInstant("2026-03-10T10:00:00Z")

func rollupSpec() manufacturing.ProductionSpec {
	return manufacturing.ProductionSpec{
		OrderId:      "ord-rollup",
		CategoryId:   "rollups",
		ProductLabel: "Roll-Up Banner 85×200",
		Quantity:     2,
		Speed:        shared.SpeedExpress,
		Components: []manufacturing.ProductionComponentSpec{
			{
				Key:                 shared.ComponentMain,
				MaterialName:        "Roll-Up PP Film 220g",
				PrintJob:            &manufacturing.ComponentPrintJob{StationKind: manufacturing.PrintLargeFormatInkjet, InkNotation: "4/0"},
				FinishingOperations: []manufacturing.FinishingOperation{manufacturing.Lamination},
			},
			{Key: shared.ComponentStand, MaterialName: "Aluminum Stand 85cm"},
		},
	}
}

var (
	operator = manufacturing.Employee{
		Id: "emp-1", Name: "Anna", IsActive: true,
		StationCapabilities: []manufacturing.StationType{manufacturing.Prepress, manufacturing.LargeFormatPrinter, manufacturing.Assembly},
	}
	packer = manufacturing.Employee{
		Id: "emp-2", Name: "Karel", IsActive: true,
		StationCapabilities: []manufacturing.StationType{manufacturing.Packaging},
	}
	printer = manufacturing.Machine{
		Id: "m-lf-1", Name: "HP Latex 800", StationType: manufacturing.LargeFormatPrinter, Status: manufacturing.MachineOnline,
	}
)

func generate(spec manufacturing.ProductionSpec) manufacturing.Workflow {
	return generateWorkflow(spec, "wf", nil, now)
}

func step(t *testing.T, w manufacturing.Workflow, id manufacturing.StepId) manufacturing.WorkflowStep {
	t.Helper()
	i, err := findStep(w, id)
	if err != nil {
		t.Fatal(err)
	}
	return w.Steps[i]
}

func must(t *testing.T) func(manufacturing.Workflow, error) manufacturing.Workflow {
	return func(w manufacturing.Workflow, err error) manufacturing.Workflow {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return w
	}
}

// plan renders each step as "station(component) after <step numbers>".
func plan(w manufacturing.Workflow) []string {
	var lines []string
	for _, s := range w.Steps {
		line := string(s.StationType)
		if s.ComponentKey != nil {
			line += "(" + string(*s.ComponentKey) + ")"
		}
		for i, d := range s.DependsOn {
			line += []string{" after ", ","}[min(i, 1)] + strings.TrimPrefix(string(d), string(w.Id)+"-")
		}
		lines = append(lines, line)
	}
	return lines
}

func TestUnprintedHardwareGoesStraightToAssembly(t *testing.T) {
	w := generate(rollupSpec())
	testkit.Equal(t, []string{
		"Prepress",
		"LargeFormatPrinter(main) after 1",
		"Laminator(main) after 2",
		"Assembly(stand)",
		"QualityControl after 3,4",
		"Packaging after 5",
	}, plan(w))
	testkit.Equal(t, manufacturing.PriorityRush, w.Priority)
	testkit.Equal(t, manufacturing.WorkflowPending, w.Status)
	var ready []manufacturing.StepId
	for _, s := range w.ReadySteps() {
		ready = append(ready, s.Id)
	}
	testkit.Equal(t, []manufacturing.StepId{"wf-1", "wf-4"}, ready)
	testkit.Equal(t, "Print main (Roll-Up PP Film 220g, 4/0)", w.Steps[1].Notes)
	testkit.Equal(t, "Prepare/assemble hardware stand (Aluminum Stand 85cm)", w.Steps[3].Notes)
}

func TestHardwareOnlyProductsHaveNoPrepress(t *testing.T) {
	spec := rollupSpec()
	spec.Components = spec.Components[1:]
	testkit.Equal(t, []string{"Assembly(stand)", "QualityControl after 1", "Packaging after 2"}, plan(generate(spec)))
}

func TestFinishingStepsFollowTheShopFloorOrder(t *testing.T) {
	spec := rollupSpec()
	spec.HasFolding = true
	spec.BindingLabel = shared.Ptr("Saddle stitch")
	allOperations := slices.Clone(manufacturing.FinishingOperations)
	slices.Reverse(allOperations)
	spec.Components = []manufacturing.ProductionComponentSpec{
		{
			Key:                 shared.ComponentCover,
			PrintJob:            &manufacturing.ComponentPrintJob{StationKind: manufacturing.PrintOffset},
			FinishingOperations: allOperations,
		},
		{
			Key:      shared.ComponentBody,
			PrintJob: &manufacturing.ComponentPrintJob{StationKind: manufacturing.PrintSublimation, RequiresGuillotineCut: true},
		},
	}
	w := generate(spec)
	testkit.Equal(t, []string{
		"Prepress",
		"OffsetPress(cover) after 1",
		"Laminator(cover) after 2",
		"UVCoater(cover) after 3",
		"EmbossingFoil(cover) after 4",
		"Embroidery(cover) after 5",
		"Cutter(cover) after 6",
		"Folder(cover) after 7",
		"LargeFormatFinishing(cover) after 8",
		"GarmentPrinter(body) after 1",
		"Cutter(body) after 10",
		"Folder(body) after 11",
		"Binder after 9,12",
		"QualityControl after 13",
		"Packaging after 14",
	}, plan(w))
	testkit.Equal(t, "Bind: Saddle stitch", w.Steps[12].Notes)
}

func TestCustomerInstructionsAppearOnThePrepressStep(t *testing.T) {
	spec := rollupSpec()
	testkit.Equal(t, "Prepress for Roll-Up Banner 85×200", generate(spec).Steps[0].Notes)
	spec.CustomerInstructions = shared.Ptr("Logo side is the front")
	testkit.Equal(t, "Prepress for Roll-Up Banner 85×200 · Customer instructions: Logo side is the front",
		generate(spec).Steps[0].Notes)
}

func TestClaimingChecksStepEmployeeAndMachine(t *testing.T) {
	ready := generate(rollupSpec())
	ready.Steps[1].Status = manufacturing.StepReady
	retired, inMaintenance, cutter := operator, printer, printer
	retired.IsActive = false
	inMaintenance.Status = manufacturing.MachineMaintenance
	cutter.StationType = manufacturing.Cutter

	for name, c := range map[string]struct {
		step     manufacturing.StepId
		employee manufacturing.Employee
		machine  *manufacturing.Machine
		want     error
	}{
		"unknown step":     {"nope", operator, nil, manufacturing.StepNotFound{StepId: "nope"}},
		"waiting step":     {"wf-3", operator, nil, manufacturing.StepNotReady{StepId: "wf-3", ActualStatus: manufacturing.StepWaiting}},
		"inactive":         {"wf-2", retired, nil, manufacturing.EmployeeInactive{EmployeeId: "emp-1"}},
		"not qualified":    {"wf-2", packer, nil, manufacturing.EmployeeNotCapable{EmployeeId: "emp-2", StationType: manufacturing.LargeFormatPrinter}},
		"machine down":     {"wf-2", operator, &inMaintenance, manufacturing.MachineUnavailable{MachineId: "m-lf-1", Status: manufacturing.MachineMaintenance}},
		"wrong machine":    {"wf-2", operator, &cutter, manufacturing.MachineStationMismatch{MachineId: "m-lf-1", Expected: manufacturing.LargeFormatPrinter, Actual: manufacturing.Cutter}},
		"with machine":     {"wf-2", operator, &printer, nil},
		"without machine":  {"wf-2", operator, nil, nil},
		"independent step": {"wf-4", operator, nil, nil},
	} {
		w, err := claimStep(ready, c.step, c.employee, c.machine, now)
		if err != c.want {
			t.Errorf("%s: got %v, want %v", name, err, c.want)
		}
		if err == nil {
			claimed := step(t, w, c.step)
			testkit.Equal(t, manufacturing.StepInProgress, claimed.Status)
			testkit.Equal(t, &c.employee.Id, claimed.AssignedTo)
			testkit.Equal(t, &now, claimed.StartedAt)
			testkit.Equal(t, c.machine != nil, claimed.AssignedMachine != nil)
			testkit.Equal(t, manufacturing.WorkflowInProgress, w.Status)
		}
	}
}

func TestCompletingAStepReadiesTheNextOne(t *testing.T) {
	w := generate(rollupSpec())
	if _, err := completeStep(w, "wf-1", "", now); err != (manufacturing.StepNotInProgress{StepId: "wf-1", ActualStatus: manufacturing.StepReady}) {
		t.Errorf("completed an unclaimed step: %v", err)
	}
	claimed := must(t)(claimStep(w, "wf-1", operator, nil, now))
	done := must(t)(completeStep(claimed, "wf-1", "Preflight OK", now))
	testkit.Equal(t, manufacturing.StepCompleted, done.Steps[0].Status)
	testkit.Equal(t, manufacturing.StepInProgress, claimed.Steps[0].Status) // the input is left alone
	testkit.Equal(t, "Preflight OK", done.Steps[0].Notes)
	testkit.Equal(t, manufacturing.StepReady, done.Steps[1].Status)
	testkit.Equal(t, manufacturing.StepWaiting, done.Steps[2].Status)
	testkit.Equal(t, manufacturing.WorkflowInProgress, done.Status)
	// Quality control waits for both components.
	assembled := must(t)(completeStep(must(t)(claimStep(done, "wf-4", operator, nil, now)), "wf-4", "", now))
	testkit.Equal(t, w.Steps[3].Notes, assembled.Steps[3].Notes)
	testkit.Equal(t, manufacturing.StepWaiting, assembled.Steps[4].Status)

	testkit.Equal(t, generate(rollupSpec()), w)
}

func TestReworkTakesThePlaceOfTheFailedStep(t *testing.T) {
	w := generate(rollupSpec())
	w = must(t)(completeStep(must(t)(claimStep(w, "wf-1", operator, nil, now)), "wf-1", "", now))
	if _, err := failAndScheduleRework(w, "wf-2", "x"); err != (manufacturing.StepNotInProgress{StepId: "wf-2", ActualStatus: manufacturing.StepReady}) {
		t.Errorf("failed an unclaimed step: %v", err)
	}
	running := must(t)(claimStep(w, "wf-2", operator, &printer, now))
	failed := must(t)(failAndScheduleRework(running, "wf-2", "Head strike banding"))

	testkit.Equal(t, manufacturing.WorkflowOnHold, failed.Status)
	testkit.Equal(t, manufacturing.StepFailed, step(t, failed, "wf-2").Status)
	testkit.Equal(t, "Head strike banding", step(t, failed, "wf-2").Notes)
	testkit.Equal(t, manufacturing.WorkflowStep{
		Id:           "wf-2-rework-7",
		StationType:  manufacturing.LargeFormatPrinter,
		ComponentKey: shared.Ptr(shared.ComponentMain),
		DependsOn:    []manufacturing.StepId{"wf-1"},
		Status:       manufacturing.StepReady,
		Notes:        "Rework for wf-2: Head strike banding",
		IsRework:     true,
	}, step(t, failed, "wf-2-rework-7"))
	testkit.Equal(t, []manufacturing.StepId{"wf-2-rework-7"}, step(t, failed, "wf-3").DependsOn)
	testkit.Equal(t, []manufacturing.StepId{"wf-2"}, step(t, running, "wf-3").DependsOn)

	redone := must(t)(claimStep(failed, "wf-2-rework-7", operator, &printer, now))
	redone = must(t)(completeStep(redone, "wf-2-rework-7", "", now))
	testkit.Equal(t, manufacturing.StepReady, step(t, redone, "wf-3").Status)
}
