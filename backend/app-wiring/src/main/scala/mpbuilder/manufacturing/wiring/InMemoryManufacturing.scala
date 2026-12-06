package mpbuilder.manufacturing
package wiring

import kyo.*
import mpbuilder.catalog.sample.SampleCatalog.*
import mpbuilder.manufacturing.core.{ManufacturingServiceLive, ProductionJob, ProductionJobRepository, ShopResourceRepository}
import mpbuilder.shared.*

/** Temporary in-memory persistence for `manufacturing` until it gains its own `02-o-db` PostgreSQL adapter. */
final class InMemoryProductionJobRepository(
    ref: AtomicRef[Map[JobId, ProductionJob]],
) extends ProductionJobRepository:

  override def findById(id: JobId): Option[ProductionJob] < Async =
    ref.get.map(_.get(id))

  override def listActive: List[ProductionJob] < Async =
    ref.get.map(_.values.filterNot(_.isAllWorkflowsCompleted).toList)

  override def save(job: ProductionJob): Unit < Async =
    ref.update(_ + (job.id -> job))

final class InMemoryShopResourceRepository(
    employeesRef: AtomicRef[Map[EmployeeId, Employee]],
    machinesRef: AtomicRef[Map[MachineId, Machine]],
    policiesRef: AtomicRef[Map[(CategoryId, ManufacturingSpeed), SpeedAvailabilityPolicy]],
) extends ShopResourceRepository:

  override def findEmployee(id: EmployeeId): Option[Employee] < Async =
    employeesRef.get.map(_.get(id))

  override def findMachine(id: MachineId): Option[Machine] < Async =
    machinesRef.get.map(_.get(id))

  override def listMachines: List[Machine] < Async =
    machinesRef.get.map(_.values.toList)

  override def findSpeedPolicy(categoryId: CategoryId, speed: ManufacturingSpeed): Option[SpeedAvailabilityPolicy] < Async =
    policiesRef.get.map(_.get((categoryId, speed)))

/** Default express-speed availability rules matching the catalog categories. */
object DefaultSpeedPolicies:
  val all: List[SpeedAvailabilityPolicy] = List(
    // Sheet & bound categories: Express max 2000 units, no custom embossing/foil rush dies
    SpeedAvailabilityPolicy(businessCardsId, ManufacturingSpeed.Express, maxQuantity = Some(2000), blockedFinishOps = Set(FinishingOperation.EmbossingOrFoil)),
    SpeedAvailabilityPolicy(flyersId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(brochuresId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(bookletsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(postcardsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(stickersId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(calendarsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    // Large format & packaging: Express max 500 units
    SpeedAvailabilityPolicy(bannersId, ManufacturingSpeed.Express, maxQuantity = Some(500)),
    SpeedAvailabilityPolicy(rollUpsId, ManufacturingSpeed.Express, maxQuantity = Some(500)),
    SpeedAvailabilityPolicy(packagingId, ManufacturingSpeed.Express, maxQuantity = Some(500)),
  )

object InMemoryManufacturing:

  def jobRepository: InMemoryProductionJobRepository < Sync =
    AtomicRef.init(Map.empty[JobId, ProductionJob]).map(new InMemoryProductionJobRepository(_))

  def resourceRepository(
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = DefaultSpeedPolicies.all,
  ): InMemoryShopResourceRepository < Sync =
    for
      eRef <- AtomicRef.init(employees.map(e => e.id -> e).toMap)
      mRef <- AtomicRef.init(machines.map(m => m.id -> m).toMap)
      pRef <- AtomicRef.init(policies.map(p => (p.categoryId, p.speed) -> p).toMap)
    yield new InMemoryShopResourceRepository(eRef, mRef, pRef)

  def service(
      eventBus: EventBus,
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = DefaultSpeedPolicies.all,
  ): ManufacturingService < Sync =
    for
      jobs      <- jobRepository
      resources <- resourceRepository(employees, machines, policies)
    yield ManufacturingServiceLive.make(jobs, resources, eventBus)
