package mpbuilder.manufacturing
package memory

import zio.*
import mpbuilder.manufacturing.core.{
  ManufacturingServiceLive,
  ProductionJob,
  ProductionJobRepository,
  ShopResourceRepository
}
import mpbuilder.shared.*

/** In-memory manufacturing repositories (every runtime uses them until manufacturing gets its own `02-o-db`). */
final class InMemoryProductionJobRepository(
    ref: Ref[Map[JobId, ProductionJob]]
) extends ProductionJobRepository:

  override def findById(id: JobId): UIO[Option[ProductionJob]] =
    ref.get.map(_.get(id))

  override def listActive: UIO[List[ProductionJob]] =
    ref.get.map(_.values.filterNot(_.isAllWorkflowsCompleted).toList)

  override def save(job: ProductionJob): UIO[Unit] =
    ref.update(_ + (job.id -> job))

final class InMemoryShopResourceRepository(
    employeesRef: Ref[Map[EmployeeId, Employee]],
    machinesRef: Ref[Map[MachineId, Machine]],
    policiesRef: Ref[Map[(CategoryId, ManufacturingSpeed), SpeedAvailabilityPolicy]]
) extends ShopResourceRepository:

  override def findEmployee(id: EmployeeId): UIO[Option[Employee]] =
    employeesRef.get.map(_.get(id))

  override def findMachine(id: MachineId): UIO[Option[Machine]] =
    machinesRef.get.map(_.get(id))

  override def listMachines: UIO[List[Machine]] =
    machinesRef.get.map(_.values.toList)

  override def findSpeedPolicy(
      categoryId: CategoryId,
      speed: ManufacturingSpeed
  ): UIO[Option[SpeedAvailabilityPolicy]] =
    policiesRef.get.map(_.get((categoryId, speed)))

/** In-memory manufacturing adapter: repositories and the `ManufacturingService` over them. */
object ManufacturingMemory:

  def jobRepository: UIO[InMemoryProductionJobRepository] =
    Ref.make(Map.empty[JobId, ProductionJob]).map(new InMemoryProductionJobRepository(_))

  def resourceRepository(
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): UIO[InMemoryShopResourceRepository] =
    for
      eRef <- Ref.make(employees.map(e => e.id -> e).toMap)
      mRef <- Ref.make(machines.map(m => m.id -> m).toMap)
      pRef <- Ref.make(policies.map(p => (p.categoryId, p.speed) -> p).toMap)
    yield new InMemoryShopResourceRepository(eRef, mRef, pRef)

  def service(
      eventBus: EventBus,
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): UIO[ManufacturingService] =
    for
      jobs      <- jobRepository
      resources <- resourceRepository(employees, machines, policies)
    yield ManufacturingServiceLive.make(jobs, resources, eventBus)
