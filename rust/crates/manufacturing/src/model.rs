//! Scala `ManufacturingApi.scala`: the public manufacturing model, errors, events and the `ManufacturingService` port.

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;

use async_trait::async_trait;
use chrono::{NaiveTime, Timelike, Weekday};
use rust_decimal::Decimal;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use mp_shared::{
    CategoryId, ComponentKey, DomainEvent, EmployeeId, Instant, JobId, MachineId,
    ManufacturingSpeed, MaterialId, NonEmptyString, NonEmptyVec, OrderId, Quantity, named_enum,
    string_id,
};

// ── Context-local IDs ────────────────────────────────────────────────────────

string_id! {
    /// Identifies one workflow (one order line) inside a production job: `<jobId>-wf-<index>`.
    pub WorkflowId
}

string_id! {
    /// Identifies one step of a workflow: `<workflowId>-<n>` (rework: `<stepId>-rework-<n>`).
    pub StepId
}

// ── Production Stations & Shop-Floor Resources ───────────────────────────────

named_enum! {
    /// A kind of shop-floor station a workflow step runs on.
    pub enum StationType {
        Prepress,
        DigitalPrinter,
        OffsetPress,
        LargeFormatPrinter,
        Letterpress,
        ScreenPrinter,
        GarmentPrinter,
        Cutter,
        Laminator,
        UVCoater,
        EmbossingFoil,
        Embroidery,
        Folder,
        Binder,
        LargeFormatFinishing,
        Assembly,
        QualityControl,
        Packaging,
    }
}

named_enum! {
    pub enum MachineStatus { Online, Offline, Maintenance }
}

/// A shop-floor employee and the stations they are qualified for. JSON (exporter codec):
/// `{"id","name","stationCapabilities":[…],"isActive"}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Employee {
    pub id: EmployeeId,
    pub name: NonEmptyString,
    #[serde(default)]
    pub station_capabilities: BTreeSet<StationType>,
    pub is_active: bool,
}

impl Employee {
    pub fn new(
        id: EmployeeId,
        name: NonEmptyString,
        station_capabilities: impl IntoIterator<Item = StationType>,
        is_active: bool,
    ) -> Employee {
        Employee {
            id,
            name,
            station_capabilities: station_capabilities.into_iter().collect(),
            is_active,
        }
    }
}

/// A machine (one station). JSON (exporter codec): `{"id","name","stationType","status","notes"}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Machine {
    pub id: MachineId,
    pub name: NonEmptyString,
    pub station_type: StationType,
    pub status: MachineStatus,
    /// Scala default `""`.
    #[serde(default)]
    pub notes: String,
}

impl Machine {
    /// Scala `Machine(id, name, stationType, status)` (notes default to `""`).
    pub fn new(
        id: MachineId,
        name: NonEmptyString,
        station_type: StationType,
        status: MachineStatus,
    ) -> Machine {
        Machine {
            id,
            name,
            station_type,
            status,
            notes: String::new(),
        }
    }
}

// ── Production Spec (Anti-Corruption Input owned by `manufacturing`) ─────────

named_enum! {
    pub enum PrintStationKind { Digital, Offset, Letterpress, LargeFormatInkjet, ScreenPrint, DTG, Sublimation }
}

named_enum! {
    pub enum FinishingOperation {
        Lamination,
        UVOrAqueousCoating,
        EmbossingOrFoil,
        Embroidery,
        DieOrContourCut,
        ScoringOrPerforation,
        LargeFormatHardware,
        HardwareAssembly,
    }
}

