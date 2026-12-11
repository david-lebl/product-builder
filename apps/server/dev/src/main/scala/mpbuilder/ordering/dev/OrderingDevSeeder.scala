package mpbuilder.ordering
package dev

import db.OrderingDb
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.platform.db.Database

object OrderingDevSeeder:
  /** Seeds delivery/bank settings and the 4 demo orders on an empty database. */
  def seedIfEmpty(db: Database): IO[Boolean] =
    OrderingDb.seedIfEmpty(
      db,
      pickups = SampleDeliveryCatalog.pickupLocations,
      couriers = SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten.toList,
      bankAccounts = SampleDeliveryCatalog.bankAccounts,
      orders = SampleSeedOrders.initialOrders
    )
