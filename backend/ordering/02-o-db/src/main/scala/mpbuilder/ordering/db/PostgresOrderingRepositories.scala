package mpbuilder.ordering
package db

import core.*
import kyo.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.{Database, DbError, DbIO, MigrationSet, SqlColumns, SqlWhere}
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Row shapes & column codecs of the `ordering` schema (column names are the snake_case field names).
  *
  * Only the frozen [[ProductSnapshot]] of a line and localized display texts are stored as JSONB.
  */
private[ordering] object OrderingRows:
  given SqlNaming = SqlNaming.SnakeCase

  given SqlSchema.Column[OrderLineId]      = SqlColumns.text("OrderLineId")(OrderLineId(_))(_.value)
  given SqlSchema.Column[OrderNumber]      = SqlColumns.text("OrderNumber")(OrderNumber(_))(_.value)
  given SqlSchema.Column[DeliveryOptionId] = SqlColumns.text("DeliveryOptionId")(DeliveryOptionId(_))(_.value)
  given SqlSchema.Column[PaymentMethod]    = SqlColumns.enumName("PaymentMethod", PaymentMethod.values)
  given SqlSchema.Column[PaymentStatus]    = SqlColumns.enumName("PaymentStatus", PaymentStatus.values)
  given SqlSchema.Column[OrderStatusKind]  = SqlColumns.enumName("OrderStatusKind", OrderStatusKind.values)
  given SqlSchema.Column[ProductSnapshot]  = Sql.jsonColumn
  given SqlSchema.Column[LocalizedString]  = Sql.jsonColumn

  // ── Order status (kind + OnHold / Cancelled reason) ──────────────────────────

  def statusColumns(s: OrderStatus): (OrderStatusKind, Option[NonEmptyString]) = s match
    case OrderStatus.OnHold(reason)    => (s.kind, Some(reason))
    case OrderStatus.Cancelled(reason) => (s.kind, Some(reason))
    case other                         => (other.kind, None)

  def statusOf(kind: OrderStatusKind, reason: Option[NonEmptyString]): OrderStatus =
    def why = reason.getOrElse(throw new IllegalStateException(s"Order status $kind requires a reason"))
    kind match
      case OrderStatusKind.Placed           => OrderStatus.Placed
      case OrderStatusKind.AwaitingPayment  => OrderStatus.AwaitingPayment
      case OrderStatusKind.Confirmed        => OrderStatus.Confirmed
      case OrderStatusKind.Accepted         => OrderStatus.Accepted
      case OrderStatusKind.InProduction     => OrderStatus.InProduction
      case OrderStatusKind.ReadyForDispatch => OrderStatus.ReadyForDispatch
      case OrderStatusKind.Dispatched       => OrderStatus.Dispatched
      case OrderStatusKind.Completed        => OrderStatus.Completed
      case OrderStatusKind.OnHold           => OrderStatus.OnHold(why)
      case OrderStatusKind.Cancelled        => OrderStatus.Cancelled(why)

  // ── Lines (shared by carts & orders; `parent_id` is the cart / order id) ─────

  final case class LineRow(
      parentId: String,
      lineId: OrderLineId,
      product: ProductSnapshot,
      runQuantity: Quantity,
      versionCount: VersionCount,
      speed: ManufacturingSpeed,
      copies: Quantity,
      weightGrams: Option[BigDecimal],
      specNote: Option[String],
      productionNote: Option[String],
      quoteId: QuoteId,
      pricelistId: PricelistId,
      pricelistVersion: Version,
      priceCurrency: Currency,
      unitNet: Money,
      taxRate: TaxRate,
      unitTax: Money,
      unitGross: Money,
  ):
    def price: LinePriceSnapshot =
      LinePriceSnapshot(quoteId, pricelistId, pricelistVersion, priceCurrency, unitNet, taxRate, unitTax, unitGross)

  final case class ArtworkLinkRow(parentId: String, lineId: OrderLineId, componentKey: ComponentKey, artworkId: ArtworkId)

  /** Selects the lines (and their artwork links) of the given parents, in line order. */
  def loadLines(table: String, parentCol: String, specNote: Boolean, parentIds: Chunk[String])(using
      Frame
  ): (List[LineRow], Map[(String, OrderLineId), Map[ComponentKey, ArtworkId]]) < (DB & Abort[SqlException]) =
    val specCol = if specNote then "spec_note" else "NULL::text AS spec_note"
    for
      lines <- (Sql.Fragment.lit[Any](
                 s"""SELECT $parentCol AS parent_id, line_id, product, run_quantity, version_count, speed, copies,
                            weight_grams, $specCol, production_note, quote_id, pricelist_id, pricelist_version,
                            price_currency, unit_net, tax_rate, unit_tax, unit_gross
                     FROM ordering.$table WHERE $parentCol = ANY("""
               ) ++ sql"$parentIds" ++ Sql.Fragment.lit(s") ORDER BY $parentCol, position")).as[LineRow].run
      links <- (Sql.Fragment.lit[Any](
                 s"""SELECT $parentCol AS parent_id, line_id, component_key, artwork_id
                     FROM ordering.${table.stripSuffix("s")}_artworks WHERE $parentCol = ANY("""
               ) ++ sql"$parentIds" ++ Sql.Fragment.lit(")")).as[ArtworkLinkRow].run
    yield (lines.toList, links.toList.groupMap(l => (l.parentId, l.lineId))(l => l.componentKey -> l.artworkId).view.mapValues(_.toMap).toMap)

  /** Replaces all lines (and artwork links) of one parent. */
  def replaceLines(table: String, parentCol: String, parentId: String, lines: List[LineRow], artworks: List[ArtworkLinkRow])(using
      Frame
  ): Unit < (DB & Abort[SqlException]) =
    for
      _ <- (Sql.Fragment.lit[Any](s"DELETE FROM ordering.$table WHERE $parentCol = ") ++ sql"$parentId").execute
      _ <- Kyo.foreachDiscard(lines.zipWithIndex) { (l, position) =>
             (Sql.Fragment.lit[Any](
               s"""INSERT INTO ordering.$table
                     ($parentCol, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                      ${if table == "order_lines" then "spec_note, " else ""}production_note, quote_id, pricelist_id,
                      pricelist_version, price_currency, unit_net, tax_rate, unit_tax, unit_gross) """
             ) ++ sql"""VALUES (${l.parentId}, ${l.lineId}, $position, ${l.product}, ${l.runQuantity}, ${l.versionCount},
                                ${l.speed}, ${l.copies}, ${l.weightGrams}, """
               ++ (if table == "order_lines" then sql"${l.specNote}, " else Sql.Fragment.empty[Any])
               ++ sql"""${l.productionNote}, ${l.quoteId}, ${l.pricelistId}, ${l.pricelistVersion}, ${l.priceCurrency},
                       ${l.unitNet}, ${l.taxRate}, ${l.unitTax}, ${l.unitGross})""").execute
           }
      _ <- Kyo.foreachDiscard(artworks) { a =>
             (Sql.Fragment.lit[Any](
               s"INSERT INTO ordering.${table.stripSuffix("s")}_artworks ($parentCol, line_id, component_key, artwork_id) "
             ) ++ sql"VALUES (${a.parentId}, ${a.lineId}, ${a.componentKey}, ${a.artworkId})").execute
           }
    yield ()

  def lineRow(
      parentId: String,
      lineId: OrderLineId,
      product: ProductSnapshot,
      runQuantity: Quantity,
      versionCount: VersionCount,
      speed: ManufacturingSpeed,
      copies: Quantity,
      weightGrams: Option[BigDecimal],
      specNote: Option[String],
      productionNote: Option[String],
      p: LinePriceSnapshot,
  ): LineRow =
    LineRow(
      parentId, lineId, product, runQuantity, versionCount, speed, copies, weightGrams, specNote, productionNote,
      p.quoteId, p.pricelistId, p.pricelistVersion, p.currency, p.netAmount, p.taxRate, p.taxAmount, p.grossAmount,
    )

  def artworkRows(parentId: String, lineId: OrderLineId, artworks: Map[ComponentKey, ArtworkId]): List[ArtworkLinkRow] =
    artworks.toList.sortBy(_._1.value).map((k, a) => ArtworkLinkRow(parentId, lineId, k, a))

  // ── Carts ────────────────────────────────────────────────────────────────────

  final case class CartRow(
      ownerKind: String,
      ownerRef: String,
      currency: Currency,
      promoCodeId: Option[DiscountCodeId],
      promoCode: Option[NonEmptyString],
      promoDiscountNet: Option[Money],
      promoFreeDelivery: Option[Boolean],
  )

  final case class CartLineRow(
      lineId: OrderLineId,
      product: ProductSnapshot,
      runQuantity: Quantity,
      versionCount: VersionCount,
      speed: ManufacturingSpeed,
      copies: Quantity,
      weightGrams: Option[BigDecimal],
      productionNote: Option[String],
      quoteId: QuoteId,
      pricelistId: PricelistId,
      pricelistVersion: Version,
      priceCurrency: Currency,
      unitNet: Money,
      taxRate: TaxRate,
      unitTax: Money,
      unitGross: Money,
  ):
    def price: LinePriceSnapshot =
      LinePriceSnapshot(quoteId, pricelistId, pricelistVersion, priceCurrency, unitNet, taxRate, unitTax, unitGross)

  final case class CartArtworkRow(lineId: OrderLineId, componentKey: ComponentKey, artworkId: ArtworkId)

  def promoOf(id: Option[DiscountCodeId], code: Option[NonEmptyString], discount: Option[Money], free: Option[Boolean]) =
    for i <- id; c <- code; d <- discount yield AppliedPromoSnapshot(i, c, d, free.getOrElse(false))

  // ── Orders ───────────────────────────────────────────────────────────────────

  final case class OrderRow(
      id: OrderId,
      orderNumber: OrderNumber,
      status: OrderStatusKind,
      statusReason: Option[NonEmptyString],
      previousStatus: Option[OrderStatusKind],
      previousStatusReason: Option[NonEmptyString],
      placedAt: Instant,
      customerNote: Option[String],
      customerId: Option[CustomerId],
      customerSegment: CustomerSegment,
      customerName: NonEmptyString,
      customerEmail: EmailAddress,
      customerPhone: Option[NonEmptyString],
      companyName: Option[NonEmptyString],
      companyRegNo: Option[NonEmptyString],
      companyVatId: Option[NonEmptyString],
      billingStreet: NonEmptyString,
      billingCity: NonEmptyString,
      billingPostalCode: NonEmptyString,
      billingCountryCode: NonEmptyString,
      deliveryKind: String,
      pickupLocationId: Option[NonEmptyString],
      courierServiceId: Option[NonEmptyString],
      shippingStreet: Option[NonEmptyString],
      shippingCity: Option[NonEmptyString],
      shippingPostalCode: Option[NonEmptyString],
      shippingCountryCode: Option[NonEmptyString],
      shippingFeeNet: Option[Money],
      shippingTaxRate: Option[TaxRate],
      paymentMethod: PaymentMethod,
      paymentStatus: PaymentStatus,
      paymentReference: Option[String],
      paymentConfirmedAt: Option[Instant],
      currency: Currency,
      linesNetTotal: Money,
      shippingNet: Money,
      promoDiscountNet: Money,
      taxTotal: Money,
      grandTotalGross: Money,
      promoCodeId: Option[DiscountCodeId],
      promoCode: Option[NonEmptyString],
      promoDiscountSnapshot: Option[Money],
      promoFreeDelivery: Option[Boolean],
  ):
    def delivery: DeliverySelection = deliveryKind match
      case "Courier" =>
        DeliverySelection.Courier(
          courierServiceId.get,
          Address(shippingStreet.get, shippingCity.get, shippingPostalCode.get, shippingCountryCode.get),
          shippingFeeNet.get,
          shippingTaxRate.get,
        )
      case _ => DeliverySelection.ShopPickup(pickupLocationId.get)

  final case class StatusEventRow(
      orderId: OrderId,
      fromStatus: Option[OrderStatusKind],
      fromReason: Option[NonEmptyString],
      toStatus: OrderStatusKind,
      toReason: Option[NonEmptyString],
      actorKind: String,
      actorRef: Option[String],
      actorName: Option[NonEmptyString],
      note: Option[String],
      occurredAt: Instant,
  ):
    def toEvent: OrderStatusEvent =
      val actor = actorKind match
        case "Customer" =>
          OrderActor.Customer(actorRef.map(r => SqlColumns.decoded("CustomerId", CustomerId(r))), actorName.get)
        case "Employee" => OrderActor.Employee(SqlColumns.decoded("EmployeeId", EmployeeId(actorRef.get)), actorName)
        case _          => OrderActor.System
      OrderStatusEvent(fromStatus.map(statusOf(_, fromReason)), statusOf(toStatus, toReason), actor, note, occurredAt)

  def actorColumns(a: OrderActor): (String, Option[String], Option[NonEmptyString]) = a match
    case OrderActor.System             => ("System", None, None)
    case OrderActor.Customer(id, name) => ("Customer", id.map(_.value), Some(name))
    case OrderActor.Employee(id, name) => ("Employee", Some(id.value), name)

  final case class InternalNoteRow(
      orderId: OrderId,
      authorId: EmployeeId,
      authorName: Option[NonEmptyString],
      text: NonEmptyString,
      createdAt: Instant,
  ):
    def toNote: OrderInternalNote = OrderInternalNote(authorId, authorName, text, createdAt)

  // ── Delivery settings ────────────────────────────────────────────────────────

  final case class PickupRow(
      id: DeliveryOptionId,
      name: LocalizedString,
      address: LocalizedString,
      openingHours: Option[LocalizedString],
      isActive: Boolean,
  ):
    def toDomain: ShopPickupLocation = ShopPickupLocation(id, name, address, openingHours, isActive)

  final case class CourierRow(
      id: DeliveryOptionId,
      name: LocalizedString,
      estimatedDelivery: LocalizedString,
      feeNet: Money,
      currency: Currency,
      taxRate: TaxRate,
      freeShippingThresholdNet: Option[Money],
      maxWeightGrams: Option[BigDecimal],
      isActive: Boolean,
  ):
    def toDomain: CourierServiceOption =
      CourierServiceOption(id, name, estimatedDelivery, feeNet, currency, taxRate, freeShippingThresholdNet, maxWeightGrams, isActive)

  final case class BankAccountRow(currency: Currency, iban: NonEmptyString, bic: Option[NonEmptyString], accountHolder: NonEmptyString):
    def toDomain: BankAccountConfig = BankAccountConfig(iban, bic, accountHolder)

