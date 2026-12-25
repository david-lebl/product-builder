//! Port of `ManufacturingDomainSpec` (it reaches the `private[manufacturing]` generator, engine and repository
//! ports, so it lives inside the crate).

use std::collections::{BTreeMap, BTreeSet};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use pretty_assertions::assert_eq;

use mp_shared::*;

use super::*;

fn now() -> Instant {
    "2026-03-10T10:00:00Z".parse().unwrap()
}

fn rollup_spec() -> ProductionSpec {
    ProductionSpec {
        order_id: OrderId::unchecked("ord-rollup"),
        order_line_index: 0,
        category_id: CategoryId::unchecked("rollups"),
        product_label: "Roll-Up Banner 85×200".to_string(),
        quantity: Quantity::unchecked(2),
        speed: ManufacturingSpeed::Express,
        components: NonEmptyVec::with_tail(
            ProductionComponentSpec {
                key: ComponentKey::main(),
                material_name: "Roll-Up PP Film 220g".to_string(),
                print_job: Some(ComponentPrintJob {
                    station_kind: PrintStationKind::LargeFormatInkjet,
                    ink_notation: "4/0".to_string(),
                    sheets_to_print: 0,
                    requires_guillotine_cut: false,
                }),
                finishing_operations: vec![FinishingOperation::Lamination],
            },
            [ProductionComponentSpec {
                key: ComponentKey::stand(),
                material_name: "Aluminum Stand 85cm".to_string(),
                print_job: None, // Unprinted hardware!
                finishing_operations: vec![],
            }],
        ),
        has_folding: false,
        binding_label: None,
        customer_instructions: None,
    }
}

fn prepress_emp() -> Employee {
    Employee::new(
        EmployeeId::unchecked("emp-1"),
        NonEmptyString::unchecked("Anna"),
        [
            StationType::Prepress,
            StationType::LargeFormatPrinter,
            StationType::Assembly,
        ],
        true,
    )
}

fn unqualified_emp() -> Employee {
    Employee::new(
        EmployeeId::unchecked("emp-2"),
        NonEmptyString::unchecked("Karel"),
        [StationType::Packaging],
        true,
    )
}

fn online_lf_printer() -> Machine {
    Machine::new(
        MachineId::unchecked("m-lf-1"),
        NonEmptyString::unchecked("HP Latex 800"),
        StationType::LargeFormatPrinter,
        MachineStatus::Online,
    )
}

fn offline_lf_printer() -> Machine {
    Machine {
        id: MachineId::unchecked("m-lf-2"),
        status: MachineStatus::Maintenance,
        ..online_lf_printer()
    }
}

fn find(wf: &Workflow, station: StationType) -> WorkflowStep {
    wf.steps
        .iter()
        .find(|s| s.station_type == station)
        .unwrap()
        .clone()
}

#[test]
fn rollup_workflow_routes_printed_main_through_prepress_print_laminate_and_unprinted_stand_to_assembly()
 {
    let wf = WorkflowGenerator::generate(
        &rollup_spec(),
        WorkflowId::unchecked("wf-rollup"),
        None,
        now(),
    );
    let main_steps: Vec<_> = wf
        .steps
        .iter()
        .filter(|s| s.component_key == Some(ComponentKey::main()))
        .collect();
    let stand_steps: Vec<_> = wf
        .steps
        .iter()
        .filter(|s| s.component_key == Some(ComponentKey::stand()))
        .collect();

    assert_eq!(wf.priority, Priority::Rush);
    assert_eq!(
        main_steps
            .iter()
            .map(|s| s.station_type)
            .collect::<Vec<_>>(),
        vec![StationType::LargeFormatPrinter, StationType::Laminator]
    );
    assert_eq!(
        stand_steps
            .iter()
            .map(|s| s.station_type)
            .collect::<Vec<_>>(),
        vec![StationType::Assembly]
    );
    // Stand Assembly has zero print dependency and is immediately Ready!
    assert_eq!(stand_steps[0].status, StepStatus::Ready);
    assert!(stand_steps[0].depends_on.is_empty());
}

#[test]
fn customer_production_instructions_are_surfaced_on_the_prepress_step() {
    let spec = ProductionSpec {
        customer_instructions: Some("Logo side is the front".to_string()),
        ..rollup_spec()
    };
    let wf = WorkflowGenerator::generate(&spec, WorkflowId::unchecked("wf-note"), None, now());
    let plain = WorkflowGenerator::generate(
        &rollup_spec(),
        WorkflowId::unchecked("wf-plain"),
        None,
        now(),
    );
    assert!(
        find(&wf, StationType::Prepress)
            .notes
            .contains("Customer instructions: Logo side is the front")
    );
    assert!(
        !find(&plain, StationType::Prepress)
            .notes
            .contains("Customer instructions")
    );
}

