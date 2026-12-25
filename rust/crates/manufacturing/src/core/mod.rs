//! Scala `core/ManufacturingCore.scala`: the workflow generator & engine, the `ProductionJob` aggregate, the
//! repository ports and `ManufacturingServiceLive`.

pub(crate) mod workflow;

#[cfg(test)]
mod tests;

use std::collections::BTreeSet;
use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::Decimal;

use mp_shared::decimal::{div, round_half_up};
use mp_shared::{
    CategoryId, EmployeeId, EventBus, Instant, JobId, MachineId, ManufacturingSpeed, MaterialId,
    NonEmptyString, NonEmptyVec, OrderId, Quantity, time,
};

use crate::model::*;
pub(crate) use workflow::{WorkflowEngine, WorkflowGenerator};

// ── Internal Aggregate, Ports & Live Service ─────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct ProductionJob {
    pub id: JobId,
    pub order_id: OrderId,
    pub speed: ManufacturingSpeed,
    pub priority: Priority,
    pub workflows: NonEmptyVec<Workflow>,
    pub fulfilment: FulfilmentChecklist,
    pub deadline: Option<Instant>,
    pub created_at: Instant,
}

impl ProductionJob {
    pub fn is_all_workflows_completed(&self) -> bool {
        self.workflows
            .iter()
            .all(|w| w.status == WorkflowStatus::Completed)
    }

    pub fn to_view(&self) -> ProductionJobView {
        ProductionJobView {
            id: self.id.clone(),
            order_id: self.order_id.clone(),
            speed: self.speed,
            priority: self.priority,
            workflows: self.workflows.clone(),
            fulfilment: self.fulfilment.clone(),
            deadline: self.deadline,
            created_at: self.created_at,
        }
    }

    fn with_workflow(&self, updated: Workflow) -> ProductionJob {
        let workflows = self.workflows.clone().map(|w| {
            if w.id == updated.id {
                updated.clone()
            } else {
                w
            }
        });
        ProductionJob {
            workflows,
            ..self.clone()
        }
    }

    fn workflow(&self, workflow_id: &WorkflowId) -> Result<&Workflow, ManufacturingError> {
        self.workflows
            .iter()
            .find(|w| &w.id == workflow_id)
            .ok_or_else(|| ManufacturingError::WorkflowNotFound {
                workflow_id: workflow_id.clone(),
            })
    }
}

#[async_trait]
pub(crate) trait ProductionJobRepository: Send + Sync {
    async fn find_by_id(&self, id: &JobId) -> Option<ProductionJob>;
    async fn list_active(&self) -> Vec<Arc<ProductionJob>>;
    async fn save(&self, job: ProductionJob);
}

#[async_trait]
pub(crate) trait ShopResourceRepository: Send + Sync {
    async fn find_employee(&self, id: &EmployeeId) -> Option<Employee>;
    async fn find_machine(&self, id: &MachineId) -> Option<Machine>;
    async fn list_machines(&self) -> Vec<Arc<Machine>>;
    async fn find_speed_policy(
        &self,
        category_id: &CategoryId,
        speed: ManufacturingSpeed,
    ) -> Option<Arc<SpeedAvailabilityPolicy>>;
}

pub(crate) struct ManufacturingServiceLive {
    job_repo: Arc<dyn ProductionJobRepository>,
    resource_repo: Arc<dyn ShopResourceRepository>,
    event_bus: EventBus,
}

impl ManufacturingServiceLive {
    pub fn make(
        jobs: Arc<dyn ProductionJobRepository>,
        resources: Arc<dyn ShopResourceRepository>,
        event_bus: EventBus,
    ) -> Arc<dyn ManufacturingService> {
        Arc::new(ManufacturingServiceLive {
            job_repo: jobs,
            resource_repo: resources,
            event_bus,
        })
    }

