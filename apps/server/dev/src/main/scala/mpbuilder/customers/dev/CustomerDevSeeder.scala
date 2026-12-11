package mpbuilder.customers
package dev

import db.CustomersDb
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.platform.db.Database

object CustomerDevSeeder:
  /** Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded. */
  def seedIfEmpty(db: Database): IO[Boolean] =
    val repo = CustomersDb.repository(db)
    repo.search(CustomerFilter()).flatMap { existing =>
      if existing.nonEmpty then IO.pure(false)
      else SampleCustomers.all.traverse_(repo.save).flatMap(_ => IO.pure(true))
    }
