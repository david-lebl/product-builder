# mp-manufacturing

Rust port of `modules/manufacturing/01-c-core` (`ManufacturingApi.scala`, `core/ManufacturingCore.scala`), its
in-memory adapter `modules/manufacturing/02-o-memory` (`ManufacturingMemory`), and the encodings of
`modules/json/ManufacturingCodecs.scala` (+ the exporter-derived codecs of `SpeedAvailabilityPolicy`, `Employee`,
`Machine`, `WorkingHours`). Manufacturing has **no PostgreSQL adapter** (Scala neither): every runtime uses
`memory::service`. Depends only on `mp-shared`.

| Module | Scala | Contents |
|---|---|---|
| `model` (re-exported at the root) | `ManufacturingApi.scala` | ids, enums, resources, specs, workflow & job views, capacity, speed policy, errors, events, `ManufacturingService` |
| `core` (crate-private) | `core/ManufacturingCore.scala` | `WorkflowGenerator`, `WorkflowEngine`, `ProductionJob` aggregate, `ProductionJobRepository` / `ShopResourceRepository` ports, `ManufacturingServiceLive` |
| `memory` | `02-o-memory/ManufacturingMemory.scala` | in-memory repositories + `memory::service(...)` |

## Public API

### Constructor (wiring)

```rust
pub fn mp_manufacturing::memory::service(
    event_bus: EventBus,
    employees: Vec<Employee>,               // Scala default Nil → vec![]
    machines: Vec<Machine>,
    policies: Vec<SpeedAvailabilityPolicy>,
) -> Arc<dyn ManufacturingService>
```

Sync (no I/O). Resources are read-only; later duplicates (same id / same `(category_id, speed)`) win like
Scala `toMap`. Seed/demo data: `mp-seed` `speed-policies.json` → `Vec<SpeedAvailabilityPolicy>`, `mp-demo-data`
`employees.json` / `machines.json` → `Vec<Employee>` / `Vec<Machine>` (plain `serde_json::from_str`; all types derive
`Deserialize`). `working-hours.json` → `WorkingHours` (not passed to the service, as in Scala).

### `ManufacturingService` (`#[async_trait]`, `Send + Sync`)

```rust
async fn create_job(&self, job_id: JobId, specs: NonEmptyVec<ProductionSpec>, deadline: Option<Instant>)
    -> Result<ProductionJobView, ManufacturingError>;          // never fails today; publishes ProductionJobCreated
async fn claim_step(&self, job_id: &JobId, workflow_id: &WorkflowId, step_id: &StepId,
    employee_id: &EmployeeId, machine_id: Option<&MachineId>) -> Result<ProductionJobView, ManufacturingError>;
async fn complete_step(&self, job_id: &JobId, workflow_id: &WorkflowId, step_id: &StepId, notes: &str)
    -> Result<ProductionJobView, ManufacturingError>;          // Scala default notes = "" (keeps the step's notes)
async fn fail_step_and_schedule_rework(&self, job_id: &JobId, workflow_id: &WorkflowId, step_id: &StepId,
    reason: &NonEmptyString) -> Result<ProductionJobView, ManufacturingError>;
async fn current_capacity(&self) -> CapacitySnapshot;
async fn check_speed_availability(&self, category_id: &CategoryId, speed: ManufacturingSpeed, quantity: Quantity,
    component_count: i32, material_ids: &BTreeSet<MaterialId>, finishing_ops: &BTreeSet<FinishingOperation>)
    -> Result<(), SpeedTierUnavailable>;
```

Behaviour = Scala: workflows are `<jobId>-wf-<index>`, steps `<workflowId>-<n>` (prepress → per-component print /
laminate / coat / emboss / embroider / cut / fold / large-format finishing, hardware-only components → assembly →
optional binder → QC → packaging), rework steps `<stepId>-rework-<steps+1>`. Error checks in Scala order
(`JobNotFound`, `WorkflowNotFound`, unknown employee → `EmployeeInactive`, unknown machine →
`MachineUnavailable(_, Offline)`, then the engine: `StepNotFound`, `StepNotReady`, `EmployeeInactive`,
`EmployeeNotCapable`, `MachineUnavailable`, `MachineStationMismatch`; complete/fail: `StepNotFound`,
`StepNotInProgress`). Time comes from `mp_shared::time::now()`.

### Capacity — what pricing consumes

