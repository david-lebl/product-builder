package mpbuilder.customers.memory

import mpbuilder.customers.*
import mpbuilder.customers.core.{Customer, CustomerRepository, CustomerSearch, CustomerServiceLive}
import mpbuilder.shared.*
import kyo.*

final class InMemoryCustomerRepository(
    ref: AtomicRef[Map[CustomerId, Customer]]
) extends CustomerRepository:

  override def findById(id: CustomerId): Option[Customer] < Async =
    ref.get.map(_.get(id))

  override def findByEmail(email: EmailAddress): Option[Customer] < Async =
    ref.get.map(_.values.find(_.contact.email == email))

  override def findByRegistrationNumber(regNo: NonEmptyString): Option[Customer] < Async =
    val normalized = regNo.value.trim.replaceAll("\\s+", "")
    ref.get.map(_.values.find(_.company.exists(_.registrationNumber.value.trim.replaceAll("\\s+", "") == normalized)))

  override def findByVatId(vatId: NonEmptyString): Option[Customer] < Async =
    val normalized = vatId.value.trim.replaceAll("\\s+", "").toUpperCase
    ref.get.map(
      _.values.find(_.company.flatMap(_.vatId).exists(_.value.trim.replaceAll("\\s+", "").toUpperCase == normalized))
    )

  override def save(customer: Customer): Unit < Async =
    ref.update(_ + (customer.id -> customer))

  override def search(filter: CustomerFilter): List[Customer] < Async =
    ref.get.map(all => CustomerSearch(filter, all.values))

/** In-memory customers adapter: the repository and the `CustomerService` over it, starting from `initial`. */
object CustomerMemory:

  def repository(initial: List[Customer] = Nil): InMemoryCustomerRepository < Sync =
    AtomicRef.init(initial.map(c => c.id -> c).toMap).map(new InMemoryCustomerRepository(_))

  def service(eventBus: EventBus, initial: List[Customer] = Nil): CustomerService < Sync =
    repository(initial).map(CustomerServiceLive.make(_, eventBus))