    async fn job(&self, job_id: &JobId) -> Result<ProductionJob, ManufacturingError> {
        self.job_repo
            .find_by_id(job_id)
            .await
            .ok_or_else(|| ManufacturingError::JobNotFound {
                job_id: job_id.clone(),
            })
    }
}

/// Ready + in-progress steps one online machine absorbs before its station counts as fully utilised (Scala `online * 4`).
const STEPS_PER_MACHINE: i32 = 4;

#[async_trait]
impl ManufacturingService for ManufacturingServiceLive {
    async fn create_job(
        &self,
        job_id: JobId,
        specs: NonEmptyVec<ProductionSpec>,
        deadline: Option<Instant>,
    ) -> Result<ProductionJobView, ManufacturingError> {
        let now = time::now();
        let workflows = NonEmptyVec::from_vec(
            specs
                .iter()
                .enumerate()
                .map(|(idx, spec)| {
                    WorkflowGenerator::generate(
                        spec,
                        WorkflowId::unchecked(format!("{}-wf-{idx}", job_id.value())),
                        deadline,
                        now,
                    )
                })
                .collect(),
        )
        .expect("one workflow per spec");
        let head = specs.first();
        let job = ProductionJob {
            id: job_id,
            order_id: head.order_id.clone(),
            speed: head.speed,
            priority: Priority::from_speed(head.speed),
            workflows,
            fulfilment: FulfilmentChecklist::new(BTreeSet::new(), specs.len() as i32),
            deadline,
            created_at: now,
        };
        self.job_repo.save(job.clone()).await;
        self.event_bus
            .publish(ProductionJobCreated {
                job_id: job.id.clone(),
                order_id: job.order_id.clone(),
                workflow_count: job.workflows.len() as i32,
                occurred_at: now,
            })
            .await;
        Ok(job.to_view())
    }

    async fn claim_step(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        employee_id: &EmployeeId,
        machine_id: Option<&MachineId>,
    ) -> Result<ProductionJobView, ManufacturingError> {
        let now = time::now();
        let job = self.job(job_id).await?;
        let wf = job.workflow(workflow_id)?;
        let employee = self
            .resource_repo
            .find_employee(employee_id)
            .await
            .ok_or_else(|| ManufacturingError::EmployeeInactive {
                employee_id: employee_id.clone(),
            })?;
        let machine = match machine_id {
            None => None,
            Some(mid) => Some(self.resource_repo.find_machine(mid).await.ok_or_else(|| {
                ManufacturingError::MachineUnavailable {
                    machine_id: mid.clone(),
                    status: MachineStatus::Offline,
                }
            })?),
        };
        let updated = WorkflowEngine::claim_step(wf, step_id, &employee, machine.as_ref(), now)?;
        let updated_job = job.with_workflow(updated);
        self.job_repo.save(updated_job.clone()).await;
        Ok(updated_job.to_view())
    }

    async fn complete_step(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        notes: &str,
    ) -> Result<ProductionJobView, ManufacturingError> {
        let now = time::now();
        let job = self.job(job_id).await?;
        let wf = job.workflow(workflow_id)?;
        let station_type = wf
            .steps
            .iter()
            .find(|s| &s.id == step_id)
            .map(|s| s.station_type)
            .ok_or_else(|| ManufacturingError::StepNotFound {
                step_id: step_id.clone(),
            })?;
        let updated = WorkflowEngine::complete_step(wf, step_id, notes, now)?;
        let updated_job = job.with_workflow(updated);
        self.job_repo.save(updated_job.clone()).await;
        self.event_bus
            .publish(WorkflowStepCompleted {
                job_id: job.id.clone(),
                workflow_id: workflow_id.clone(),
                step_id: step_id.clone(),
                station_type,
                occurred_at: now,
            })
            .await;
        if updated_job.is_all_workflows_completed() {
            self.event_bus
                .publish(ProductionJobCompleted {
                    job_id: job.id.clone(),
                    order_id: job.order_id.clone(),
                    occurred_at: now,
                })
                .await;
        }
        Ok(updated_job.to_view())
    }