import OrderingRows.{given, *}

private[ordering] final class PostgresCartRepository(db: Database) extends CartRepository:

  override def findByOwner(owner: Shopper): Option[Cart] < Async =
    val kind = owner.storageKind
    val ref  = owner.storageRef
    db.run {
      for
        rows <- sql"""SELECT owner_kind, owner_ref, currency, promo_code_id, promo_code, promo_discount_net, promo_free_delivery
                      FROM ordering.carts
                      WHERE owner_kind = $kind AND owner_ref = $ref""".as[CartRow].run
        lines <- sql"""SELECT line_id, product, run_quantity, version_count, speed, copies, weight_grams, production_note,
                              quote_id, pricelist_id, pricelist_version, price_currency, unit_net, tax_rate, unit_tax, unit_gross
                       FROM ordering.cart_lines
                       WHERE owner_kind = $kind AND owner_ref = $ref
                       ORDER BY position""".as[CartLineRow].run
        links <- sql"""SELECT line_id, component_key, artwork_id
                       FROM ordering.cart_line_artworks
                       WHERE owner_kind = $kind AND owner_ref = $ref""".as[CartArtworkRow].run
      yield
        val artworksByLine = links.toList.groupMap(_.lineId)(l => l.componentKey -> l.artworkId).view.mapValues(_.toMap).toMap
        rows.headOption.flatMap { r =>
          val decodedOwner = SqlColumns.decoded("Shopper", Shopper.fromStorage(r.ownerKind, r.ownerRef))
          val cartLines = lines.toList.map { l =>
            CartLine(
              l.lineId, l.product, l.runQuantity, l.versionCount, l.speed, l.price,
              artworksByLine.getOrElse(l.lineId, Map.empty), l.copies, l.weightGrams, l.productionNote,
            )
          }
          NonEmptyChunk.fromIterableOption(cartLines).map { nec =>
            Cart(decodedOwner, nec, promoOf(r.promoCodeId, r.promoCode, r.promoDiscountNet, r.promoFreeDelivery))
          }
        }
    }

  private def upsertCartTx(cart: Cart)(using Frame): DbIO[Unit] =
    val kind  = cart.owner.storageKind
    val ref   = cart.owner.storageRef
    val promo = cart.appliedPromo
    for
      _ <- sql"""INSERT INTO ordering.carts
                   (owner_kind, owner_ref, currency, promo_code_id, promo_code, promo_discount_net, promo_free_delivery)
                 VALUES ($kind, $ref, ${cart.currency}, ${promo.map(_.codeId)}, ${promo.map(_.code)},
                         ${promo.map(_.discountNet)}, ${promo.map(_.freeDelivery)})
                 ON CONFLICT (owner_kind, owner_ref) DO UPDATE SET
                   currency = EXCLUDED.currency,
                   promo_code_id = EXCLUDED.promo_code_id,
                   promo_code = EXCLUDED.promo_code,
                   promo_discount_net = EXCLUDED.promo_discount_net,
                   promo_free_delivery = EXCLUDED.promo_free_delivery,
                   updated_at = now()""".execute
      _ <- sql"DELETE FROM ordering.cart_lines WHERE owner_kind = $kind AND owner_ref = $ref".execute
      _ <- Kyo.foreachDiscard(cart.lines.toList.zipWithIndex) { (l, position) =>
             sql"""INSERT INTO ordering.cart_lines
                     (owner_kind, owner_ref, line_id, position, product, run_quantity, version_count, speed, copies,
                      weight_grams, production_note, quote_id, pricelist_id, pricelist_version, price_currency,
                      unit_net, tax_rate, unit_tax, unit_gross)
                   VALUES ($kind, $ref, ${l.lineId}, $position, ${l.product}, ${l.runQuantity}, ${l.versionCount},
                           ${l.speed}, ${l.copies}, ${l.weightGrams}, ${l.productionNote}, ${l.price.quoteId},
                           ${l.price.pricelistId}, ${l.price.pricelistVersion}, ${l.price.currency},
                           ${l.price.netAmount}, ${l.price.taxRate}, ${l.price.taxAmount}, ${l.price.grossAmount})""".execute
           }
      _ <- Kyo.foreachDiscard(cart.lines.toList) { l =>
             val entries = l.artworkIds.toList.sortBy(_._1.value)
             Kyo.foreachDiscard(entries) { (compKey, artworkId) =>
               sql"""INSERT INTO ordering.cart_line_artworks
                       (owner_kind, owner_ref, line_id, component_key, artwork_id)
                     VALUES ($kind, $ref, ${l.lineId}, $compKey, $artworkId)""".execute
             }
           }
    yield ()

  override def save(cart: Cart): Unit < (Async & Abort[OrderError.ArtworkAlreadyInCart]) =
    Abort.runPartial[DbError](db.attempt(upsertCartTx(cart))).flatMap {
      case Result.Success(_) => Kyo.unit
      case Result.Failure(DbError.UniqueViolation(detail)) =>
        identifyCollidingArtwork(cart, detail).flatMap(dup => Abort.fail(OrderError.ArtworkAlreadyInCart(dup)))
      case Result.Failure(DbError.Unexpected(cause)) => Abort.panic(cause)
      case Result.Failure(other)                    => Abort.panic(new IllegalStateException(other.message))
    }

  private def identifyCollidingArtwork(cart: Cart, detail: String)(using Frame): ArtworkId < Async =
    val ids = cart.artworkIds
    ids.find(id => detail.contains(s"(${id.value})")).orElse(ids.find(id => detail.contains(id.value))) match
      case Some(id) => Kyo.lift(id)
      case None if ids.nonEmpty =>
        val rawIds = Chunk.from(ids.map(_.value))
        db.run(
          sql"SELECT artwork_id FROM ordering.cart_line_artworks WHERE artwork_id = ANY($rawIds)"
            .as[ArtworkId].run
        ).map(_.headOption.getOrElse(ids.head))
      case None =>
        Kyo.lift(ArtworkId.unsafe("unknown"))

  override def delete(owner: Shopper): Unit < Async =
    db.run(
      sql"DELETE FROM ordering.carts WHERE owner_kind = ${owner.storageKind} AND owner_ref = ${owner.storageRef}".execute
    ).unit

  override def transfer(from: Shopper, merged: Cart): Unit < Async =
    db.tx {
      for
        // Delete source cart first so cascading cart_line_artworks rows are cleared before re-inserting merged artworks.
        _ <- sql"DELETE FROM ordering.carts WHERE owner_kind = ${from.storageKind} AND owner_ref = ${from.storageRef}".execute
        _ <- upsertCartTx(merged)
      yield ()
    }

