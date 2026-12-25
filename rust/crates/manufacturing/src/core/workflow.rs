//! Scala `WorkflowGenerator` (pure DAG generator) and `WorkflowEngine` (pure DAG state transitions).

use std::collections::BTreeSet;

use mp_shared::{Instant, NonEmptyString, NonEmptyVec};

use crate::model::*;

/// Pure DAG workflow generator.
///
/// Fixes the legacy bug where unprinted hardware components (e.g. Roll-Up Stand) generated Printing and Cutting
/// steps: only components with a `print_job` enter Prepress/Print/Cut; hardware-only components route directly to
/// Assembly!
pub(crate) struct WorkflowGenerator;

struct StepIdGen {
    prefix: String,
    seq: u32,
}

impl StepIdGen {
    fn next(&mut self) -> StepId {
        self.seq += 1;
        StepId::unchecked(format!("{}-{}", self.prefix, self.seq))
    }
}

fn step(
    id: StepId,
    station: StationType,
    component_key: Option<mp_shared::ComponentKey>,
    depends_on: BTreeSet<StepId>,
    notes: String,
) -> WorkflowStep {
    let status = if depends_on.is_empty() {
        StepStatus::Ready
    } else {
        StepStatus::Waiting
    };
    WorkflowStep {
        notes,
        ..WorkflowStep::new(id, station, component_key, depends_on, status)
    }
}

impl WorkflowGenerator {
    pub fn generate(
        spec: &ProductionSpec,
        workflow_id: WorkflowId,
        deadline: Option<Instant>,
        now: Instant,
    ) -> Workflow {
        let mut ids = StepIdGen {
            prefix: workflow_id.value().to_string(),
            seq: 0,
        };
        let has_any_printable = spec.components.iter().any(|c| c.print_job.is_some());

        let prepress = has_any_printable.then(|| {
            let instructions = spec
                .customer_instructions
                .as_ref()
                .map(|i| format!(" · Customer instructions: {i}"))
                .unwrap_or_default();
            step(
                ids.next(),
                StationType::Prepress,
                None,
                BTreeSet::new(),
                format!("Prepress for {}{instructions}", spec.product_label),
            )
        });

        let mut comp_steps = Vec::new();
        let mut terminal_ids = BTreeSet::new();
        for comp in spec.components.iter() {
            let steps = Self::component_steps(
                &mut ids,
                comp,
                prepress.as_ref().map(|p| &p.id),
                spec.has_folding,
            );
            if let Some(last) = steps.last() {
                terminal_ids.insert(last.id.clone());
            }
            comp_steps.extend(steps);
        }

        let binding = spec.binding_label.as_ref().map(|label| {
            step(
                ids.next(),
                StationType::Binder,
                None,
                terminal_ids.clone(),
                format!("Bind: {label}"),
            )
        });

        let before_qc = binding
            .as_ref()
            .map(|b| BTreeSet::from([b.id.clone()]))
            .unwrap_or(terminal_ids);
        let qc = step(
            ids.next(),
            StationType::QualityControl,
            None,
            before_qc,
            "Final quality inspection".to_string(),
        );
        let pack = WorkflowStep {
            notes: "Package and prepare for dispatch".to_string(),
            ..WorkflowStep::new(
                ids.next(),
                StationType::Packaging,
                None,
                BTreeSet::from([qc.id.clone()]),
                StepStatus::Waiting,
            )
        };

        let mut all: Vec<WorkflowStep> = prepress.into_iter().collect();
        all.extend(comp_steps);
        all.extend(binding);
        all.push(qc);
        all.push(pack);
        Workflow {
            id: workflow_id,
            order_id: spec.order_id.clone(),
            order_line_index: spec.order_line_index,
            steps: NonEmptyVec::from_vec(all).expect("QC and packaging steps always exist"),
            status: WorkflowStatus::Pending,
            priority: Priority::from_speed(spec.speed),
            deadline,
            created_at: now,
        }
    }

