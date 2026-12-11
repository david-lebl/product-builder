package mpbuilder.ordering
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Row shapes & column codecs of the `ordering` schema (column names are the snake_case field names).
  *
  * Only the frozen [[ProductSnapshot]] of a line and localized display texts are stored as JSONB.
  */
private[ordering] object OrderingRows:

  given Meta[OrderLineId]      = SqlColumns.text("OrderLineId")(OrderLineId(_))(_.value)
  given Meta[OrderNumber]      = SqlColumns.text("OrderNumber")(OrderNumber(_))(_.value)
  given Meta[OrderAccessKey]   = SqlColumns.text("OrderAccessKey")(OrderAccessKey(_))(_.value)
  given Meta[DeliveryOptionId] = SqlColumns.text("DeliveryOptionId")(DeliveryOptionId(_))(_.value)
  given Meta[PaymentMethod]    = SqlColumns.enumName("PaymentMethod", PaymentMethod.values)
  given Meta[PaymentStatus]    = SqlColumns.enumName("PaymentStatus", PaymentStatus.values)
  given Meta[OrderStatusKind]  = SqlColumns.enumName("OrderStatusKind", OrderStatusKind.values)
  given Meta[ProductSnapshot]  = SqlColumns.json[ProductSnapshot]("ProductSnapshot")
  given Meta[LocalizedString]  = SqlColumns.json[LocalizedString]("LocalizedString")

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
      unitGross: Money
  ):
    def price: LinePriceSnapshot =
      LinePriceSnapshot(quoteId, pricelistId, pricelistVersion, priceCurrency, unitNet, taxRate, unitTax, unitGross)

  final case class ArtworkLinkRow(
      parentId: String,
      lineId: OrderLineId,
      componentKey: ComponentKey,
      artworkId: ArtworkId
  )

  /** Selects the lines (and their artwork links) of the given parents, in line order. */
  def loadLines(
      table: String,
      parentCol: String,
      specNote: Boolean,
      parentIds: List[String]
  ): ConnectionIO[(List[LineRow], Map[(String, OrderLineId), Map[ComponentKey, ArtworkId]])] =
    val specCol = if specNote then "spec_note" else "NULL::text AS spec_note"
    for
      lines <- (Fragment.const0(
        s"""SELECT $parentCol AS parent_id, line_id, product, run_quantity, version_count, speed, copies,
                            weight_grams, $specCol, production_note, quote_id, pricelist_id, pricelist_version,
                            price_currency, unit_net, tax_rate, unit_tax, unit_gross
                     FROM ordering.$table WHERE $parentCol = ANY("""
      ) ++ sql"$parentIds" ++ Fragment.const0(s") ORDER BY $parentCol, position")).query[LineRow].to[List]
      links <- (Fragment.const0(
        s"""SELECT $parentCol AS parent_id, line_id, component_key, artwork_id
                     FROM ordering.${table.stripSuffix("s")}_artworks WHERE $parentCol = ANY("""
      ) ++ sql"$parentIds" ++ Fragment.const0(")")).query[ArtworkLinkRow].to[List]
    yield (
      lines.toList,
      links.toList
        .groupMap(l => (l.parentId, l.lineId))(l => l.componentKey -> l.artworkId)
        .view
        .mapValues(_.toMap)
        .toMap
    )

  /** Replaces all lines (and artwork links) of one parent. */
  def replaceLines(
      table: String,
      parentCol: String,
      parentId: String,
      lines: List[LineRow],
      artworks: List[ArtworkLinkRow]
  ): ConnectionIO[Unit] =
    for
      _ <- (Fragment.const0(s"DELETE FROM ordering.$table WHERE $parentCol = ") ++ sql"$parentId").update.run
      _ <- lines.zipWithIndex.traverse_ { (l, position) =>
        (Fragment.const0(
          s"""INSERT INTO ordering.$table
                     ($parentCol, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                      ${if table == "order_lines" then "spec_note, " else ""}production_note, quote_id, pricelist_id,
                      pricelist_version, price_currency, unit_net, tax_rate, unit_tax, unit_gross) """
        ) ++ sql"""VALUES (${l.parentId}, ${l.lineId}, $position, ${l.product}, ${l.runQuantity}, ${l.versionCount},
                                ${l.speed}, ${l.copies}, ${l.weightGrams}, """
          ++ (if table == "order_lines" then sql"${l.specNote}, " else Fragment.empty)
          ++ sql"""${l.productionNote}, ${l.quoteId}, ${l.pricelistId}, ${l.pricelistVersion}, ${l.priceCurrency},
                       ${l.unitNet}, ${l.taxRate}, ${l.unitTax}, ${l.unitGross})""").update.run
      }
      _ <- artworks.traverse_ { a =>
        (Fragment.const0(
          s"INSERT INTO ordering.${table.stripSuffix("s")}_artworks ($parentCol, line_id, component_key, artwork_id) "
        ) ++ sql"VALUES (${a.parentId}, ${a.lineId}, ${a.componentKey}, ${a.artworkId})").update.run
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
      p: LinePriceSnapshot
  ): LineRow =
    LineRow(
      parentId,
      lineId,
      product,
      runQuantity,
      versionCount,
      speed,
      copies,
      weightGrams,
      specNote,
      productionNote,
      p.quoteId,
      p.pricelistId,
      p.pricelistVersion,
      p.currency,
      p.netAmount,
      p.taxRate,
      p.taxAmount,
      p.grossAmount
    )

  def artworkRows(parentId: String, lineId: OrderLineId, artworks: Map[ComponentKey, ArtworkId]): List[ArtworkLinkRow] =
    artworks.toList.sortBy(_._1.value).map((k, a) => ArtworkLinkRow(parentId, lineId, k, a))

  // ── Carts ────────────────────────────────────────────────────────────────────

  final case class CartRow(
      ownerKind: String,
      ownerRef: String,
      promoCodeId: Option[DiscountCodeId],
      promoCode: Option[NonEmptyString],
      promoDiscountNet: Option[Money],
      promoFreeDelivery: Option[Boolean]
  )

  /** The `cart_key` the line tables reference (generated from the owner columns). */
  def cartKey(owner: Shopper): String = s"${owner.kind}:${owner.ref}"

  def promoOf(
      id: Option[DiscountCodeId],
      code: Option[NonEmptyString],
      discount: Option[Money],
      free: Option[Boolean]
  ) =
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
      customerLanguage: Language,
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
      accessKey: Option[OrderAccessKey]
  ):
    def delivery: DeliverySelection = deliveryKind match
      case "Courier" =>
        DeliverySelection.Courier(
          courierServiceId.get,
          Address(shippingStreet.get, shippingCity.get, shippingPostalCode.get, shippingCountryCode.get),
          shippingFeeNet.get,
          shippingTaxRate.get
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
      occurredAt: Instant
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
      createdAt: Instant
  ):
    def toNote: OrderInternalNote = OrderInternalNote(authorId, authorName, text, createdAt)

  // ── Delivery settings ────────────────────────────────────────────────────────

  final case class PickupRow(
      id: DeliveryOptionId,
      name: LocalizedString,
      address: LocalizedString,
      openingHours: Option[LocalizedString],
      isActive: Boolean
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
      isActive: Boolean
  ):
    def toDomain: CourierServiceOption =
      CourierServiceOption(
        id,
        name,
        estimatedDelivery,
        feeNet,
        currency,
        taxRate,
        freeShippingThresholdNet,
        maxWeightGrams,
        isActive
      )

  final case class BankAccountRow(
      currency: Currency,
      iban: NonEmptyString,
      bic: Option[NonEmptyString],
      accountHolder: NonEmptyString
  ):
    def toDomain: BankAccountConfig = BankAccountConfig(iban, bic, accountHolder)