/** Orders are stored relationally: the order row, its lines (+ artwork links), staff notes and an insert-only
  * `order_status_events` table that is the source of truth for the audit timeline.
  */
private[ordering] final class PostgresOrderRepository(db: Database) extends OrderRepository:

  private def selectOrders(using Frame) =
    sql"""SELECT id, order_number, status, status_reason, previous_status, previous_status_reason, placed_at,
                 customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
                 company_name, company_reg_no, company_vat_id,
                 billing_street, billing_city, billing_postal_code, billing_country_code,
                 delivery_kind, pickup_location_id, courier_service_id,
                 shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
                 shipping_fee_net, shipping_tax_rate,
                 payment_method, payment_status, payment_reference, payment_confirmed_at,
                 currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
                 promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery
          FROM ordering.orders"""

  private def load(where: Sql.Fragment[Any])(using Frame): List[Order] < Async =
    db.run {
      for
        rows              <- (selectOrders ++ where).as[OrderRow].run
        ids                = Chunk.from(rows.map(_.id.value))
        (lines, artworks) <- loadLines("order_lines", "order_id", specNote = true, ids)
        events            <- sql"""SELECT order_id, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref,
                                          actor_name, note, occurred_at
                                   FROM ordering.order_status_events WHERE order_id = ANY($ids)
                                   ORDER BY order_id, seq""".as[StatusEventRow].run
        notes             <- sql"""SELECT order_id, author_id, author_name, text, created_at
                                   FROM ordering.order_internal_notes WHERE order_id = ANY($ids)
                                   ORDER BY order_id, position""".as[InternalNoteRow].run
      yield
        val linesBy  = lines.groupMap(_.parentId) { l =>
          OrderLine(
            l.lineId, l.product, l.runQuantity, l.versionCount, l.speed, l.price,
            artworks.getOrElse((l.parentId, l.lineId), Map.empty), l.copies, l.weightGrams, l.specNote, l.productionNote,
          )
        }
        val eventsBy = events.toList.groupMap(_.orderId)(_.toEvent)
        val notesBy  = notes.toList.groupMap(_.orderId)(_.toNote)
        rows.toList.map { r =>
          Order(
            id = r.id,
            orderNumber = r.orderNumber,
            customer = OrderCustomerSnapshot(
              r.customerId, r.customerSegment, r.customerName, r.customerEmail, r.customerPhone, r.companyName,
              r.companyRegNo, r.companyVatId,
            ),
            billingAddress = Address(r.billingStreet, r.billingCity, r.billingPostalCode, r.billingCountryCode),
            delivery = r.delivery,
            payment = PaymentRecord(r.paymentMethod, r.paymentStatus, r.paymentReference, r.paymentConfirmedAt),
            status = statusOf(r.status, r.statusReason),
            lines = NonEmptyChunk
              .fromIterableOption(linesBy.getOrElse(r.id.value, Nil))
              .getOrElse(throw new IllegalStateException(s"Order '${r.id.value}' has no lines")),
            totals = OrderTotals(r.linesNetTotal, r.shippingNet, r.taxTotal, r.grandTotalGross, r.currency, r.promoDiscountNet),
            customerNote = r.customerNote,
            placedAt = r.placedAt,
            appliedPromo = promoOf(r.promoCodeId, r.promoCode, r.promoDiscountSnapshot, r.promoFreeDelivery),
            statusHistory = eventsBy.getOrElse(r.id, Nil),
            internalNotes = notesBy.getOrElse(r.id, Nil),
            previousStatusBeforeHold = r.previousStatus.map(statusOf(_, r.previousStatusReason)),
          )
        }
    }

  override def findById(id: OrderId): Option[Order] < Async =
    load(sql" WHERE id = $id").map(_.headOption)

  override def search(filter: OrderFilter): List[Order] < Async =
    val statuses = Chunk.from(filter.statuses.toList.map(_.toString).sorted)
    val conditions = List(
      Option.when(filter.statuses.nonEmpty)(sql"status = ANY($statuses)"),
      filter.paymentStatus.map(ps => sql"payment_status = $ps"),
      filter.customerId.map(cid => sql"customer_id = $cid"),
      OrderSearch
        .needle(filter)
        .map(SqlWhere.containsAny(_, "order_number", "customer_name", "customer_email", "company_name", "company_reg_no")),
    ).flatten
    load(SqlWhere(conditions) ++ sql""" ORDER BY placed_at DESC, id COLLATE "C" DESC""")

  override def save(order: Order): Unit < Async =
    val c                    = order.customer
    val b                    = order.billingAddress
    val t                    = order.totals
    val promo                = order.appliedPromo
    val (status, reason)     = statusColumns(order.status)
    val previous             = order.previousStatusBeforeHold.map(statusColumns)
    val (pickupId, courier)  = order.delivery match
      case DeliverySelection.ShopPickup(loc)                => (Some(loc), None)
      case DeliverySelection.Courier(service, addr, fee, tax) => (None, Some((service, addr, fee, tax)))
    val deliveryKind         = if courier.isDefined then "Courier" else "ShopPickup"
    val ship                 = courier.map(_._2)
    val oid                  = order.id.value
    db.tx {
      for
        _ <- sql"""INSERT INTO ordering.orders
                     (id, order_number, status, status_reason, previous_status, previous_status_reason, placed_at,
                      customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
                      company_name, company_reg_no, company_vat_id,
                      billing_street, billing_city, billing_postal_code, billing_country_code,
                      delivery_kind, pickup_location_id, courier_service_id,
                      shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
                      shipping_fee_net, shipping_tax_rate,
                      payment_method, payment_status, payment_reference, payment_confirmed_at,
                      currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
                      promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery)
                   VALUES (${order.id}, ${order.orderNumber}, $status, $reason, ${previous.map(_._1)},
                           ${previous.flatMap(_._2)}, ${order.placedAt},
                           ${order.customerNote}, ${c.customerId}, ${c.segment}, ${c.fullName}, ${c.email}, ${c.phone},
                           ${c.companyName}, ${c.companyRegNo}, ${c.vatId},
                           ${b.street}, ${b.city}, ${b.postalCode}, ${b.countryCode},
                           $deliveryKind, $pickupId, ${courier.map(_._1)},
                           ${ship.map(_.street)}, ${ship.map(_.city)}, ${ship.map(_.postalCode)}, ${ship.map(_.countryCode)},
                           ${courier.map(_._3)}, ${courier.map(_._4)},
                           ${order.payment.method}, ${order.payment.status}, ${order.payment.externalReference},
                           ${order.payment.confirmedAt},
                           ${t.currency}, ${t.linesNetTotal}, ${t.shippingNet}, ${t.promoDiscountNet}, ${t.taxTotal},
                           ${t.grandTotalGross},
                           ${promo.map(_.codeId)}, ${promo.map(_.code)}, ${promo.map(_.discountNet)}, ${promo.map(_.freeDelivery)})
                   ON CONFLICT (id) DO UPDATE SET
                     order_number = EXCLUDED.order_number, status = EXCLUDED.status,
                     status_reason = EXCLUDED.status_reason, previous_status = EXCLUDED.previous_status,
                     previous_status_reason = EXCLUDED.previous_status_reason, placed_at = EXCLUDED.placed_at,
                     customer_note = EXCLUDED.customer_note, customer_id = EXCLUDED.customer_id,
                     customer_segment = EXCLUDED.customer_segment, customer_name = EXCLUDED.customer_name,
                     customer_email = EXCLUDED.customer_email, customer_phone = EXCLUDED.customer_phone,
                     company_name = EXCLUDED.company_name, company_reg_no = EXCLUDED.company_reg_no,
                     company_vat_id = EXCLUDED.company_vat_id,
                     billing_street = EXCLUDED.billing_street, billing_city = EXCLUDED.billing_city,
                     billing_postal_code = EXCLUDED.billing_postal_code, billing_country_code = EXCLUDED.billing_country_code,
                     delivery_kind = EXCLUDED.delivery_kind, pickup_location_id = EXCLUDED.pickup_location_id,
                     courier_service_id = EXCLUDED.courier_service_id,
                     shipping_street = EXCLUDED.shipping_street, shipping_city = EXCLUDED.shipping_city,
                     shipping_postal_code = EXCLUDED.shipping_postal_code, shipping_country_code = EXCLUDED.shipping_country_code,
                     shipping_fee_net = EXCLUDED.shipping_fee_net, shipping_tax_rate = EXCLUDED.shipping_tax_rate,
                     payment_method = EXCLUDED.payment_method, payment_status = EXCLUDED.payment_status,
                     payment_reference = EXCLUDED.payment_reference, payment_confirmed_at = EXCLUDED.payment_confirmed_at,
                     currency = EXCLUDED.currency, lines_net_total = EXCLUDED.lines_net_total,
                     shipping_net = EXCLUDED.shipping_net, promo_discount_net = EXCLUDED.promo_discount_net,
                     tax_total = EXCLUDED.tax_total, grand_total_gross = EXCLUDED.grand_total_gross,
                     promo_code_id = EXCLUDED.promo_code_id, promo_code = EXCLUDED.promo_code,
                     promo_discount_snapshot = EXCLUDED.promo_discount_snapshot,
                     promo_free_delivery = EXCLUDED.promo_free_delivery,
                     updated_at = now()""".execute
        // Lines are editable by staff until production: replace them wholesale.
        _ <- replaceLines(
               "order_lines",
               "order_id",
               oid,
               order.lines.toList.map(l =>
                 lineRow(oid, l.lineId, l.product, l.runQuantity, l.versionCount, l.speed, l.copies, l.weightGrams,
                   l.specNote, l.productionNote, l.price)
               ),
               order.lines.toList.flatMap(l => artworkRows(oid, l.lineId, l.artworkIds)),
             )
        _ <- sql"DELETE FROM ordering.order_internal_notes WHERE order_id = ${order.id}".execute
        _ <- Kyo.foreachDiscard(order.internalNotes.zipWithIndex) { (n, i) =>
               sql"""INSERT INTO ordering.order_internal_notes (order_id, position, author_id, author_name, text, created_at)
                     VALUES (${order.id}, $i, ${n.authorId}, ${n.authorName}, ${n.text}, ${n.createdAt})""".execute
             }
        // Append only the status events not yet persisted (history is immutable).
        persisted <- sql"SELECT count(*) FROM ordering.order_status_events WHERE order_id = ${order.id}".as[Long].run
        _ <- Kyo.foreachDiscard(order.statusHistory.zipWithIndex.drop(persisted.head.toInt)) { (ev, seq) =>
               val from             = ev.from.map(statusColumns)
               val (to, toReason)   = statusColumns(ev.to)
               val (kind, ref, name) = actorColumns(ev.actor)
               sql"""INSERT INTO ordering.order_status_events
                       (order_id, seq, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref, actor_name,
                        note, occurred_at)
                     VALUES (${order.id}, $seq, ${from.map(_._1)}, ${from.flatMap(_._2)}, $to, $toReason, $kind, $ref, $name,
                             ${ev.note}, ${ev.occurredAt})
                     ON CONFLICT (order_id, seq) DO NOTHING""".execute
             }
      yield ()
    }

