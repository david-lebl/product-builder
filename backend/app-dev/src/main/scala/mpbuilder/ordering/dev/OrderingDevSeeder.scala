package mpbuilder.ordering
package dev

import db.OrderingDb
import kyo.*
import mpbuilder.ordering.sample.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.platform.db.Database

object OrderingDevSeeder:
  /** Seeds delivery/bank settings and the 4 demo orders on an empty database. */
  def seedIfEmpty(db: Database): Boolean < Async =
    OrderingDb.seedIfEmpty(
      db,
      pickups = SampleDeliveryCatalog.pickupLocations,
      couriers = SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten.toList,
      bankAccounts = SampleDeliveryCatalog.bankAccounts,
      orders = SampleSeedOrders.initialOrders
    )
