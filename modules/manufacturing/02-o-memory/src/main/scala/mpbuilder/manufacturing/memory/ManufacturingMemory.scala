package mpbuilder.manufacturing
package memory

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.manufacturing.core.{
  ManufacturingServiceLive,
  ProductionJob,
  ProductionJobRepository,
  ShopResourceRepository
}
import mpbuilder.shared.*

/** In-memory manufacturing repositories (every runtime uses them until manufacturing gets its own `02-o-db`). */
final class InMemoryProductionJobRepository(
    ref: Ref[IO, Map[JobId, ProductionJob]]
) extends ProductionJobRepository:

  override def findById(id: JobId): IO[Option[ProductionJob]] =
    ref.get.map(_.get(id))

  override def listActive: IO[List[ProductionJob]] =
    ref.get.map(_.values.filterNot(_.isAllWorkflowsCompleted).toList)

  override def save(job: ProductionJob): IO[Unit] =
    ref.update(_ + (job.id -> job))

final class InMemoryShopResourceRepository(
    employeesRef: Ref[IO, Map[EmployeeId, Employee]],
    machinesRef: Ref[IO, Map[MachineId, Machine]],
    policiesRef: Ref[IO, Map[(CategoryId, ManufacturingSpeed), SpeedAvailabilityPolicy]]
) extends ShopResourceRepository:

  override def findEmployee(id: EmployeeId): IO[Option[Employee]] =
    employeesRef.get.map(_.get(id))

  override def findMachine(id: MachineId): IO[Option[Machine]] =
    machinesRef.get.map(_.get(id))

  override def listMachines: IO[List[Machine]] =
    machinesRef.get.map(_.values.toList)

  override def findSpeedPolicy(categoryId: CategoryId, speed: ManufacturingSpeed): IO[Option[SpeedAvailabilityPolicy]] =
    policiesRef.get.map(_.get((categoryId, speed)))

/** In-memory manufacturing adapter: repositories and the `ManufacturingService` over them. */
object ManufacturingMemory:

  def jobRepository: IO[InMemoryProductionJobRepository] =
    IO.ref(Map.empty[JobId, ProductionJob]).map(new InMemoryProductionJobRepository(_))

  def resourceRepository(
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): IO[InMemoryShopResourceRepository] =
    for
      eRef <- IO.ref(employees.map(e => e.id -> e).toMap)
      mRef <- IO.ref(machines.map(m => m.id -> m).toMap)
      pRef <- IO.ref(policies.map(p => (p.categoryId, p.speed) -> p).toMap)
    yield new InMemoryShopResourceRepository(eRef, mRef, pRef)

  def service(
      eventBus: EventBus,
      employees: List[Employee] = Nil,
      machines: List[Machine] = Nil,
      policies: List[SpeedAvailabilityPolicy] = Nil
  ): IO[ManufacturingService] =
    for
      jobs      <- jobRepository
      resources <- resourceRepository(employees, machines, policies)
    yield ManufacturingServiceLive.make(jobs, resources, eventBus)