    async fn fail_step_and_schedule_rework(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        reason: &NonEmptyString,
    ) -> Result<ProductionJobView, ManufacturingError> {
        let job = self.job(job_id).await?;
        let wf = job.workflow(workflow_id)?;
        let updated = WorkflowEngine::fail_and_schedule_rework(wf, step_id, reason)?;
        let updated_job = job.with_workflow(updated);
        self.job_repo.save(updated_job.clone()).await;
        Ok(updated_job.to_view())
    }

    async fn current_capacity(&self) -> CapacitySnapshot {
        let now = time::now();
        let jobs = self.job_repo.list_active().await;
        let machines = self.resource_repo.list_machines().await;
        let all_steps: Vec<&WorkflowStep> = jobs
            .iter()
            .flat_map(|j| j.workflows.iter())
            .flat_map(|w| w.steps.iter())
            .collect();
        let by_station = StationType::ALL
            .iter()
            .map(|&st| {
                let count = |status: StepStatus| {
                    all_steps
                        .iter()
                        .filter(|s| s.station_type == st && s.status == status)
                        .count() as i32
                };
                let active = count(StepStatus::InProgress);
                let queued = count(StepStatus::Ready);
                let online = machines
                    .iter()
                    .filter(|m| m.station_type == st && m.status == MachineStatus::Online)
                    .count() as i32;
                let ratio = if online == 0 {
                    Decimal::ZERO
                } else {
                    let raw = div(
                        Decimal::from(active + queued),
                        Decimal::from(online * STEPS_PER_MACHINE),
                    );
                    round_half_up(raw.min(Decimal::ONE), 2)
                };
                (
                    st,
                    StationUtilisation {
                        station_type: st,
                        active_steps: active,
                        queued_steps: queued,
                        online_machines: online,
                        utilisation_ratio: ratio,
                    },
                )
            })
            .collect::<std::collections::BTreeMap<_, _>>();
        let online_ratios: Vec<Decimal> = by_station
            .values()
            .filter(|u| u.online_machines > 0)
            .map(|u| u.utilisation_ratio)
            .collect();
        let global = if online_ratios.is_empty() {
            Decimal::ZERO
        } else {
            round_half_up(
                div(
                    online_ratios.iter().copied().sum(),
                    Decimal::from(online_ratios.len() as i64),
                ),
                2,
            )
        };
        CapacitySnapshot {
            global_utilisation: global,
            by_station,
            captured_at: now,
        }
    }

    async fn check_speed_availability(
        &self,
        category_id: &CategoryId,
        speed: ManufacturingSpeed,
        quantity: Quantity,
        component_count: i32,
        material_ids: &BTreeSet<MaterialId>,
        finishing_ops: &BTreeSet<FinishingOperation>,
    ) -> Result<(), SpeedTierUnavailable> {
        let Some(p) = self
            .resource_repo
            .find_speed_policy(category_id, speed)
            .await
        else {
            return Ok(());
        };
        let fail = |reason: String| {
            Err(SpeedTierUnavailable {
                category_id: category_id.clone(),
                speed,
                reason,
            })
        };
        if !p.enabled {
            return fail(format!("{speed:?} tier is disabled for this category"));
        }
        if let Some(max) = p.max_quantity.filter(|&max| quantity.value() > max) {
            return fail(format!("Quantity {} exceeds max {max}", quantity.value()));
        }
        if let Some(max) = p.max_components.filter(|&max| component_count > max) {
            return fail(format!(
                "Component count {component_count} exceeds max {max}"
            ));
        }
        if !p.blocked_material_ids.is_disjoint(material_ids) {
            return fail("Selected material is not eligible for this speed tier".to_string());
        }
        if !p.blocked_finish_ops.is_disjoint(finishing_ops) {
            return fail("Selected finishing operation cannot be rushed".to_string());
        }
        Ok(())
    }
}