private[ordering] final class PostgresDeliveryCatalogRepository(db: Database) extends DeliveryCatalogRepository:

  private def selectCouriers(using Frame) =
    sql"""SELECT id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net,
                 max_weight_grams, is_active
          FROM ordering.courier_options"""

  override def pickupLocations: List[ShopPickupLocation] < Async =
    db.run(
      sql"SELECT id, name, address, opening_hours, is_active FROM ordering.pickup_locations ORDER BY position"
        .as[PickupRow].run.map(_.toList.map(_.toDomain))
    )

  override def savePickupLocation(loc: ShopPickupLocation): Unit < Async =
    db.tx(
      sql"""INSERT INTO ordering.pickup_locations (id, name, address, opening_hours, is_active)
            VALUES (${loc.id}, ${loc.name}, ${loc.address}, ${loc.openingHours}, ${loc.isActive})
            ON CONFLICT (id) DO UPDATE SET
              name = EXCLUDED.name, address = EXCLUDED.address, opening_hours = EXCLUDED.opening_hours,
              is_active = EXCLUDED.is_active, updated_at = now()""".execute
    ).unit

  override def deletePickupLocation(id: DeliveryOptionId): Unit < Async =
    db.tx(sql"DELETE FROM ordering.pickup_locations WHERE id = $id".execute).unit

  override def courierOptions(currency: Currency): List[CourierServiceOption] < Async =
    db.run((selectCouriers ++ sql" WHERE currency = $currency ORDER BY position").as[CourierRow].run.map(_.toList.map(_.toDomain)))

  override def allCourierOptions: List[CourierServiceOption] < Async =
    db.run((selectCouriers ++ sql" ORDER BY currency, position").as[CourierRow].run.map(_.toList.map(_.toDomain)))

  override def saveCourierOption(o: CourierServiceOption): Unit < Async =
    db.tx(
      sql"""INSERT INTO ordering.courier_options
              (currency, id, name, estimated_delivery, fee_net, tax_rate, free_shipping_threshold_net, max_weight_grams,
               is_active)
            VALUES (${o.currency}, ${o.id}, ${o.name}, ${o.estimatedDelivery}, ${o.feeNet}, ${o.taxRate},
                    ${o.freeShippingThresholdNet}, ${o.maxWeightGrams}, ${o.isActive})
            ON CONFLICT (currency, id) DO UPDATE SET
              name = EXCLUDED.name, estimated_delivery = EXCLUDED.estimated_delivery, fee_net = EXCLUDED.fee_net,
              tax_rate = EXCLUDED.tax_rate, free_shipping_threshold_net = EXCLUDED.free_shipping_threshold_net,
              max_weight_grams = EXCLUDED.max_weight_grams, is_active = EXCLUDED.is_active,
              updated_at = now()""".execute
    ).unit

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): Unit < Async =
    db.tx(sql"DELETE FROM ordering.courier_options WHERE currency = $currency AND id = $id".execute).unit

  private def selectBanks(using Frame) =
    sql"SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts"

  override def bankAccount(currency: Currency): Option[BankAccountConfig] < Async =
    db.run((selectBanks ++ sql" WHERE currency = $currency").as[BankAccountRow].run.map(_.headOption.map(_.toDomain)))

  override def allBankAccounts: Map[Currency, BankAccountConfig] < Async =
    db.run(selectBanks.as[BankAccountRow].run.map(_.toList.map(r => r.currency -> r.toDomain).toMap))

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): Unit < Async =
    db.tx(
      sql"""INSERT INTO ordering.bank_accounts (currency, iban, bic, account_holder)
            VALUES ($currency, ${config.iban}, ${config.bic}, ${config.accountHolder})
            ON CONFLICT (currency) DO UPDATE SET
              iban = EXCLUDED.iban, bic = EXCLUDED.bic, account_holder = EXCLUDED.account_holder,
              updated_at = now()""".execute
    ).unit

