package mpbuilder.customers
package dev

import db.CustomersDb
import zio.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.platform.db.Database

object CustomerDevSeeder:
  /** Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded. */
  def seedIfEmpty(db: Database): UIO[Boolean] =
    val repo = CustomersDb.repository(db)
    repo.search(CustomerFilter()).flatMap { existing =>
      if existing.nonEmpty then ZIO.succeed(false)
      else ZIO.foreachDiscard(SampleCustomers.all)(repo.save).as(true)
    }