    fn component_steps(
        ids: &mut StepIdGen,
        comp: &ProductionComponentSpec,
        prepress_id: Option<&StepId>,
        has_folding: bool,
    ) -> Vec<WorkflowStep> {
        let key = comp.key.value();
        let mut steps: Vec<WorkflowStep> = Vec::new();
        let mut append = |steps: &mut Vec<WorkflowStep>, station, note: String, deps| {
            steps.push(step(
                ids.next(),
                station,
                Some(comp.key.clone()),
                deps,
                note,
            ));
        };
        let after_last = |steps: &Vec<WorkflowStep>| -> BTreeSet<StepId> {
            steps.last().map(|s| s.id.clone()).into_iter().collect()
        };
        let has = |op: FinishingOperation| comp.finishing_operations.contains(&op);

        match &comp.print_job {
            Some(pj) => {
                let print_station = match pj.station_kind {
                    PrintStationKind::Digital => StationType::DigitalPrinter,
                    PrintStationKind::Offset => StationType::OffsetPress,
                    PrintStationKind::Letterpress => StationType::Letterpress,
                    PrintStationKind::LargeFormatInkjet => StationType::LargeFormatPrinter,
                    PrintStationKind::ScreenPrint => StationType::ScreenPrinter,
                    PrintStationKind::DTG => StationType::GarmentPrinter,
                    PrintStationKind::Sublimation => StationType::GarmentPrinter,
                };
                append(
                    &mut steps,
                    print_station,
                    format!("Print {key} ({}, {})", comp.material_name, pj.ink_notation),
                    prepress_id.cloned().into_iter().collect(),
                );
                let chain: [(bool, StationType, String); 7] = [
                    (
                        has(FinishingOperation::Lamination),
                        StationType::Laminator,
                        format!("Laminate {key}"),
                    ),
                    (
                        has(FinishingOperation::UVOrAqueousCoating),
                        StationType::UVCoater,
                        format!("Coat {key}"),
                    ),
                    (
                        has(FinishingOperation::EmbossingOrFoil),
                        StationType::EmbossingFoil,
                        format!("Emboss/Foil {key}"),
                    ),
                    (
                        has(FinishingOperation::Embroidery),
                        StationType::Embroidery,
                        format!("Embroider {key}"),
                    ),
                    (
                        pj.requires_guillotine_cut || has(FinishingOperation::DieOrContourCut),
                        StationType::Cutter,
                        format!("Cut {key}"),
                    ),
                    (
                        has_folding || has(FinishingOperation::ScoringOrPerforation),
                        StationType::Folder,
                        format!("Fold/Score {key}"),
                    ),
                    (
                        has(FinishingOperation::LargeFormatHardware),
                        StationType::LargeFormatFinishing,
                        format!("Large-format finishing {key}"),
                    ),
                ];
                for (applies, station, note) in chain {
                    if applies {
                        let deps = after_last(&steps);
                        append(&mut steps, station, note, deps);
                    }
                }
            }
            None => {
                // Unprinted hardware component (e.g. Roll-Up Stand, Gift Box) — NO print or cut steps!
                append(
                    &mut steps,
                    StationType::Assembly,
                    format!("Prepare/assemble hardware {key} ({})", comp.material_name),
                    BTreeSet::new(),
                );
            }
        }
        steps
    }
}

/// Pure DAG state transition engine for workflows.
pub(crate) struct WorkflowEngine;

fn find_step<'a>(
    wf: &'a Workflow,
    step_id: &StepId,
) -> Result<&'a WorkflowStep, ManufacturingError> {
    wf.steps
        .iter()
        .find(|s| &s.id == step_id)
        .ok_or_else(|| ManufacturingError::StepNotFound {
            step_id: step_id.clone(),
        })
}

fn require_in_progress(step: &WorkflowStep) -> Result<(), ManufacturingError> {
    if step.status == StepStatus::InProgress {
        Ok(())
    } else {
        Err(ManufacturingError::StepNotInProgress {
            step_id: step.id.clone(),
            actual_status: step.status,
        })
    }
}

