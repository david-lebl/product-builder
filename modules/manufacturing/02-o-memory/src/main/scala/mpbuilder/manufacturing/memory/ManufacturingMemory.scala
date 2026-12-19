package mpbuilder.manufacturing
package memory

import mpbuilder.manufacturing.core.{
  ManufacturingServiceLive,
  ProductionJob,
  ProductionJobRepository,
  ShopResourceRepository
}
import mpbuilder.shared.*

import java.util.concurrent.atomic.AtomicReference

/** In-memory manufacturing repositories (every runtime uses them until manufacturing gets its own `02-o-db`). */
final class InMemoryProductionJobRepository(
    ref: AtomicReference[Map[JobId, ProductionJob]]
) extends ProductionJobRepository:

  override def findById(id: JobId): Option[ProductionJob] =
    ref.get().get(id)

  override def listActive: List[ProductionJob] =
    ref.get().values.filterNot(_.isAllWorkflowsCompleted).toList

  override def save(job: ProductionJob): Unit =
    ref.update(_ + (job.id -> job))

final class InMemoryShopResourceRepository(
    employeesRef: AtomicReference[Map[EmployeeId, Employee]],
    machinesRef: AtomicReference[Map[MachineId, Machine]],
    policiesRef: AtomicReference[Map[(CategoryId, ManufacturingSpeed), SpeedAvailabilityPolicy]]
) extends ShopResourceRepository:

  override def findEmployee(id: EmployeeId): Option[Employee] =
    employeesRef.get().get(id)

  override def findMachine(id: MachineId): Option[Machine] =
    machinesRef.get().get(id)

  override def listMachines: List[Machine] =
    machinesRef.get().values.toList

  override def findSpeedPolicy(
      categoryId: CategoryId,
      speed: ManufacturingSpeed
  ): Option[SpeedAvailabilityPolicy] =
    policiesRef.get().get((categoryId, speed))

/** In-memory manufacturing adapter: repositories and the `ManufacturingService` over them. */
object ManufacturingMemory:

  def jobRepository: InMemoryProductionJobRepository =
    new InMemoryProductionJobRepository(new AtomicReference(Map.empty[JobId, ProductionJob]))

  def resourceRepository(
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): InMemoryShopResourceRepository =
    new InMemoryShopResourceRepository(
      new AtomicReference(employees.map(e => e.id -> e).toMap),
      new AtomicReference(machines.map(m => m.id -> m).toMap),
      new AtomicReference(policies.map(p => (p.categoryId, p.speed) -> p).toMap)
    )

  def service(
      eventBus: EventBus,
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): ManufacturingService =
    ManufacturingServiceLive.make(jobRepository, resourceRepository(employees, machines, policies), eventBus)
