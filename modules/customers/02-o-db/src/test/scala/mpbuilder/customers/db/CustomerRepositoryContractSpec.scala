package mpbuilder.customers
package db

import core.*
import mpbuilder.testkit.OxSpec
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.customers.memory.CustomerMemory
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import ox.{Ox, supervised}

class CustomerRepositoryContractSpec extends OxSpec:

  private type Fresh = Ox ?=> CustomerRepository

  private def inMemory: Fresh = CustomerMemory.repository()
  private def postgres: Fresh = CustomersDb.repository(PostgresTestSupport.database(List(CustomersDb.migrations)))

  private def contract(label: String, make: Fresh): Unit =
    def fresh(using Ox): CustomerRepository = make
    label - {
      "all sample customers round-trip and list newest first" in supervised {
        val repo = fresh
        SampleCustomers.all.foreach(repo.save)
        val all  = repo.search(CustomerFilter())
        val byId = SampleCustomers.all.map(c => repo.findById(c.id))
        assert(all == CustomerSearch(CustomerFilter(), SampleCustomers.all))
        assert(all.map(_.createdAt) == all.map(_.createdAt).sorted.reverse)
        assert(byId == SampleCustomers.all.map(Some(_)))
      }

      "search agrees with the reference CustomerFilter semantics" in supervised {
        val b2b   = SampleCustomers.all.find(_.company.exists(_.vatId.isDefined)).get
        val co    = b2b.company.get
        val extra = ContactPerson(
          NonEmptyString.unsafe("Zdeňka"),
          NonEmptyString.unsafe("Šťastná"),
          EmailAddress.unsafe("zdenka@tiskarna.cz")
        )
        val tagged    = b2b.copy(tags = Set("Velkoodběratel", "vip"), additionalContacts = List(extra))
        val customers = SampleCustomers.all.map(c => if c.id == b2b.id then tagged else c)
        val filters   = List(
          CustomerFilter(),
          CustomerFilter(status = Some(CustomerStatus.Active)),
          CustomerFilter(status = Some(CustomerStatus.PendingApproval)),
          CustomerFilter(segment = Some(b2b.segment)),
          CustomerFilter(tier = Some(b2b.tier)),
          CustomerFilter(query = Some(b2b.id.value.takeRight(3).toUpperCase)),
          CustomerFilter(query = Some(s" ${b2b.contact.email.value.toUpperCase} ")),
          CustomerFilter(query = Some(s"${b2b.contact.firstName.value} ${b2b.contact.lastName.value}".toLowerCase)),
          CustomerFilter(query = Some("ZDEŇKA ŠŤ")),
          CustomerFilter(query = Some("zdenka@tiskarna")),
          CustomerFilter(query = Some(co.legalName.value.drop(1).toUpperCase)),
          CustomerFilter(query = Some(co.registrationNumber.value)),
          CustomerFilter(query = co.vatId.map(_.value.toLowerCase)),
          CustomerFilter(query = Some("odběr")),
          CustomerFilter(query = Some("%")),
          CustomerFilter(
            segment = Some(b2b.segment),
            tier = Some(b2b.tier),
            status = Some(b2b.status),
            query = Some("vip")
          )
        )
        val repo = fresh
        customers.foreach(repo.save)
        val results = filters.map(repo.search)
        assert(results.map(_.map(_.id)) == filters.map(f => CustomerSearch(f, customers).map(_.id)))
        assert(List(6, 7, 8, 9, 10, 11, 12, 13, 15).forall(i => results(i).exists(_.id == b2b.id)))
        assert(results(14).isEmpty)
      }

      "lookup by email, whitespace-insensitive IČO and case-insensitive DIČ" in supervised {
        val b2b   = SampleCustomers.all.find(_.company.exists(_.vatId.isDefined)).get
        val co    = b2b.company.get
        val repo  = fresh
        SampleCustomers.all.foreach(repo.save)
        val email = repo.findByEmail(b2b.contact.email)
        val regNo = repo.findByRegistrationNumber(
          NonEmptyString.unsafe(" " + co.registrationNumber.value.flatMap(ch => s"$ch "))
        )
        val vat  = repo.findByVatId(NonEmptyString.unsafe(co.vatId.get.value.toLowerCase))
        val none = repo.findByEmail(EmailAddress.unsafe("missing@nowhere.cz"))
        assert(email.map(_.id).contains(b2b.id))
        assert(regNo.map(_.id).contains(b2b.id))
        assert(vat.map(_.id).contains(b2b.id))
        assert(none.isEmpty)
      }

      "save overwrites an existing customer (status / tier changes)" in supervised {
        val c    = SampleCustomers.all.head
        val repo = fresh
        repo.save(c)
        repo.save(c.copy(tier = CustomerTier.Platinum, tags = Set("vip")))
        val back = repo.findById(c.id)
        val all  = repo.search(CustomerFilter())
        assert(back.map(_.tier).contains(CustomerTier.Platinum))
        assert(back.map(_.tags).contains(Set("vip")))
        assert(all.size == 1)
      }
    }

  "Customer repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