impl WorkflowEngine {
    pub fn claim_step(
        wf: &Workflow,
        step_id: &StepId,
        employee: &Employee,
        machine: Option<&Machine>,
        now: Instant,
    ) -> Result<Workflow, ManufacturingError> {
        let step = find_step(wf, step_id)?;
        if step.status != StepStatus::Ready {
            return Err(ManufacturingError::StepNotReady {
                step_id: step_id.clone(),
                actual_status: step.status,
            });
        }
        if !employee.is_active {
            return Err(ManufacturingError::EmployeeInactive {
                employee_id: employee.id.clone(),
            });
        }
        if !employee.station_capabilities.contains(&step.station_type) {
            return Err(ManufacturingError::EmployeeNotCapable {
                employee_id: employee.id.clone(),
                station_type: step.station_type,
            });
        }
        if let Some(m) = machine {
            if m.status != MachineStatus::Online {
                return Err(ManufacturingError::MachineUnavailable {
                    machine_id: m.id.clone(),
                    status: m.status,
                });
            }
            if m.station_type != step.station_type {
                return Err(ManufacturingError::MachineStationMismatch {
                    machine_id: m.id.clone(),
                    expected: step.station_type,
                    actual: m.station_type,
                });
            }
        }
        let steps = wf.steps.clone().map(|s| {
            if &s.id == step_id {
                WorkflowStep {
                    status: StepStatus::InProgress,
                    assigned_to: Some(employee.id.clone()),
                    assigned_machine: machine.map(|m| m.id.clone()),
                    started_at: Some(now),
                    ..s
                }
            } else {
                s
            }
        });
        Ok(Workflow {
            status: derive_workflow_status(&steps),
            steps,
            ..wf.clone()
        })
    }

    pub fn complete_step(
        wf: &Workflow,
        step_id: &StepId,
        notes: &str,
        now: Instant,
    ) -> Result<Workflow, ManufacturingError> {
        require_in_progress(find_step(wf, step_id)?)?;
        let marked = wf.steps.clone().map(|s| {
            if &s.id == step_id {
                WorkflowStep {
                    status: StepStatus::Completed,
                    completed_at: Some(now),
                    notes: if notes.is_empty() {
                        s.notes.clone()
                    } else {
                        notes.to_string()
                    },
                    ..s
                }
            } else {
                s
            }
        });
        let steps = unlock_ready_steps(marked);
        Ok(Workflow {
            status: derive_workflow_status(&steps),
            steps,
            ..wf.clone()
        })
    }

    pub fn fail_and_schedule_rework(
        wf: &Workflow,
        step_id: &StepId,
        reason: &NonEmptyString,
    ) -> Result<Workflow, ManufacturingError> {
        let step = find_step(wf, step_id)?;
        require_in_progress(step)?;
        let rework_id =
            StepId::unchecked(format!("{}-rework-{}", step.id.value(), wf.steps.len() + 1));
        let rework = WorkflowStep {
            notes: format!("Rework for {}: {}", step.id.value(), reason.value()),
            is_rework: true,
            ..WorkflowStep::new(
                rework_id.clone(),
                step.station_type,
                step.component_key.clone(),
                step.depends_on.clone(),
                StepStatus::Ready,
            )
        };
        // Re-wire downstream steps that depended on the failed step to depend on the rework step instead
        let mut steps = wf.steps.clone().map(|s| {
            if &s.id == step_id {
                WorkflowStep {
                    status: StepStatus::Failed,
                    notes: reason.value().to_string(),
                    ..s
                }
            } else if s.depends_on.contains(step_id) {
                let mut depends_on = s.depends_on.clone();
                depends_on.remove(step_id);
                depends_on.insert(rework_id.clone());
                WorkflowStep { depends_on, ..s }
            } else {
                s
            }
        });
        steps.push(rework);
        Ok(Workflow {
            steps,
            status: WorkflowStatus::OnHold,
            ..wf.clone()
        })
    }
}

fn unlock_ready_steps(steps: NonEmptyVec<WorkflowStep>) -> NonEmptyVec<WorkflowStep> {
    let done: BTreeSet<StepId> = steps
        .iter()
        .filter(|s| matches!(s.status, StepStatus::Completed | StepStatus::Skipped))
        .map(|s| s.id.clone())
        .collect();
    steps.map(|s| {
        if s.status == StepStatus::Waiting && s.depends_on.is_subset(&done) {
            WorkflowStep {
                status: StepStatus::Ready,
                ..s
            }
        } else {
            s
        }
    })
}

fn derive_workflow_status(steps: &[WorkflowStep]) -> WorkflowStatus {
    if steps
        .iter()
        .all(|s| matches!(s.status, StepStatus::Completed | StepStatus::Skipped))
    {
        WorkflowStatus::Completed
    } else if steps
        .iter()
        .any(|s| matches!(s.status, StepStatus::InProgress | StepStatus::Completed))
    {
        WorkflowStatus::InProgress
    } else if steps.iter().any(|s| s.status == StepStatus::Failed) {
        WorkflowStatus::OnHold
    } else {
        WorkflowStatus::Pending
    }
}
