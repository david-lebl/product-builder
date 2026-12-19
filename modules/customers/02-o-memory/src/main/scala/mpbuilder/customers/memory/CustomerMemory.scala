package mpbuilder.customers.memory

import mpbuilder.customers.*
import mpbuilder.customers.core.{Customer, CustomerRepository, CustomerSearch, CustomerServiceLive}
import mpbuilder.shared.*

import java.util.concurrent.atomic.AtomicReference

final class InMemoryCustomerRepository(
    ref: AtomicReference[Map[CustomerId, Customer]]
) extends CustomerRepository:

  override def findById(id: CustomerId): Option[Customer] =
    ref.get().get(id)

  override def findByEmail(email: EmailAddress): Option[Customer] =
    ref.get().values.find(_.contact.email == email)

  override def findByRegistrationNumber(regNo: NonEmptyString): Option[Customer] =
    val normalized = regNo.value.trim.replaceAll("\\s+", "")
    ref.get().values.find(_.company.exists(_.registrationNumber.value.trim.replaceAll("\\s+", "") == normalized))

  override def findByVatId(vatId: NonEmptyString): Option[Customer] =
    val normalized = vatId.value.trim.replaceAll("\\s+", "").toUpperCase
    ref
      .get()
      .values
      .find(_.company.flatMap(_.vatId).exists(_.value.trim.replaceAll("\\s+", "").toUpperCase == normalized))

  override def save(customer: Customer): Unit =
    ref.update(_ + (customer.id -> customer))

  override def search(filter: CustomerFilter): List[Customer] =
    CustomerSearch(filter, ref.get().values)

/** In-memory customers adapter: the repository and the `CustomerService` over it, starting from `initial`. */
object CustomerMemory:

  def repository(initial: List[Customer] = Nil): InMemoryCustomerRepository =
    new InMemoryCustomerRepository(new AtomicReference(initial.map(c => c.id -> c).toMap))

  def service(eventBus: EventBus, initial: List[Customer] = Nil): CustomerService =
    CustomerServiceLive.make(repository(initial), eventBus)