/// Printing work attached ONLY to printable components (`None` for stands/boxes/hardware!).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentPrintJob {
    pub station_kind: PrintStationKind,
    pub ink_notation: String,
    pub sheets_to_print: i32,
    pub requires_guillotine_cut: bool,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionComponentSpec {
    pub key: ComponentKey,
    pub material_name: String,
    pub print_job: Option<ComponentPrintJob>,
    #[serde(default)]
    pub finishing_operations: Vec<FinishingOperation>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionSpec {
    pub order_id: OrderId,
    pub order_line_index: i32,
    pub category_id: CategoryId,
    pub product_label: String,
    pub quantity: Quantity,
    pub speed: ManufacturingSpeed,
    pub components: NonEmptyVec<ProductionComponentSpec>,
    /// Scala default `false`.
    #[serde(default)]
    pub has_folding: bool,
    pub binding_label: Option<String>,
    /// Customer's optional production instructions for this line, surfaced on the prepress step.
    pub customer_instructions: Option<String>,
}

// ── Workflow DAG & Fulfilment Models ─────────────────────────────────────────

named_enum! {
    pub enum StepStatus { Waiting, Ready, InProgress, Completed, Skipped, Failed }
}

named_enum! {
    pub enum WorkflowStatus { Pending, InProgress, Completed, OnHold, Cancelled }
}

named_enum! {
    /// Job priority (JSON: the case name). Scala `enum Priority(val sortWeight: Int)`.
    pub enum Priority { Rush, Normal, Low }
}

impl Priority {
    pub fn sort_weight(self) -> i32 {
        match self {
            Priority::Rush => 2,
            Priority::Normal => 1,
            Priority::Low => 0,
        }
    }

    pub fn from_speed(speed: ManufacturingSpeed) -> Priority {
        match speed {
            ManufacturingSpeed::Express => Priority::Rush,
            ManufacturingSpeed::Standard => Priority::Normal,
            ManufacturingSpeed::Economy => Priority::Low,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkflowStep {
    pub id: StepId,
    pub station_type: StationType,
    pub component_key: Option<ComponentKey>,
    #[serde(default)]
    pub depends_on: BTreeSet<StepId>,
    pub status: StepStatus,
    pub assigned_to: Option<EmployeeId>,
    pub assigned_machine: Option<MachineId>,
    pub started_at: Option<Instant>,
    pub completed_at: Option<Instant>,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub is_rework: bool,
}

impl WorkflowStep {
    /// Scala `WorkflowStep(id, stationType, componentKey, dependsOn, status)` with every defaulted field at its
    /// default.
    pub fn new(
        id: StepId,
        station_type: StationType,
        component_key: Option<ComponentKey>,
        depends_on: BTreeSet<StepId>,
        status: StepStatus,
    ) -> WorkflowStep {
        WorkflowStep {
            id,
            station_type,
            component_key,
            depends_on,
            status,
            assigned_to: None,
            assigned_machine: None,
            started_at: None,
            completed_at: None,
            notes: String::new(),
            is_rework: false,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Workflow {
    pub id: WorkflowId,
    pub order_id: OrderId,
    pub order_line_index: i32,
    pub steps: NonEmptyVec<WorkflowStep>,
    pub status: WorkflowStatus,
    pub priority: Priority,
    pub deadline: Option<Instant>,
    pub created_at: Instant,
}

impl Workflow {
    pub fn ready_steps(&self) -> Vec<&WorkflowStep> {
        self.steps
            .iter()
            .filter(|s| s.status == StepStatus::Ready)
            .collect()
    }

    /// Completed / non-skipped steps (`1.0` when every step is skipped).
    pub fn completion_ratio(&self) -> f64 {
        let actionable: Vec<_> = self
            .steps
            .iter()
            .filter(|s| s.status != StepStatus::Skipped)
            .collect();
        if actionable.is_empty() {
            1.0
        } else {
            actionable
                .iter()
                .filter(|s| s.status == StepStatus::Completed)
                .count() as f64
                / actionable.len() as f64
        }
    }
}

named_enum! {
    pub enum PackagingType { Box, Envelope, Roll, Tube, Custom }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DispatchRecord {
    pub tracking_number: NonEmptyString,
    pub dispatched_at: Instant,
    pub dispatched_by: EmployeeId,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FulfilmentChecklist {
    #[serde(default)]
    pub collected_line_indices: BTreeSet<i32>,
    pub total_line_count: i32,
    pub quality_signed_by: Option<EmployeeId>,
    pub packaging_type: Option<PackagingType>,
    pub dispatch: Option<DispatchRecord>,
}

impl FulfilmentChecklist {
    /// Scala `FulfilmentChecklist(collectedLineIndices, totalLineCount)`.
    pub fn new(
        collected_line_indices: BTreeSet<i32>,
        total_line_count: i32,
    ) -> FulfilmentChecklist {
        FulfilmentChecklist {
            collected_line_indices,
            total_line_count,
            quality_signed_by: None,
            packaging_type: None,
            dispatch: None,
        }
    }

    pub fn is_ready_to_dispatch(&self) -> bool {
        self.collected_line_indices.len() as i64 == self.total_line_count as i64
            && self.quality_signed_by.is_some()
            && self.packaging_type.is_some()
    }

    pub fn is_dispatched(&self) -> bool {
        self.dispatch.is_some()
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionJobView {
    pub id: JobId,
    pub order_id: OrderId,
    pub speed: ManufacturingSpeed,
    pub priority: Priority,
    pub workflows: NonEmptyVec<Workflow>,
    pub fulfilment: FulfilmentChecklist,
    pub deadline: Option<Instant>,
    pub created_at: Instant,
}

// ── Capacity, Scheduling & Unified Speed Availability Policy ─────────────────

named_enum! {
    /// `java.time.DayOfWeek`; JSON: the Java constant name (`"MONDAY"`).
    pub enum DayOfWeek {
        Monday = "MONDAY",
        Tuesday = "TUESDAY",
        Wednesday = "WEDNESDAY",
        Thursday = "THURSDAY",
        Friday = "FRIDAY",
        Saturday = "SATURDAY",
        Sunday = "SUNDAY",
    }
}

impl DayOfWeek {
    pub fn to_weekday(self) -> Weekday {
        match self {
            DayOfWeek::Monday => Weekday::Mon,
            DayOfWeek::Tuesday => Weekday::Tue,
            DayOfWeek::Wednesday => Weekday::Wed,
            DayOfWeek::Thursday => Weekday::Thu,
            DayOfWeek::Friday => Weekday::Fri,
            DayOfWeek::Saturday => Weekday::Sat,
            DayOfWeek::Sunday => Weekday::Sun,
        }
    }

    pub fn from_weekday(day: Weekday) -> DayOfWeek {
        match day {
            Weekday::Mon => DayOfWeek::Monday,
            Weekday::Tue => DayOfWeek::Tuesday,
            Weekday::Wed => DayOfWeek::Wednesday,
            Weekday::Thu => DayOfWeek::Thursday,
            Weekday::Fri => DayOfWeek::Friday,
            Weekday::Sat => DayOfWeek::Saturday,
            Weekday::Sun => DayOfWeek::Sunday,
        }
    }
}

/// Shop opening hours. JSON (exporter codec): `{"workingDays":["MONDAY",…],"openTime":"08:00","closeTime":"17:00"}`
/// (`LocalTime` as Java's `LocalTime.toString`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkingHours {
    #[serde(default)]
    pub working_days: BTreeSet<DayOfWeek>,
    #[serde(with = "local_time")]
    pub open_time: NaiveTime,
    #[serde(with = "local_time")]
    pub close_time: NaiveTime,
}

/// `java.time.LocalTime` encoding: `HH:mm`, `HH:mm:ss`, or with a 3/6/9-digit fraction (Java `toString`/`parse`).
pub mod local_time {
    use super::*;

    pub fn format(t: &NaiveTime) -> String {
        let nanos = t.nanosecond();
        let base = t.format("%H:%M").to_string();
        if t.second() == 0 && nanos == 0 {
            base
        } else if nanos == 0 {
            format!("{base}:{:02}", t.second())
        } else if nanos.is_multiple_of(1_000_000) {
            format!("{base}:{:02}.{:03}", t.second(), nanos / 1_000_000)
        } else if nanos.is_multiple_of(1_000) {
            format!("{base}:{:02}.{:06}", t.second(), nanos / 1_000)
        } else {
            format!("{base}:{:02}.{:09}", t.second(), nanos)
        }
    }

    pub fn parse(raw: &str) -> Result<NaiveTime, String> {
        NaiveTime::parse_from_str(raw, "%H:%M:%S%.f")
            .or_else(|_| NaiveTime::parse_from_str(raw, "%H:%M"))
            .map_err(|_| format!("Invalid LocalTime: '{raw}'"))
    }

    pub fn serialize<S: Serializer>(t: &NaiveTime, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(&format(t))
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(d: D) -> Result<NaiveTime, D::Error> {
        let raw = String::deserialize(d)?;
        parse(&raw).map_err(serde::de::Error::custom)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StationUtilisation {
    pub station_type: StationType,
    pub active_steps: i32,
    pub queued_steps: i32,
    pub online_machines: i32,
    /// `(active + queued) / (online × 4)`, capped at 1, scale 2 (`0` with scale 0 when no machine is online).
    pub utilisation_ratio: Decimal,
}

/// Snapshot exported by `manufacturing` and consumed by `pricing` (wiring's `ManufacturingCapacityBridge` turns
/// `global_utilisation` into the `DynamicPricingContext`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CapacitySnapshot {
    /// Mean utilisation ratio of the stations with at least one online machine, scale 2 (`0` when none).
    pub global_utilisation: Decimal,
    /// One entry per [`StationType`].
    pub by_station: BTreeMap<StationType, StationUtilisation>,
    pub captured_at: Instant,
}

fn default_true() -> bool {
    true
}

/// Unified speed availability policy (replaces legacy fragmented `TierRestriction` + `CategoryTierConfig`).
/// JSON (exporter codec): every field written, `None` left out.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeedAvailabilityPolicy {
    pub category_id: CategoryId,
    pub speed: ManufacturingSpeed,
    /// Scala default `true`.
    #[serde(default = "default_true")]
    pub enabled: bool,
    pub max_quantity: Option<i32>,
    pub max_components: Option<i32>,
    #[serde(default)]
    pub blocked_finish_ops: BTreeSet<FinishingOperation>,
    #[serde(default)]
    pub blocked_material_ids: BTreeSet<MaterialId>,
    #[serde(default)]
    pub additional_lead_time_days: i32,
}

impl SpeedAvailabilityPolicy {
    /// Scala `SpeedAvailabilityPolicy(categoryId, speed)` with every other field at its default (enabled, no limits).
    pub fn new(category_id: CategoryId, speed: ManufacturingSpeed) -> SpeedAvailabilityPolicy {
        SpeedAvailabilityPolicy {
            category_id,
            speed,
            enabled: true,
            max_quantity: None,
            max_components: None,
            blocked_finish_ops: BTreeSet::new(),
            blocked_material_ids: BTreeSet::new(),
            additional_lead_time_days: 0,
        }
    }
}

// ── Errors & Events ──────────────────────────────────────────────────────────

/// Scala `ManufacturingError` (JSON: wrapped sum `{"Case":{…}}`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
pub enum ManufacturingError {
    #[error("Production job '{job_id}' not found")]
    JobNotFound { job_id: JobId },
    #[error("Workflow '{workflow_id}' not found")]
    WorkflowNotFound { workflow_id: WorkflowId },
    #[error("Step '{step_id}' not found")]
    StepNotFound { step_id: StepId },
    #[error("Step '{step_id}' is in status {actual_status}, expected Ready")]
    StepNotReady {
        step_id: StepId,
        actual_status: StepStatus,
    },
    #[error("Step '{step_id}' is in status {actual_status}, expected InProgress")]
    StepNotInProgress {
        step_id: StepId,
        actual_status: StepStatus,
    },
    #[error("Employee '{employee_id}' is not qualified for station {station_type}")]
    EmployeeNotCapable {
        employee_id: EmployeeId,
        station_type: StationType,
    },
    #[error("Employee '{employee_id}' is inactive")]
    EmployeeInactive { employee_id: EmployeeId },
    #[error("Machine '{machine_id}' is unavailable ({status})")]
    MachineUnavailable {
        machine_id: MachineId,
        status: MachineStatus,
    },
    #[error("Machine '{machine_id}' is for {actual}, step requires {expected}")]
    MachineStationMismatch {
        machine_id: MachineId,
        expected: StationType,
        actual: StationType,
    },
    #[error("Speed {speed:?} unavailable for '{category_id}': {reason}")]
    SpeedTierUnavailable {
        category_id: CategoryId,
        speed: ManufacturingSpeed,
        reason: String,
    },
    #[error("Production job '{job_id}' is not ready for dispatch")]
    NotReadyForDispatch { job_id: JobId },
}

impl ManufacturingError {
    /// Scala `message`.
    pub fn message(&self) -> String {
        self.to_string()
    }
}

/// The narrowed error of [`ManufacturingService::check_speed_availability`] (Scala
/// `IO[ManufacturingError.SpeedTierUnavailable, Unit]`); converts into [`ManufacturingError::SpeedTierUnavailable`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SpeedTierUnavailable {
    pub category_id: CategoryId,
    pub speed: ManufacturingSpeed,
    pub reason: String,
}

impl SpeedTierUnavailable {
    pub fn message(&self) -> String {
        self.to_string()
    }
}

impl fmt::Display for SpeedTierUnavailable {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "Speed {:?} unavailable for '{}': {}",
            self.speed, self.category_id, self.reason
        )
    }
}

impl std::error::Error for SpeedTierUnavailable {}

impl From<SpeedTierUnavailable> for ManufacturingError {
    fn from(e: SpeedTierUnavailable) -> ManufacturingError {
        ManufacturingError::SpeedTierUnavailable {
            category_id: e.category_id,
            speed: e.speed,
            reason: e.reason,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProductionJobCreated {
    pub job_id: JobId,
    pub order_id: OrderId,
    pub workflow_count: i32,
    pub occurred_at: Instant,
}

impl DomainEvent for ProductionJobCreated {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WorkflowStepCompleted {
    pub job_id: JobId,
    pub workflow_id: WorkflowId,
    pub step_id: StepId,
    pub station_type: StationType,
    pub occurred_at: Instant,
}

impl DomainEvent for WorkflowStepCompleted {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProductionJobCompleted {
    pub job_id: JobId,
    pub order_id: OrderId,
    pub occurred_at: Instant,
}

impl DomainEvent for ProductionJobCompleted {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// Declared by Scala but never published by the current service (no dispatch operation exists yet).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OrderDispatched {
    pub job_id: JobId,
    pub order_id: OrderId,
    pub tracking_number: NonEmptyString,
    pub occurred_at: Instant,
}

impl DomainEvent for OrderDispatched {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

/// Scala `ManufacturingService`. Build one with [`crate::memory::service`].
#[async_trait]
pub trait ManufacturingService: Send + Sync {
    /// Generates one workflow per spec (`<jobId>-wf-<index>`), saves the job and publishes
    /// [`ProductionJobCreated`]. Never fails today (Scala signature kept).
    async fn create_job(
        &self,
        job_id: JobId,
        specs: NonEmptyVec<ProductionSpec>,
        deadline: Option<Instant>,
    ) -> Result<ProductionJobView, ManufacturingError>;

    async fn claim_step(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        employee_id: &EmployeeId,
        machine_id: Option<&MachineId>,
    ) -> Result<ProductionJobView, ManufacturingError>;

    /// Publishes [`WorkflowStepCompleted`], then [`ProductionJobCompleted`] when every workflow is completed.
    /// Scala's `notes` default is `""` (empty notes keep the step's own notes).
    async fn complete_step(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        notes: &str,
    ) -> Result<ProductionJobView, ManufacturingError>;

    async fn fail_step_and_schedule_rework(
        &self,
        job_id: &JobId,
        workflow_id: &WorkflowId,
        step_id: &StepId,
        reason: &NonEmptyString,
    ) -> Result<ProductionJobView, ManufacturingError>;

    async fn current_capacity(&self) -> CapacitySnapshot;

    async fn check_speed_availability(
        &self,
        category_id: &CategoryId,
        speed: ManufacturingSpeed,
        quantity: Quantity,
        component_count: i32,
        material_ids: &BTreeSet<MaterialId>,
        finishing_ops: &BTreeSet<FinishingOperation>,
    ) -> Result<(), SpeedTierUnavailable>;
}