import OrderingRows.{given, *}

private[ordering] final class PostgresCartRepository(db: Database) extends CartRepository:

  override def find(owner: Shopper): IO[Option[Cart]] =
    val key = cartKey(owner)
    db.run {
      for
        rows <- sql"""SELECT owner_kind, owner_ref, promo_code_id, promo_code, promo_discount_net, promo_free_delivery
                                   FROM ordering.carts WHERE cart_key = $key""".query[CartRow].to[List]
        (lines, artworks) <- loadLines("cart_lines", "cart_key", specNote = false, List(key))
      yield
        val cartLines = lines.map { l =>
          CartLine(
            l.lineId,
            l.product,
            l.runQuantity,
            l.versionCount,
            l.speed,
            l.price,
            artworks.getOrElse((l.parentId, l.lineId), Map.empty),
            l.copies,
            l.weightGrams,
            l.productionNote
          )
        }
        for
          r        <- rows.headOption
          nonEmpty <- NonEmptyChunk.fromIterableOption(cartLines)
        yield Cart(owner, nonEmpty, promoOf(r.promoCodeId, r.promoCode, r.promoDiscountNet, r.promoFreeDelivery))
    }

  override def save(cart: Cart): IO[Unit] =
    val promo = cart.appliedPromo
    val key   = cartKey(cart.owner)
    db.tx {
      for
        _ <- sql"""INSERT INTO ordering.carts
                     (owner_kind, owner_ref, promo_code_id, promo_code, promo_discount_net, promo_free_delivery)
                   VALUES (${cart.owner.kind}, ${cart.owner.ref}, ${promo.map(_.codeId)}, ${promo.map(_.code)},
                           ${promo.map(_.discountNet)}, ${promo.map(_.freeDelivery)})
                   ON CONFLICT (owner_kind, owner_ref) DO UPDATE SET
                     promo_code_id = EXCLUDED.promo_code_id, promo_code = EXCLUDED.promo_code,
                     promo_discount_net = EXCLUDED.promo_discount_net, promo_free_delivery = EXCLUDED.promo_free_delivery,
                     updated_at = now()""".update.run
        _ <- replaceLines(
          "cart_lines",
          "cart_key",
          key,
          cart.lines.toList.map(l =>
            lineRow(
              key,
              l.lineId,
              l.product,
              l.runQuantity,
              l.versionCount,
              l.speed,
              l.copies,
              l.weightGrams,
              None,
              l.productionNote,
              l.price
            )
          ),
          cart.lines.toList.flatMap(l => artworkRows(key, l.lineId, l.artworkIds))
        )
      yield ()
    }

  override def delete(owner: Shopper): IO[Unit] =
    db.tx(sql"DELETE FROM ordering.carts WHERE cart_key = ${cartKey(owner)}".update.run).void

