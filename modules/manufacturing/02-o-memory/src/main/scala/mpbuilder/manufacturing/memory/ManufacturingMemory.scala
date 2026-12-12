package mpbuilder.manufacturing
package memory

import kyo.*
import mpbuilder.manufacturing.core.{
  ManufacturingServiceLive,
  ProductionJob,
  ProductionJobRepository,
  ShopResourceRepository
}
import mpbuilder.shared.*

/** In-memory manufacturing repositories (every runtime uses them until manufacturing gets its own `02-o-db`). */
final class InMemoryProductionJobRepository(
    ref: AtomicRef[Map[JobId, ProductionJob]]
) extends ProductionJobRepository:

  override def findById(id: JobId): AppIO[Option[ProductionJob]] =
    ref.get.map(_.get(id))

  override def listActive: AppIO[List[ProductionJob]] =
    ref.get.map(_.values.filterNot(_.isAllWorkflowsCompleted).toList)

  override def save(job: ProductionJob): AppIO[Unit] =
    ref.update(_ + (job.id -> job))

final class InMemoryShopResourceRepository(
    employeesRef: AtomicRef[Map[EmployeeId, Employee]],
    machinesRef: AtomicRef[Map[MachineId, Machine]],
    policiesRef: AtomicRef[Map[(CategoryId, ManufacturingSpeed), SpeedAvailabilityPolicy]]
) extends ShopResourceRepository:

  override def findEmployee(id: EmployeeId): AppIO[Option[Employee]] =
    employeesRef.get.map(_.get(id))

  override def findMachine(id: MachineId): AppIO[Option[Machine]] =
    machinesRef.get.map(_.get(id))

  override def listMachines: AppIO[List[Machine]] =
    machinesRef.get.map(_.values.toList)

  override def findSpeedPolicy(
      categoryId: CategoryId,
      speed: ManufacturingSpeed
  ): AppIO[Option[SpeedAvailabilityPolicy]] =
    policiesRef.get.map(_.get((categoryId, speed)))

/** In-memory manufacturing adapter: repositories and the `ManufacturingService` over them. */
object ManufacturingMemory:

  def jobRepository: InMemoryProductionJobRepository < Sync =
    AtomicRef.init(Map.empty[JobId, ProductionJob]).map(new InMemoryProductionJobRepository(_))

  def resourceRepository(
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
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
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): ManufacturingService < Sync =
    for
      jobs      <- jobRepository
      resources <- resourceRepository(employees, machines, policies)
    yield ManufacturingServiceLive.make(jobs, resources, eventBus)
