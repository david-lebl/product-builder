package mpbuilder.ordering
package dev

import db.OrderingDb
import kyo.*
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.platform.db.Database
import mpbuilder.shared.CallContext

object OrderingDevSeeder:
  /** Seeds delivery/bank settings and the 4 demo orders on an empty database. */
  def seedIfEmpty(db: Database)(using Frame): Boolean < Async =
    CallContext.asSystem("dev-seeder") {
      OrderingDb.seedIfEmpty(
        db,
        pickups = SampleDeliveryCatalog.pickupLocations,
        couriers = SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten.toList,
        bankAccounts = SampleDeliveryCatalog.bankAccounts,
        orders = SampleSeedOrders.initialOrders
      )
    }