/** PostgreSQL-backed ordering repositories. */
private[ordering] final case class OrderingRepositories(
    carts: PostgresCartRepository,
    orders: PostgresOrderRepository,
    delivery: PostgresDeliveryCatalogRepository,
)

/** `CartService`, `CheckoutOptionsService` and `OrderService` backed by PostgreSQL. */
final case class OrderingServices(carts: CartService, checkoutOptions: CheckoutOptionsService, orders: OrderService)

object OrderingDb:
  val migrations: MigrationSet = MigrationSet("ordering", "V1__ordering.sql")

  private[ordering] def repositories(db: Database): OrderingRepositories =
    OrderingRepositories(new PostgresCartRepository(db), new PostgresOrderRepository(db), new PostgresDeliveryCatalogRepository(db))

  def services(db: Database, eventBus: EventBus): OrderingServices =
    val r = repositories(db)
    OrderingServices(
      OrderingCoreLayers.cartService(r.carts),
      OrderingCoreLayers.checkoutOptionsService(r.delivery),
      OrderingCoreLayers.orderService(r.orders, eventBus),
    )

  /** Seeds delivery settings and demo orders on an empty database. */
  private[ordering] def seedIfEmpty(
      db: Database,
      pickups: List[ShopPickupLocation],
      couriers: List[CourierServiceOption],
      bankAccounts: Map[Currency, BankAccountConfig],
      orders: List[Order],
  ): Boolean < Async =
    val r = repositories(db)
    r.delivery.pickupLocations.map { existing =>
      if existing.nonEmpty then false
      else
        for
          _ <- Kyo.foreachDiscard(pickups)(r.delivery.savePickupLocation)
          _ <- Kyo.foreachDiscard(couriers)(r.delivery.saveCourierOption)
          _ <- Kyo.foreachDiscard(bankAccounts.toList)((c, a) => r.delivery.saveBankAccount(c, a))
          _ <- Kyo.foreachDiscard(orders)(r.orders.save)
        yield true
    }
