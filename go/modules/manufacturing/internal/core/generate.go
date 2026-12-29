package core

import (
	"fmt"
	"slices"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/shared"
)

// planner collects the steps of a workflow and numbers them in creation order.
type planner struct {
	workflow manufacturing.WorkflowId
	steps    []manufacturing.WorkflowStep
}

// add appends a step, ready when it depends on nothing, and returns its id.
func (p *planner) add(station manufacturing.StationType, component *shared.ComponentKey, notes string, dependsOn ...manufacturing.StepId) manufacturing.StepId {
	status := manufacturing.StepReady
	if len(dependsOn) > 0 {
		status = manufacturing.StepWaiting
	}
	id := manufacturing.StepId(fmt.Sprintf("%s-%d", p.workflow, len(p.steps)+1))
	p.steps = append(p.steps, manufacturing.WorkflowStep{
		Id:           id,
		StationType:  station,
		ComponentKey: component,
		DependsOn:    dependsOn,
		Status:       status,
		Notes:        notes,
	})
	return id
}

// generateWorkflow plans prepress, the steps of each component, binding, quality control and packaging. Without a
// printed component there is no prepress.
func generateWorkflow(spec manufacturing.ProductionSpec, id manufacturing.WorkflowId, deadline *shared.Instant, now shared.Instant) manufacturing.Workflow {
	p := &planner{workflow: id}
	var prepress []manufacturing.StepId
	if slices.ContainsFunc(spec.Components, func(c manufacturing.ProductionComponentSpec) bool { return c.PrintJob != nil }) {
		notes := "Prepress for " + spec.ProductLabel
		if spec.CustomerInstructions != nil {
			notes += " · Customer instructions: " + *spec.CustomerInstructions
		}
		prepress = append(prepress, p.add(manufacturing.Prepress, nil, notes))
	}

	var finished []manufacturing.StepId // the last step of every component
	for _, c := range spec.Components {
		if c.PrintJob == nil {
			finished = append(finished, p.add(manufacturing.Assembly, &c.Key,
				fmt.Sprintf("Prepare/assemble hardware %s (%s)", c.Key, c.MaterialName)))
		} else {
			finished = append(finished, p.addPrinted(c, spec.HasFolding, prepress))
		}
	}
	if spec.BindingLabel != nil {
		finished = []manufacturing.StepId{p.add(manufacturing.Binder, nil, "Bind: "+*spec.BindingLabel, finished...)}
	}
	inspected := p.add(manufacturing.QualityControl, nil, "Final quality inspection", finished...)
	p.add(manufacturing.Packaging, nil, "Package and prepare for dispatch", inspected)

	return manufacturing.Workflow{
		Id:             id,
		OrderId:        spec.OrderId,
		OrderLineIndex: spec.OrderLineIndex,
		Steps:          p.steps,
		Status:         manufacturing.WorkflowPending,
		Priority:       manufacturing.PriorityOf(spec.Speed),
		Deadline:       deadline,
		CreatedAt:      now,
	}
}

// addPrinted chains the steps of a printed component and returns the last one.
func (p *planner) addPrinted(c manufacturing.ProductionComponentSpec, folded bool, prepress []manufacturing.StepId) manufacturing.StepId {
	has := func(op manufacturing.FinishingOperation) bool { return slices.Contains(c.FinishingOperations, op) }
	last := p.add(printStation(c.PrintJob.StationKind), &c.Key,
		fmt.Sprintf("Print %s (%s, %s)", c.Key, c.MaterialName, c.PrintJob.InkNotation), prepress...)
	for _, s := range []struct {
		needed  bool
		station manufacturing.StationType
		verb    string
	}{
		{has(manufacturing.Lamination), manufacturing.Laminator, "Laminate"},
		{has(manufacturing.UVOrAqueousCoating), manufacturing.UVCoater, "Coat"},
		{has(manufacturing.EmbossingOrFoil), manufacturing.EmbossingFoil, "Emboss/Foil"},
		{has(manufacturing.EmbroideryStitching), manufacturing.Embroidery, "Embroider"},
		{c.PrintJob.RequiresGuillotineCut || has(manufacturing.DieOrContourCut), manufacturing.Cutter, "Cut"},
		{folded || has(manufacturing.ScoringOrPerforation), manufacturing.Folder, "Fold/Score"},
		{has(manufacturing.LargeFormatHardware), manufacturing.LargeFormatFinishing, "Large-format finishing"},
	} {
		if s.needed {
			last = p.add(s.station, &c.Key, s.verb+" "+string(c.Key), last)
		}
	}
	return last
}

func printStation(kind manufacturing.PrintStationKind) manufacturing.StationType {
	switch kind {
	case manufacturing.PrintDigital:
		return manufacturing.DigitalPrinter
	case manufacturing.PrintOffset:
		return manufacturing.OffsetPress
	case manufacturing.PrintLetterpress:
		return manufacturing.Letterpress
	case manufacturing.PrintLargeFormatInkjet:
		return manufacturing.LargeFormatPrinter
	case manufacturing.PrintScreenPrint:
		return manufacturing.ScreenPrinter
	case manufacturing.PrintDTG, manufacturing.PrintSublimation:
		return manufacturing.GarmentPrinter
	}
	panic("unknown print station kind " + string(kind))
}
