package mpbuilder.customers
package dev

import db.CustomersDb
import kyo.*
import mpbuilder.customers.sample.SampleCustomers
import mpbuilder.platform.db.Database

object CustomerDevSeeder:
  /** Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded. */
  def seedIfEmpty(db: Database): Boolean < Async =
    val repo = CustomersDb.repository(db)
    repo.search(CustomerFilter()).map { existing =>
      if existing.nonEmpty then false
      else Kyo.foreachDiscard(SampleCustomers.all)(repo.save).andThen(true)
    }
