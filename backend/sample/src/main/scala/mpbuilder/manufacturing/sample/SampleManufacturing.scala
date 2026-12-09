package mpbuilder.manufacturing.sample

import mpbuilder.manufacturing.*
import mpbuilder.manufacturing.inmemory.{
  InMemoryManufacturing,
  InMemoryProductionJobRepository,
  InMemoryShopResourceRepository
}
import mpbuilder.shared.*
import kyo.*
import java.time.{DayOfWeek, LocalTime}

/** Sample shop-floor resources, employees, machines, working hours, and unified
  * `SpeedAvailabilityPolicy` rules replicated from legacy `SampleManufacturing` + `SampleTierRestrictions`.
  */
object SampleManufacturing:

  // ── Employees ──────────────────────────────────────────────────────────────
  val empPrepressId: EmployeeId  = EmployeeId.unsafe("emp-1")
  val empDigitalId: EmployeeId   = EmployeeId.unsafe("emp-2")
  val empLargeFmtId: EmployeeId  = EmployeeId.unsafe("emp-3")
  val empFinishingId: EmployeeId = EmployeeId.unsafe("emp-4")
  val empLeadAllId: EmployeeId   = EmployeeId.unsafe("emp-5")
  val empInactiveId: EmployeeId  = EmployeeId.unsafe("emp-inactive")

  val employees: List[Employee] = List(
    Employee(
      empPrepressId,
      NonEmptyString.unsafe("Jakub Dvořák (Prepress)"),
      Set(StationType.Prepress, StationType.QualityControl),
      isActive = true
    ),
    Employee(
      empDigitalId,
      NonEmptyString.unsafe("Petra Nováková (Press Operator)"),
      Set(StationType.DigitalPrinter, StationType.OffsetPress, StationType.Letterpress),
      isActive = true
    ),
    Employee(
      empLargeFmtId,
      NonEmptyString.unsafe("Martin Svoboda (Large Format)"),
      Set(StationType.LargeFormatPrinter, StationType.LargeFormatFinishing, StationType.Assembly),
      isActive = true
    ),
    Employee(
      empFinishingId,
      NonEmptyString.unsafe("Klára Veselá (Finishing & Bindery)"),
      Set(
        StationType.Cutter,
        StationType.Laminator,
        StationType.UVCoater,
        StationType.EmbossingFoil,
        StationType.Folder,
        StationType.Binder,
        StationType.Packaging
      ),
      isActive = true
    ),
    Employee(
      empLeadAllId,
      NonEmptyString.unsafe("Tomáš Procházka (Shop Lead)"),
      StationType.values.toSet,
      isActive = true
    ),
    Employee(empInactiveId, NonEmptyString.unsafe("Former Operator"), Set(StationType.DigitalPrinter), isActive = false)
  )

  // ── Machines ───────────────────────────────────────────────────────────────
  val machDigital1Id: MachineId    = MachineId.unsafe("mach-xerox-iridesse")
  val machOffset1Id: MachineId     = MachineId.unsafe("mach-heidelberg-sm52")
  val machLargeFmt1Id: MachineId   = MachineId.unsafe("mach-mimaki-jv300")
  val machUvFlatbedId: MachineId   = MachineId.unsafe("mach-swissqprint-nyala")
  val machLaminatorId: MachineId   = MachineId.unsafe("mach-komfi-delta")
  val machCutterId: MachineId      = MachineId.unsafe("mach-polar-78")
  val machFolderId: MachineId      = MachineId.unsafe("mach-mbo-t530")
  val machBinderId: MachineId      = MachineId.unsafe("mach-horizon-bq270")
  val machDtgId: MachineId         = MachineId.unsafe("mach-brother-gtx")
  val machScreenId: MachineId      = MachineId.unsafe("mach-mhm-synchro")
  val machMaintenanceId: MachineId = MachineId.unsafe("mach-heidelberg-offline")

  val machines: List[Machine] = List(
    Machine(
      machDigital1Id,
      NonEmptyString.unsafe("Xerox Iridesse Production Press"),
      StationType.DigitalPrinter,
      MachineStatus.Online
    ),
    Machine(
      machOffset1Id,
      NonEmptyString.unsafe("Heidelberg Speedmaster 52"),
      StationType.OffsetPress,
      MachineStatus.Online
    ),
    Machine(
      machLargeFmt1Id,
      NonEmptyString.unsafe("Mimaki JV300-160 Solvent"),
      StationType.LargeFormatPrinter,
      MachineStatus.Online
    ),
    Machine(
      machUvFlatbedId,
      NonEmptyString.unsafe("swissQprint Nyala UV"),
      StationType.LargeFormatPrinter,
      MachineStatus.Online
    ),
    Machine(
      machLaminatorId,
      NonEmptyString.unsafe("Komfi Delta 52 Laminator"),
      StationType.Laminator,
      MachineStatus.Online
    ),
    Machine(
      machCutterId,
      NonEmptyString.unsafe("Polar 78 Guillotine Cutter"),
      StationType.Cutter,
      MachineStatus.Online
    ),
    Machine(machFolderId, NonEmptyString.unsafe("MBO T530 Folding Machine"), StationType.Folder, MachineStatus.Online),
    Machine(
      machBinderId,
      NonEmptyString.unsafe("Horizon BQ-270 Perfect Binder"),
      StationType.Binder,
      MachineStatus.Online
    ),
    Machine(machDtgId, NonEmptyString.unsafe("Brother GTX Pro DTG"), StationType.GarmentPrinter, MachineStatus.Online),
    Machine(
      machScreenId,
      NonEmptyString.unsafe("MHM Synchroprint Screen Press"),
      StationType.ScreenPrinter,
      MachineStatus.Online
    ),
    Machine(
      machMaintenanceId,
      NonEmptyString.unsafe("Heidelberg Windmill (Maintenance)"),
      StationType.Letterpress,
      MachineStatus.Maintenance,
      "Scheduled roller service"
    )
  )

  // ── Working Hours ──────────────────────────────────────────────────────────
  val workingHours: WorkingHours = WorkingHours(
    workingDays = Set(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
    openTime = LocalTime.of(8, 0),
    closeTime = LocalTime.of(17, 0)
  )

  val speedPolicies: List[SpeedAvailabilityPolicy] = InMemoryManufacturing.defaultSpeedPolicies

object ManufacturingSampleWiring:

  def jobRepository: InMemoryProductionJobRepository < Sync =
    InMemoryManufacturing.jobRepository

  def resourceRepository(
      employees: List[Employee] = SampleManufacturing.employees,
      machines: List[Machine] = SampleManufacturing.machines,
      policies: List[SpeedAvailabilityPolicy] = SampleManufacturing.speedPolicies
  ): InMemoryShopResourceRepository < Sync =
    InMemoryManufacturing.resourceRepository(employees, machines, policies)

  def service(eventBus: EventBus): ManufacturingService < Sync =
    InMemoryManufacturing.service(
      eventBus,
      SampleManufacturing.employees,
      SampleManufacturing.machines,
      SampleManufacturing.speedPolicies
    )