/** Orders are stored relationally: the order row, its lines (+ artwork links), staff notes and an insert-only
  * `order_status_events` table that is the source of truth for the audit timeline.
  */
private[ordering] final class PostgresOrderRepository(db: Database) extends OrderRepository:

  private def selectOrders =
    sql"""SELECT id, order_number, status, status_reason, previous_status, previous_status_reason, placed_at,
                 customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
                 company_name, company_reg_no, company_vat_id, customer_language,
                 billing_street, billing_city, billing_postal_code, billing_country_code,
                 delivery_kind, pickup_location_id, courier_service_id,
                 shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
                 shipping_fee_net, shipping_tax_rate,
                 payment_method, payment_status, payment_reference, payment_confirmed_at,
                 currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
                 promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery, access_key
          FROM ordering.orders"""

  private def load(where: Fragment): IO[List[Order]] =
    db.run {
      for
        rows <- (selectOrders ++ where).query[OrderRow].to[List]
        ids = List.from(rows.map(_.id.value))
        (lines, artworks) <- loadLines("order_lines", "order_id", specNote = true, ids)
        events            <- sql"""SELECT order_id, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref,
                                          actor_name, note, occurred_at
                                   FROM ordering.order_status_events WHERE order_id = ANY($ids)
                                   ORDER BY order_id, seq""".query[StatusEventRow].to[List]
        notes <- sql"""SELECT order_id, author_id, author_name, text, created_at
                                   FROM ordering.order_internal_notes WHERE order_id = ANY($ids)
                                   ORDER BY order_id, position""".query[InternalNoteRow].to[List]
      yield
        val linesBy = lines.groupMap(_.parentId) { l =>
          OrderLine(
            l.lineId,
            l.product,
            l.runQuantity,
            l.versionCount,
            l.speed,
            l.price,
            artworks.getOrElse((l.parentId, l.lineId), Map.empty),
            l.copies,
            l.weightGrams,
            l.specNote,
            l.productionNote
          )
        }
        val eventsBy = events.toList.groupMap(_.orderId)(_.toEvent)
        val notesBy  = notes.toList.groupMap(_.orderId)(_.toNote)
        rows.toList.map { r =>
          Order(
            id = r.id,
            orderNumber = r.orderNumber,
            customer = OrderCustomerSnapshot(
              r.customerId,
              r.customerSegment,
              r.customerName,
              r.customerEmail,
              r.customerPhone,
              r.companyName,
              r.companyRegNo,
              r.companyVatId,
              r.customerLanguage
            ),
            billingAddress = Address(r.billingStreet, r.billingCity, r.billingPostalCode, r.billingCountryCode),
            delivery = r.delivery,
            payment = PaymentRecord(r.paymentMethod, r.paymentStatus, r.paymentReference, r.paymentConfirmedAt),
            status = statusOf(r.status, r.statusReason),
            lines = NonEmptyChunk
              .fromIterableOption(linesBy.getOrElse(r.id.value, Nil))
              .getOrElse(throw new IllegalStateException(s"Order '${r.id.value}' has no lines")),
            totals = OrderTotals(
              r.linesNetTotal,
              r.shippingNet,
              r.taxTotal,
              r.grandTotalGross,
              r.currency,
              r.promoDiscountNet
            ),
            customerNote = r.customerNote,
            placedAt = r.placedAt,
            appliedPromo = promoOf(r.promoCodeId, r.promoCode, r.promoDiscountSnapshot, r.promoFreeDelivery),
            statusHistory = eventsBy.getOrElse(r.id, Nil),
            internalNotes = notesBy.getOrElse(r.id, Nil),
            previousStatusBeforeHold = r.previousStatus.map(statusOf(_, r.previousStatusReason)),
            accessKey = r.accessKey
          )
        }
    }

  override def findById(id: OrderId): IO[Option[Order]] =
    load(sql" WHERE id = $id").map(_.headOption)

  override def findByAccessKey(key: OrderAccessKey): IO[Option[Order]] =
    load(sql" WHERE access_key = $key").map(_.headOption)

  override def search(filter: OrderFilter): IO[List[Order]] =
    val statuses   = List.from(filter.statuses.toList.map(_.toString).sorted)
    val conditions = List(
      Option.when(filter.statuses.nonEmpty)(sql"status = ANY($statuses)"),
      filter.paymentStatus.map(ps => sql"payment_status = $ps"),
      filter.customerId.map(cid => sql"customer_id = $cid"),
      OrderSearch
        .needle(filter)
        .map(
          SqlWhere.containsAny(_, "order_number", "customer_name", "customer_email", "company_name", "company_reg_no")
        )
    ).flatten
    load(SqlWhere(conditions) ++ sql""" ORDER BY placed_at DESC, id COLLATE "C" DESC""")

  override def save(order: Order): IO[Unit] =
    val c                   = order.customer
    val b                   = order.billingAddress
    val t                   = order.totals
    val promo               = order.appliedPromo
    val (status, reason)    = statusColumns(order.status)
    val previous            = order.previousStatusBeforeHold.map(statusColumns)
    val (pickupId, courier) = order.delivery match
      case DeliverySelection.ShopPickup(loc)                  => (Some(loc), None)
      case DeliverySelection.Courier(service, addr, fee, tax) => (None, Some((service, addr, fee, tax)))
    val deliveryKind = if courier.isDefined then "Courier" else "ShopPickup"
    val ship         = courier.map(_._2)
    val oid          = order.id.value
    db.tx {
      for
        _ <- sql"""INSERT INTO ordering.orders
                     (id, order_number, status, status_reason, previous_status, previous_status_reason, placed_at,
                      customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
                      company_name, company_reg_no, company_vat_id, customer_language,
                      billing_street, billing_city, billing_postal_code, billing_country_code,
                      delivery_kind, pickup_location_id, courier_service_id,
                      shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
                      shipping_fee_net, shipping_tax_rate,
                      payment_method, payment_status, payment_reference, payment_confirmed_at,
                      currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
                      promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery, access_key)
                   VALUES (${order.id}, ${order.orderNumber}, $status, $reason, ${previous.map(_._1)},
                           ${previous.flatMap(_._2)}, ${order.placedAt},
                           ${order.customerNote}, ${c.customerId}, ${c.segment}, ${c.fullName}, ${c.email}, ${c.phone},
                           ${c.companyName}, ${c.companyRegNo}, ${c.vatId}, ${c.language},
                           ${b.street}, ${b.city}, ${b.postalCode}, ${b.countryCode},
                           $deliveryKind, $pickupId, ${courier.map(_._1)},
                           ${ship.map(_.street)}, ${ship.map(_.city)}, ${ship.map(_.postalCode)}, ${ship.map(
            _.countryCode
          )},
                           ${courier.map(_._3)}, ${courier.map(_._4)},
                           ${order.payment.method}, ${order.payment.status}, ${order.payment.externalReference},
                           ${order.payment.confirmedAt},
                           ${t.currency}, ${t.linesNetTotal}, ${t.shippingNet}, ${t.promoDiscountNet}, ${t.taxTotal},
                           ${t.grandTotalGross},
                           ${promo.map(_.codeId)}, ${promo.map(_.code)}, ${promo.map(_.discountNet)}, ${promo.map(
            _.freeDelivery
          )}, ${order.accessKey})
                   ON CONFLICT (id) DO UPDATE SET
                     order_number = EXCLUDED.order_number, status = EXCLUDED.status,
                     status_reason = EXCLUDED.status_reason, previous_status = EXCLUDED.previous_status,
                     previous_status_reason = EXCLUDED.previous_status_reason, placed_at = EXCLUDED.placed_at,
                     customer_note = EXCLUDED.customer_note, customer_id = EXCLUDED.customer_id,
                     customer_segment = EXCLUDED.customer_segment, customer_name = EXCLUDED.customer_name,
                     customer_email = EXCLUDED.customer_email, customer_phone = EXCLUDED.customer_phone,
                     company_name = EXCLUDED.company_name, company_reg_no = EXCLUDED.company_reg_no,
                     company_vat_id = EXCLUDED.company_vat_id, customer_language = EXCLUDED.customer_language,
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
                     promo_free_delivery = EXCLUDED.promo_free_delivery, access_key = EXCLUDED.access_key,
                     updated_at = now()""".update.run
        // Lines are editable by staff until production: replace them wholesale.
        _ <- replaceLines(
          "order_lines",
          "order_id",
          oid,
          order.lines.toList.map(l =>
            lineRow(
              oid,
              l.lineId,
              l.product,
              l.runQuantity,
              l.versionCount,
              l.speed,
              l.copies,
              l.weightGrams,
              l.specNote,
              l.productionNote,
              l.price
            )
          ),
          order.lines.toList.flatMap(l => artworkRows(oid, l.lineId, l.artworkIds))
        )
        _ <- sql"DELETE FROM ordering.order_internal_notes WHERE order_id = ${order.id}".update.run
        _ <- order.internalNotes.zipWithIndex.traverse_ { (n, i) =>
          sql"""INSERT INTO ordering.order_internal_notes (order_id, position, author_id, author_name, text, created_at)
                     VALUES (${order.id}, $i, ${n.authorId}, ${n.authorName}, ${n.text}, ${n.createdAt})""".update.run
        }
        // Append only the status events not yet persisted (history is immutable).
        persisted <- sql"SELECT count(*) FROM ordering.order_status_events WHERE order_id = ${order.id}"
          .query[Long]
          .to[List]
        _ <- (order.statusHistory.zipWithIndex.drop(persisted.head.toInt)).traverse_ { (ev, seq) =>
          val from              = ev.from.map(statusColumns)
          val (to, toReason)    = statusColumns(ev.to)
          val (kind, ref, name) = actorColumns(ev.actor)
          sql"""INSERT INTO ordering.order_status_events
                       (order_id, seq, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref, actor_name,
                        note, occurred_at)
                     VALUES (${order.id}, $seq, ${from.map(_._1)}, ${from.flatMap(
              _._2
            )}, $to, $toReason, $kind, $ref, $name,
                             ${ev.note}, ${ev.occurredAt})
                     ON CONFLICT (order_id, seq) DO NOTHING""".update.run
        }
      yield ()
    }

