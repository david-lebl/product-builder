package mpbuilder.customers
package dev

import db.CustomersDb
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.platform.db.Database

object CustomerDevSeeder:
  /** Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded. */
  def seedIfEmpty(db: Database): Boolean =
    val repo = CustomersDb.repository(db)
    if repo.search(CustomerFilter()).nonEmpty then false
    else
      SampleCustomers.all.foreach(repo.save)
      true
