package mpbuilder.customers
package dev

import db.CustomersDb
import kyo.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.platform.db.Database
import mpbuilder.shared.CallContext

object CustomerDevSeeder:
  /** Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded. */
  def seedIfEmpty(db: Database)(using Frame): Boolean < Async =
    val repo = CustomersDb.repository(db)
    CallContext.asSystem("dev-seeder") {
      repo.search(CustomerFilter()).map { existing =>
        if existing.nonEmpty then false
        else Kyo.foreachDiscard(SampleCustomers.all)(repo.save).andThen(true)
      }
    }