private[ordering] final class PostgresDeliveryCatalogRepository(db: Database) extends DeliveryCatalogRepository:

  private def selectCouriers =
    sql"""SELECT id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net,
                 max_weight_grams, is_active
          FROM ordering.courier_options"""

  override def pickupLocations: IO[List[ShopPickupLocation]] =
    db.run(
      sql"SELECT id, name, address, opening_hours, is_active FROM ordering.pickup_locations ORDER BY position"
        .query[PickupRow]
        .to[List]
        .map(_.toList.map(_.toDomain))
    )

  override def savePickupLocation(loc: ShopPickupLocation): IO[Unit] =
    db.tx(
      sql"""INSERT INTO ordering.pickup_locations (id, name, address, opening_hours, is_active)
            VALUES (${loc.id}, ${loc.name}, ${loc.address}, ${loc.openingHours}, ${loc.isActive})
            ON CONFLICT (id) DO UPDATE SET
              name = EXCLUDED.name, address = EXCLUDED.address, opening_hours = EXCLUDED.opening_hours,
              is_active = EXCLUDED.is_active, updated_at = now()""".update.run
    ).void

  override def deletePickupLocation(id: DeliveryOptionId): IO[Unit] =
    db.tx(sql"DELETE FROM ordering.pickup_locations WHERE id = $id".update.run).void

  override def courierOptions(currency: Currency): IO[List[CourierServiceOption]] =
    db.run(
      (selectCouriers ++ sql" WHERE currency = $currency ORDER BY position")
        .query[CourierRow]
        .to[List]
        .map(_.toList.map(_.toDomain))
    )

  override def allCourierOptions: IO[List[CourierServiceOption]] =
    db.run(
      (selectCouriers ++ sql" ORDER BY currency, position").query[CourierRow].to[List].map(_.toList.map(_.toDomain))
    )

  override def saveCourierOption(o: CourierServiceOption): IO[Unit] =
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
              updated_at = now()""".update.run
    ).void

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): IO[Unit] =
    db.tx(sql"DELETE FROM ordering.courier_options WHERE currency = $currency AND id = $id".update.run).void

  private def selectBanks =
    sql"SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts"

  override def bankAccount(currency: Currency): IO[Option[BankAccountConfig]] =
    db.run((selectBanks ++ sql" WHERE currency = $currency").query[BankAccountRow].option.map(_.map(_.toDomain)))

  override def allBankAccounts: IO[Map[Currency, BankAccountConfig]] =
    db.run(selectBanks.query[BankAccountRow].to[List].map(_.toList.map(r => r.currency -> r.toDomain).toMap))

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): IO[Unit] =
    db.tx(
      sql"""INSERT INTO ordering.bank_accounts (currency, iban, bic, account_holder)
            VALUES ($currency, ${config.iban}, ${config.bic}, ${config.accountHolder})
            ON CONFLICT (currency) DO UPDATE SET
              iban = EXCLUDED.iban, bic = EXCLUDED.bic, account_holder = EXCLUDED.account_holder,
              updated_at = now()""".update.run
    ).void

/** PostgreSQL-backed ordering repositories. */
private[ordering] final case class OrderingRepositories(
    carts: PostgresCartRepository,
    orders: PostgresOrderRepository,
    delivery: PostgresDeliveryCatalogRepository
)

object OrderingDb:
  val migrations: MigrationSet = MigrationSet("ordering", "V1__ordering.sql")

  private[ordering] def repositories(db: Database): OrderingRepositories =
    OrderingRepositories(
      new PostgresCartRepository(db),
      new PostgresOrderRepository(db),
      new PostgresDeliveryCatalogRepository(db)
    )

  def services(db: Database, eventBus: EventBus): OrderingServices =
    val r = repositories(db)
    OrderingServices(
      OrderingCoreLayers.cartService(r.carts),
      OrderingCoreLayers.checkoutOptionsService(r.delivery),
      OrderingCoreLayers.orderService(r.orders, eventBus)
    )

  /** Seeds delivery settings and demo orders on an empty database. */
  private[ordering] def seedIfEmpty(
      db: Database,
      pickups: List[ShopPickupLocation],
      couriers: List[CourierServiceOption],
      bankAccounts: Map[Currency, BankAccountConfig],
      orders: List[Order]
  ): IO[Boolean] =
    val r = repositories(db)
    r.delivery.pickupLocations.flatMap { existing =>
      if existing.nonEmpty then IO.pure(false)
      else
        for
          _ <- pickups.traverse_(r.delivery.savePickupLocation)
          _ <- couriers.traverse_(r.delivery.saveCourierOption)
          _ <- bankAccounts.toList.traverse_((c, a) => r.delivery.saveBankAccount(c, a))
          _ <- orders.traverse_(r.orders.save)
        yield true
    }