#[test]
fn workflow_engine_validates_capability_machine_status_unlocks_downstream_and_rewires_on_rework() {
    let wf =
        WorkflowGenerator::generate(&rollup_spec(), WorkflowId::unchecked("wf-dag"), None, now());
    let prepress = find(&wf, StationType::Prepress);
    let print = find(&wf, StationType::LargeFormatPrinter);
    let lam = find(&wf, StationType::Laminator);

    // 1. Unqualified employee rejected
    let bad_emp = WorkflowEngine::claim_step(&wf, &prepress.id, &unqualified_emp(), None, now());
    // 2. Claim & complete Prepress -> unlocks Print step
    let wf1 = WorkflowEngine::claim_step(&wf, &prepress.id, &prepress_emp(), None, now()).unwrap();
    let wf2 = WorkflowEngine::complete_step(&wf1, &prepress.id, "Preflight OK", now()).unwrap();
    let unlocked_print = wf2.steps.iter().find(|s| s.id == print.id).unwrap();
    // 3. Machine in Maintenance rejected
    let offline = offline_lf_printer();
    let bad_mach =
        WorkflowEngine::claim_step(&wf2, &print.id, &prepress_emp(), Some(&offline), now());
    // 4. Claim print with Online machine, then fail and schedule rework
    let online = online_lf_printer();
    let wf3 =
        WorkflowEngine::claim_step(&wf2, &print.id, &prepress_emp(), Some(&online), now()).unwrap();
    let wf4 = WorkflowEngine::fail_and_schedule_rework(
        &wf3,
        &print.id,
        &NonEmptyString::unchecked("Head strike banding"),
    )
    .unwrap();
    let rework = wf4.steps.iter().find(|s| s.is_rework).unwrap();
    let updated_lam = wf4.steps.iter().find(|s| s.id == lam.id).unwrap();

    assert_eq!(
        bad_emp,
        Err(ManufacturingError::EmployeeNotCapable {
            employee_id: unqualified_emp().id,
            station_type: StationType::Prepress
        })
    );
    assert_eq!(unlocked_print.status, StepStatus::Ready);
    assert_eq!(
        bad_mach,
        Err(ManufacturingError::MachineUnavailable {
            machine_id: offline.id.clone(),
            status: MachineStatus::Maintenance
        })
    );
    assert_eq!(wf4.status, WorkflowStatus::OnHold);
    assert_eq!(
        wf4.steps
            .iter()
            .find(|s| s.id == print.id)
            .map(|s| s.status),
        Some(StepStatus::Failed)
    );
    assert_eq!(rework.status, StepStatus::Ready);
    assert_eq!(rework.station_type, StationType::LargeFormatPrinter);
    // Laminator now depends on the rework step instead of the failed print step!
    assert_eq!(updated_lam.depends_on, BTreeSet::from([rework.id.clone()]));
}

struct TestResources {
    category: CategoryId,
    policy: SpeedAvailabilityPolicy,
}

#[async_trait]
impl ShopResourceRepository for TestResources {
    async fn find_employee(&self, id: &EmployeeId) -> Option<Employee> {
        (id == &prepress_emp().id).then(prepress_emp)
    }
    async fn find_machine(&self, id: &MachineId) -> Option<Machine> {
        (id == &online_lf_printer().id).then(online_lf_printer)
    }
    async fn list_machines(&self) -> Vec<Arc<Machine>> {
        vec![Arc::new(online_lf_printer())]
    }
    async fn find_speed_policy(
        &self,
        c: &CategoryId,
        s: ManufacturingSpeed,
    ) -> Option<Arc<SpeedAvailabilityPolicy>> {
        (c == &self.category && s == ManufacturingSpeed::Express)
            .then(|| Arc::new(self.policy.clone()))
    }
}

/// Unlike the in-memory adapter, `list_active` returns every job (as in the Scala spec).
#[derive(Default)]
struct TestJobs(Mutex<BTreeMap<JobId, ProductionJob>>);

#[async_trait]
impl ProductionJobRepository for TestJobs {
    async fn find_by_id(&self, id: &JobId) -> Option<ProductionJob> {
        self.0.lock().unwrap().get(id).cloned()
    }
    async fn list_active(&self) -> Vec<Arc<ProductionJob>> {
        self.0
            .lock()
            .unwrap()
            .values()
            .cloned()
            .map(Arc::new)
            .collect()
    }
    async fn save(&self, job: ProductionJob) {
        self.0.lock().unwrap().insert(job.id.clone(), job);
    }
}

#[tokio::test]
async fn service_computes_capacity_snapshot_and_enforces_unified_speed_availability_policy() {
    let cat = CategoryId::unchecked("booklets");
    let policy = SpeedAvailabilityPolicy {
        max_quantity: Some(200),
        blocked_finish_ops: BTreeSet::from([FinishingOperation::EmbossingOrFoil]),
        ..SpeedAvailabilityPolicy::new(cat.clone(), ManufacturingSpeed::Express)
    };
    let svc = ManufacturingServiceLive::make(
        Arc::new(TestJobs::default()),
        Arc::new(TestResources {
            category: cat.clone(),
            policy,
        }),
        EventBus::new(),
    );

    svc.create_job(
        JobId::unchecked("job-1"),
        NonEmptyVec::of(rollup_spec()),
        None,
    )
    .await
    .unwrap();
    let cap = svc.current_capacity().await;
    let none = BTreeSet::new();
    let ok_express = svc
        .check_speed_availability(
            &cat,
            ManufacturingSpeed::Express,
            Quantity::unchecked(100),
            2,
            &none,
            &BTreeSet::new(),
        )
        .await;
    let too_many = svc
        .check_speed_availability(
            &cat,
            ManufacturingSpeed::Express,
            Quantity::unchecked(500),
            2,
            &none,
            &BTreeSet::new(),
        )
        .await;
    let bad_finish = svc
        .check_speed_availability(
            &cat,
            ManufacturingSpeed::Express,
            Quantity::unchecked(100),
            2,
            &none,
            &BTreeSet::from([FinishingOperation::EmbossingOrFoil]),
        )
        .await;

    assert!(
        cap.by_station
            .contains_key(&StationType::LargeFormatPrinter)
    );
    assert!(ok_express.is_ok());
    assert!(too_many.is_err());
    assert!(bad_finish.is_err());
}