```rust
pub struct CapacitySnapshot {
    pub global_utilisation: Decimal,                        // ← pricing's DynamicPricingContext.globalUtilisation
    pub by_station: BTreeMap<StationType, StationUtilisation>, // one entry per StationType
    pub captured_at: Instant,
}
pub struct StationUtilisation { station_type, active_steps: i32, queued_steps: i32, online_machines: i32,
                                utilisation_ratio: Decimal }
```

Per station over active (not fully completed) jobs: `ratio = min((InProgress + Ready) / (online × 4), 1)` at scale
2 HALF_UP, `0` (scale 0) without online machines; `global_utilisation` = mean of the ratios of stations with an
online machine, scale 2 HALF_UP (`0` when none). The Scala `ManufacturingCapacityBridge` (wiring) only reads
`global_utilisation`.

### Speed availability

`SpeedTierUnavailable { category_id, speed, reason }` (`message()` / `Display` = Scala message, `From` into
`ManufacturingError::SpeedTierUnavailable`). No policy for `(category, speed)` → `Ok`. Reasons, checked in order:
`"<Speed> tier is disabled for this category"`, `"Quantity <q> exceeds max <m>"`, `"Component count <c> exceeds max
<m>"`, `"Selected material is not eligible for this speed tier"`, `"Selected finishing operation cannot be rushed"`.

### Types

- Ids: `WorkflowId`, `StepId` (`string_id!`: trimmed, non-empty; JSON strings).
- String enums (`named_enum!`, JSON = case name): `StationType`, `MachineStatus`, `PrintStationKind`,
  `FinishingOperation`, `StepStatus`, `WorkflowStatus`, `Priority` (`sort_weight()`, `from_speed()`),
  `PackagingType`, `DayOfWeek` (JSON `"MONDAY"`; `to_weekday` / `from_weekday`).
- Resources: `Employee::new(id, name, capabilities, is_active)`, `Machine::new(id, name, station_type, status)`
  (`notes` default `""`), `SpeedAvailabilityPolicy::new(category_id, speed)` (defaults: enabled, no limits, empty
  sets, 0 lead days; struct-update the rest), `WorkingHours { working_days, open_time: NaiveTime, close_time }`
  (`local_time::{format, parse}` = Java `LocalTime` text).
- Specs (ACL input, built by the BFFs): `ProductionSpec`, `ProductionComponentSpec`, `ComponentPrintJob`.
- Views: `Workflow` (`ready_steps()`, `completion_ratio()`), `WorkflowStep` (`WorkflowStep::new(...)`),
  `FulfilmentChecklist` (`new`, `is_ready_to_dispatch`, `is_dispatched`), `DispatchRecord`, `ProductionJobView`.
- `ManufacturingError` (wrapped sum `{"Case":{…}}`; `message()` / `Display` = Scala text, checked against
  `fixtures/manufacturing/ManufacturingError.messages.json`): `JobNotFound`, `WorkflowNotFound`, `StepNotFound`,
  `StepNotReady`, `StepNotInProgress`, `EmployeeNotCapable`, `EmployeeInactive`, `MachineUnavailable`,
  `MachineStationMismatch`, `SpeedTierUnavailable`, `NotReadyForDispatch`.
- Events (`pub`, `impl DomainEvent`, `Clone`): `ProductionJobCreated { job_id, order_id, workflow_count,
  occurred_at }`, `WorkflowStepCompleted { job_id, workflow_id, step_id, station_type, occurred_at }`,
  `ProductionJobCompleted { job_id, order_id, occurred_at }`, `OrderDispatched { … }` (declared, never published —
  as in Scala).

## Tests

- `src/core/tests.rs` — port of `ManufacturingDomainSpec` (generator, engine, service with stub repositories).
- `tests/memory_service.rs` — `memory::service` end to end: lifecycle + events, error order, rework, capacity
  numbers, every speed-policy reason, full step DAG shape.
- `tests/wire_format.rs` — every file in `fixtures/manufacturing/` (+ messages), decode/re-encode of
  `seed/data/speed-policies.json` and `demo-data/data/{employees,machines,working-hours}.json`.

## Deviations

- `check_speed_availability` returns the dedicated `SpeedTierUnavailable` struct (Scala's narrowed
  `ManufacturingError.SpeedTierUnavailable` case type).
- Scala `Set`s are `BTreeSet`s (sorted on the wire, Scala writes hash order — compared order-insensitively).
- Types without a Scala codec (`Workflow`, `ProductionJobView`, `CapacitySnapshot`, specs, …) still derive serde
  following the `JsonSupport.derived` conventions; nothing on the wire uses them today.
- `ManufacturingSpeed` has no `Display` in `mp-shared`; messages use its `Debug` (= case name).
