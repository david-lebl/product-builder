//! Scala `02-o-memory` `ManufacturingMemory`: in-memory repositories and the `ManufacturingService` over them
//! (every runtime uses them — manufacturing has no PostgreSQL adapter).

use std::collections::BTreeMap;
use std::sync::{Arc, RwLock};

use async_trait::async_trait;

use mp_shared::{CategoryId, EmployeeId, EventBus, JobId, MachineId, ManufacturingSpeed};

use crate::core::{
    ManufacturingServiceLive, ProductionJob, ProductionJobRepository, ShopResourceRepository,
};
use crate::model::*;

#[derive(Default)]
pub(crate) struct InMemoryProductionJobRepository {
    jobs: RwLock<BTreeMap<JobId, Arc<ProductionJob>>>,
}

#[async_trait]
impl ProductionJobRepository for InMemoryProductionJobRepository {
    async fn find_by_id(&self, id: &JobId) -> Option<ProductionJob> {
        self.jobs
            .read()
            .expect("jobs lock")
            .get(id)
            .map(|j| (**j).clone())
    }

    async fn list_active(&self) -> Vec<Arc<ProductionJob>> {
        self.jobs
            .read()
            .expect("jobs lock")
            .values()
            .filter(|j| !j.is_all_workflows_completed())
            .cloned()
            .collect()
    }

    async fn save(&self, job: ProductionJob) {
        self.jobs
            .write()
            .expect("jobs lock")
            .insert(job.id.clone(), Arc::new(job));
    }
}

pub(crate) struct InMemoryShopResourceRepository {
    employees: BTreeMap<EmployeeId, Employee>,
    machines: BTreeMap<MachineId, Arc<Machine>>,
    policies: BTreeMap<(CategoryId, ManufacturingSpeed), Arc<SpeedAvailabilityPolicy>>,
}

impl InMemoryShopResourceRepository {
    /// Later duplicates replace earlier ones (Scala `List.toMap`).
    pub fn new(
        employees: Vec<Employee>,
        machines: Vec<Machine>,
        policies: Vec<SpeedAvailabilityPolicy>,
    ) -> Self {
        InMemoryShopResourceRepository {
            employees: employees.into_iter().map(|e| (e.id.clone(), e)).collect(),
            machines: machines
                .into_iter()
                .map(|m| (m.id.clone(), Arc::new(m)))
                .collect(),
            policies: policies
                .into_iter()
                .map(|p| ((p.category_id.clone(), p.speed), Arc::new(p)))
                .collect(),
        }
    }
}

#[async_trait]
impl ShopResourceRepository for InMemoryShopResourceRepository {
    async fn find_employee(&self, id: &EmployeeId) -> Option<Employee> {
        self.employees.get(id).cloned()
    }

    async fn find_machine(&self, id: &MachineId) -> Option<Machine> {
        self.machines.get(id).map(|m| (**m).clone())
    }

    async fn list_machines(&self) -> Vec<Arc<Machine>> {
        self.machines.values().cloned().collect()
    }

    async fn find_speed_policy(
        &self,
        category_id: &CategoryId,
        speed: ManufacturingSpeed,
    ) -> Option<Arc<SpeedAvailabilityPolicy>> {
        self.policies.get(&(category_id.clone(), speed)).cloned()
    }
}

/// Scala `ManufacturingMemory.service(eventBus, employees, machines, policies)`: a fresh in-memory job store plus
/// the given (read-only) shop resources. Pass empty `Vec`s for the Scala `Nil` defaults.
pub fn service(
    event_bus: EventBus,
    employees: Vec<Employee>,
    machines: Vec<Machine>,
    policies: Vec<SpeedAvailabilityPolicy>,
) -> Arc<dyn ManufacturingService> {
    ManufacturingServiceLive::make(
        Arc::new(InMemoryProductionJobRepository::default()),
        Arc::new(InMemoryShopResourceRepository::new(
            employees, machines, policies,
        )),
        event_bus,
    )
}
