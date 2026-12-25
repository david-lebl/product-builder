package mpbuilder.ordering
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

import java.time.Instant

/** Row shapes & column codecs of the `ordering` schema (column names are the snake_case field names).
  *
  * Only the frozen [[ProductSnapshot]] of a line and localized display texts are stored as JSONB.
  */
private[ordering] object OrderingRows:

  val orderLineId: Codec[OrderLineId]           = SqlColumns.text("OrderLineId")(OrderLineId(_))(_.value)
  val orderNumber: Codec[OrderNumber]           = SqlColumns.text("OrderNumber")(OrderNumber(_))(_.value)
  val orderAccessKey: Codec[OrderAccessKey]     = SqlColumns.text("OrderAccessKey")(OrderAccessKey(_))(_.value)
  val deliveryOptionId: Codec[DeliveryOptionId] = SqlColumns.text("DeliveryOptionId")(DeliveryOptionId(_))(_.value)
  val paymentMethod: Codec[PaymentMethod]       = SqlColumns.enumName("PaymentMethod", PaymentMethod.values)
  val paymentStatus: Codec[PaymentStatus]       = SqlColumns.enumName("PaymentStatus", PaymentStatus.values)
  val orderStatusKind: Codec[OrderStatusKind]   = SqlColumns.enumName("OrderStatusKind", OrderStatusKind.values)
  val productSnapshot: Codec[ProductSnapshot]   = SqlColumns.json[ProductSnapshot]("ProductSnapshot")
  val localizedString: Codec[LocalizedString]   = SqlColumns.json[LocalizedString]("LocalizedString")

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

  val lineRowCodec: Codec[LineRow] = (
    text *: orderLineId *: productSnapshot *: quantity *: versionCount *: manufacturingSpeed *: quantity *:
      numeric.opt *: text.opt *: text.opt *: quoteId *: pricelistId *: version *: currency *:
      money *: taxRate *: money *: money
  ).to[LineRow]

  private val cartLineInsertEncoder: Encoder[(LineRow, Int)] = (
    text *: orderLineId *: int4 *: productSnapshot *: quantity *: versionCount *: manufacturingSpeed *: quantity *:
      numeric.opt *: text.opt *: quoteId *: pricelistId *: version *: currency *:
      money *: taxRate *: money *: money
  ).contramap[(LineRow, Int)] { (l, pos) =>
    (
      l.parentId,
      l.lineId,
      pos,
      l.product,
      l.runQuantity,
      l.versionCount,
      l.speed,
      l.copies,
      l.weightGrams,
      l.productionNote,
      l.quoteId,
      l.pricelistId,
      l.pricelistVersion,
      l.priceCurrency,
      l.unitNet,
      l.taxRate,
      l.unitTax,
      l.unitGross
    )
  }

  private val orderLineInsertEncoder: Encoder[(LineRow, Int)] = (
    text *: orderLineId *: int4 *: productSnapshot *: quantity *: versionCount *: manufacturingSpeed *: quantity *:
      numeric.opt *: text.opt *: text.opt *: quoteId *: pricelistId *: version *: currency *:
      money *: taxRate *: money *: money
  ).contramap[(LineRow, Int)] { (l, pos) =>
    (
      l.parentId,
      l.lineId,
      pos,
      l.product,
      l.runQuantity,
      l.versionCount,
      l.speed,
      l.copies,
      l.weightGrams,
      l.specNote,
      l.productionNote,
      l.quoteId,
      l.pricelistId,
      l.pricelistVersion,
      l.priceCurrency,
      l.unitNet,
      l.taxRate,
      l.unitTax,
      l.unitGross
    )
  }

  final case class ArtworkLinkRow(
      parentId: String,
      lineId: OrderLineId,
      componentKey: ComponentKey,
      artworkId: ArtworkId
  )

  val artworkLinkRowCodec: Codec[ArtworkLinkRow] =
    (text *: orderLineId *: componentKey *: artworkId).to[ArtworkLinkRow]

  /** Selects the lines (and their artwork links) of the given parents, in line order. */
  def loadLines(
      s: Session[IO],
      table: String,
      parentCol: String,
      specNote: Boolean,
      parentIds: List[String]
  ): IO[(List[LineRow], Map[(String, OrderLineId), Map[ComponentKey, ArtworkId]])] =
    if parentIds.isEmpty then IO.pure((Nil, Map.empty))
    else
      val specCol      = if specNote then "spec_note" else "NULL::text AS spec_note"
      val artworkTable = s"${table.stripSuffix("s")}_artworks"
      val linesQ       =
        sql"""SELECT #$parentCol AS parent_id, line_id, product, run_quantity, version_count, speed, copies,
                     weight_grams, #$specCol, production_note, quote_id, pricelist_id, pricelist_version,
                     price_currency, unit_net, tax_rate, unit_tax, unit_gross
              FROM ordering.#$table WHERE #$parentCol = ANY(${SqlColumns.textList})
              ORDER BY #$parentCol, position""".query(lineRowCodec)
      val linksQ =
        sql"""SELECT #$parentCol AS parent_id, line_id, component_key, artwork_id
              FROM ordering.#$artworkTable WHERE #$parentCol = ANY(${SqlColumns.textList})"""
          .query(artworkLinkRowCodec)
      for
        lines <- s.execute(linesQ)(parentIds)
        links <- s.execute(linksQ)(parentIds)
      yield (
        lines,
        links
          .groupMap(l => (l.parentId, l.lineId))(l => l.componentKey -> l.artworkId)
          .view
          .mapValues(_.toMap)
          .toMap
      )

  /** Replaces all lines (and artwork links) of one parent. */
  def replaceLines(
      s: Session[IO],
      table: String,
      parentCol: String,
      parentId: String,
      lines: List[LineRow],
      artworks: List[ArtworkLinkRow]
  ): IO[Unit] =
    val artworkTable = s"${table.stripSuffix("s")}_artworks"
    val deleteCmd    = sql"DELETE FROM ordering.#$table WHERE #$parentCol = $text".command
    val insertLineCmd: Command[(LineRow, Int)] =
      if table == "order_lines" then
        sql"""INSERT INTO ordering.order_lines
                (order_id, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                 spec_note, production_note, quote_id, pricelist_id, pricelist_version, price_currency,
                 unit_net, tax_rate, unit_tax, unit_gross)
              VALUES ${orderLineInsertEncoder.values}""".command
      else
        sql"""INSERT INTO ordering.cart_lines
                (cart_key, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                 production_note, quote_id, pricelist_id, pricelist_version, price_currency,
                 unit_net, tax_rate, unit_tax, unit_gross)
              VALUES ${cartLineInsertEncoder.values}""".command
    val insertArtworkCmd: Command[ArtworkLinkRow] =
      sql"""INSERT INTO ordering.#$artworkTable (#$parentCol, line_id, component_key, artwork_id)
            VALUES ${artworkLinkRowCodec.values}""".command
    for
      _ <- s.execute(deleteCmd)(parentId)
      _ <- lines.zipWithIndex.traverse_(pair => s.execute(insertLineCmd)(pair))
      _ <- artworks.traverse_(a => s.execute(insertArtworkCmd)(a))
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

  val cartRowCodec: Codec[CartRow] =
    (text *: text *: discountCodeId.opt *: nonEmptyString.opt *: money.opt *: bool.opt).to[CartRow]

  /** The `cart_key` the line tables reference (generated from the owner columns). */
  def cartKey(owner: Shopper): String = s"${owner.kind}:${owner.ref}"

  def promoOf(
      id: Option[DiscountCodeId],
      code: Option[NonEmptyString],
      discount: Option[Money],
      free: Option[Boolean]
  ): Option[AppliedPromoSnapshot] =
    for i <- id; c <- code; d <- discount yield AppliedPromoSnapshot(i, c, d, free.getOrElse(false))

  // ── Orders ───────────────────────────────────────────────────────────────────

  final case class OrderCoreRow(
      id: OrderId,
      orderNumber: OrderNumber,
      status: OrderStatusKind,
      statusReason: Option[NonEmptyString],
      previousStatus: Option[OrderStatusKind],
      previousStatusReason: Option[NonEmptyString],
      placedAt: Instant,
      customerNote: Option[String]
  )

  val orderCoreCodec: Codec[OrderCoreRow] = (
    orderId *: orderNumber *: orderStatusKind *: nonEmptyString.opt *:
      orderStatusKind.opt *: nonEmptyString.opt *: instant *: text.opt
  ).to[OrderCoreRow]

  final case class OrderCustomerRow(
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
      billingCountryCode: NonEmptyString
  )

  val orderCustomerCodec: Codec[OrderCustomerRow] = (
    customerId.opt *: customerSegment *: nonEmptyString *: emailAddress *: nonEmptyString.opt *:
      nonEmptyString.opt *: nonEmptyString.opt *: nonEmptyString.opt *: language *:
      nonEmptyString *: nonEmptyString *: nonEmptyString *: nonEmptyString
  ).to[OrderCustomerRow]

  final case class OrderDeliveryRow(
      deliveryKind: String,
      pickupLocationId: Option[NonEmptyString],
      courierServiceId: Option[NonEmptyString],
      shippingStreet: Option[NonEmptyString],
      shippingCity: Option[NonEmptyString],
      shippingPostalCode: Option[NonEmptyString],
      shippingCountryCode: Option[NonEmptyString],
      shippingFeeNet: Option[Money],
      shippingTaxRate: Option[TaxRate]
  ):
    def toDomain: DeliverySelection = deliveryKind match
      case "Courier" =>
        DeliverySelection.Courier(
          courierServiceId.get,
          Address(shippingStreet.get, shippingCity.get, shippingPostalCode.get, shippingCountryCode.get),
          shippingFeeNet.get,
          shippingTaxRate.get
        )
      case _ => DeliverySelection.ShopPickup(pickupLocationId.get)

  val orderDeliveryCodec: Codec[OrderDeliveryRow] = (
    text *: nonEmptyString.opt *: nonEmptyString.opt *: nonEmptyString.opt *: nonEmptyString.opt *:
      nonEmptyString.opt *: nonEmptyString.opt *: money.opt *: taxRate.opt
  ).to[OrderDeliveryRow]

  final case class OrderPaymentTotalsRow(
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
  )

  val orderPaymentTotalsCodec: Codec[OrderPaymentTotalsRow] = (
    paymentMethod *: paymentStatus *: text.opt *: instant.opt *:
      currency *: money *: money *: money *: money *: money *:
      discountCodeId.opt *: nonEmptyString.opt *: money.opt *: bool.opt *: orderAccessKey.opt
  ).to[OrderPaymentTotalsRow]

  final case class OrderRow(
      core: OrderCoreRow,
      customer: OrderCustomerRow,
      delivery: OrderDeliveryRow,
      payment: OrderPaymentTotalsRow
  )

  val orderRowCodec: Codec[OrderRow] =
    (orderCoreCodec *: orderCustomerCodec *: orderDeliveryCodec *: orderPaymentTotalsCodec).to[OrderRow]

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

  val statusEventRowCodec: Codec[StatusEventRow] = (
    orderId *: orderStatusKind.opt *: nonEmptyString.opt *: orderStatusKind *: nonEmptyString.opt *:
      text *: text.opt *: nonEmptyString.opt *: text.opt *: instant
  ).to[StatusEventRow]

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

  val internalNoteRowCodec: Codec[InternalNoteRow] =
    (orderId *: employeeId *: nonEmptyString.opt *: nonEmptyString *: instant).to[InternalNoteRow]

  // ── Delivery settings ────────────────────────────────────────────────────────

  final case class PickupRow(
      id: DeliveryOptionId,
      name: LocalizedString,
      address: LocalizedString,
      openingHours: Option[LocalizedString],
      isActive: Boolean
  ):
    def toDomain: ShopPickupLocation = ShopPickupLocation(id, name, address, openingHours, isActive)

  val pickupRowCodec: Codec[PickupRow] =
    (deliveryOptionId *: localizedString *: localizedString *: localizedString.opt *: bool).to[PickupRow]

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

  val courierRowCodec: Codec[CourierRow] = (
    deliveryOptionId *: localizedString *: localizedString *: money *: currency *: taxRate *:
      money.opt *: numeric.opt *: bool
  ).to[CourierRow]

  final case class BankAccountRow(
      currency: Currency,
      iban: NonEmptyString,
      bic: Option[NonEmptyString],
      accountHolder: NonEmptyString
  ):
    def toDomain: BankAccountConfig = BankAccountConfig(iban, bic, accountHolder)

  val bankAccountRowCodec: Codec[BankAccountRow] =
    (currency *: nonEmptyString *: nonEmptyString.opt *: nonEmptyString).to[BankAccountRow]

import OrderingRows.*

private[ordering] final class PostgresCartRepository(db: Database) extends CartRepository:

  private val findCartQ: Query[String, CartRow] =
    sql"""SELECT owner_kind, owner_ref, promo_code_id, promo_code, promo_discount_net, promo_free_delivery
          FROM ordering.carts WHERE cart_key = $text""".query(cartRowCodec)

  private val upsertCartCmd: Command[CartRow] =
    sql"""INSERT INTO ordering.carts
            (owner_kind, owner_ref, promo_code_id, promo_code, promo_discount_net, promo_free_delivery)
          VALUES ${cartRowCodec.values}
          ON CONFLICT (owner_kind, owner_ref) DO UPDATE SET
            promo_code_id = EXCLUDED.promo_code_id, promo_code = EXCLUDED.promo_code,
            promo_discount_net = EXCLUDED.promo_discount_net, promo_free_delivery = EXCLUDED.promo_free_delivery,
            updated_at = now()""".command

  private val deleteCartCmd: Command[String] =
    sql"DELETE FROM ordering.carts WHERE cart_key = $text".command

  override def find(owner: Shopper): IO[Option[Cart]] =
    val key = cartKey(owner)
    db.run { s =>
      for
        rowOpt            <- s.option(findCartQ)(key)
        (lines, artworks) <-
          if rowOpt.isEmpty then IO.pure((Nil, Map.empty[(String, OrderLineId), Map[ComponentKey, ArtworkId]]))
          else loadLines(s, "cart_lines", "cart_key", specNote = false, List(key))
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
          r        <- rowOpt
          nonEmpty <- NonEmptyChunk.fromIterableOption(cartLines)
        yield Cart(owner, nonEmpty, promoOf(r.promoCodeId, r.promoCode, r.promoDiscountNet, r.promoFreeDelivery))
    }

  override def save(cart: Cart): IO[Unit] =
    val promo = cart.appliedPromo
    val key   = cartKey(cart.owner)
    val row   = CartRow(
      cart.owner.kind,
      cart.owner.ref,
      promo.map(_.codeId),
      promo.map(_.code),
      promo.map(_.discountNet),
      promo.map(_.freeDelivery)
    )
    db.tx { s =>
      for
        _ <- s.execute(upsertCartCmd)(row)
        _ <- replaceLines(
          s,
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
    db.tx(_.execute(deleteCartCmd)(cartKey(owner))).void

/** Orders are stored relationally: the order row, its lines (+ artwork links), staff notes and an insert-only
  * `order_status_events` table that is the source of truth for the audit timeline.
  */
private[ordering] final class PostgresOrderRepository(db: Database) extends OrderRepository:

  private val selectOrders: AppliedFragment =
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
          FROM ordering.orders"""(Void)

  private val loadEventsQ: Query[List[String], StatusEventRow] =
    sql"""SELECT order_id, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref,
                 actor_name, note, occurred_at
          FROM ordering.order_status_events WHERE order_id = ANY(${SqlColumns.textList})
          ORDER BY order_id, seq""".query(statusEventRowCodec)

  private val loadNotesQ: Query[List[String], InternalNoteRow] =
    sql"""SELECT order_id, author_id, author_name, text, created_at
          FROM ordering.order_internal_notes WHERE order_id = ANY(${SqlColumns.textList})
          ORDER BY order_id, position""".query(internalNoteRowCodec)

  private val upsertOrderCmd: Command[OrderRow] =
    sql"""INSERT INTO ordering.orders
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
          VALUES ${orderRowCodec.values}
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
            updated_at = now()""".command

  private val deleteNotesCmd: Command[OrderId] =
    sql"DELETE FROM ordering.order_internal_notes WHERE order_id = $orderId".command

  private val insertNoteCmd: Command[(OrderId, Int, EmployeeId, Option[NonEmptyString], NonEmptyString, Instant)] =
    sql"""INSERT INTO ordering.order_internal_notes (order_id, position, author_id, author_name, text, created_at)
          VALUES ($orderId, $int4, $employeeId, ${nonEmptyString.opt}, $nonEmptyString, $instant)""".command

  private val countStatusEventsQ: Query[OrderId, Long] =
    sql"SELECT count(*) FROM ordering.order_status_events WHERE order_id = $orderId".query(int8)

  private val insertStatusEventCmd: Command[
    (
        OrderId,
        Int,
        Option[OrderStatusKind],
        Option[NonEmptyString],
        OrderStatusKind,
        Option[NonEmptyString],
        String,
        Option[String],
        Option[NonEmptyString],
        Option[String],
        Instant
    )
  ] =
    sql"""INSERT INTO ordering.order_status_events
            (order_id, seq, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref, actor_name,
             note, occurred_at)
          VALUES ($orderId, $int4, ${orderStatusKind.opt}, ${nonEmptyString.opt}, $orderStatusKind,
                  ${nonEmptyString.opt}, $text, ${text.opt}, ${nonEmptyString.opt}, ${text.opt}, $instant)
          ON CONFLICT (order_id, seq) DO NOTHING""".command

  private def load(where: AppliedFragment): IO[List[Order]] =
    val af = selectOrders |+| where
    db.run { s =>
      for
        rows <- s.execute(af.fragment.query(orderRowCodec))(af.argument)
        ids = rows.map(_.core.id.value)
        (lines, artworks) <- loadLines(s, "order_lines", "order_id", specNote = true, ids)
        events            <- if ids.isEmpty then IO.pure(Nil) else s.execute(loadEventsQ)(ids)
        notes             <- if ids.isEmpty then IO.pure(Nil) else s.execute(loadNotesQ)(ids)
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
        val eventsBy = events.groupMap(_.orderId)(_.toEvent)
        val notesBy  = notes.groupMap(_.orderId)(_.toNote)
        rows.map { r =>
          val core = r.core
          val c    = r.customer
          val p    = r.payment
          Order(
            id = core.id,
            orderNumber = core.orderNumber,
            customer = OrderCustomerSnapshot(
              c.customerId,
              c.customerSegment,
              c.customerName,
              c.customerEmail,
              c.customerPhone,
              c.companyName,
              c.companyRegNo,
              c.companyVatId,
              c.customerLanguage
            ),
            billingAddress = Address(c.billingStreet, c.billingCity, c.billingPostalCode, c.billingCountryCode),
            delivery = r.delivery.toDomain,
            payment = PaymentRecord(p.paymentMethod, p.paymentStatus, p.paymentReference, p.paymentConfirmedAt),
            status = statusOf(core.status, core.statusReason),
            lines = NonEmptyChunk
              .fromIterableOption(linesBy.getOrElse(core.id.value, Nil))
              .getOrElse(throw new IllegalStateException(s"Order '${core.id.value}' has no lines")),
            totals = OrderTotals(
              p.linesNetTotal,
              p.shippingNet,
              p.taxTotal,
              p.grandTotalGross,
              p.currency,
              p.promoDiscountNet
            ),
            customerNote = core.customerNote,
            placedAt = core.placedAt,
            appliedPromo = promoOf(p.promoCodeId, p.promoCode, p.promoDiscountSnapshot, p.promoFreeDelivery),
            statusHistory = eventsBy.getOrElse(core.id, Nil),
            internalNotes = notesBy.getOrElse(core.id, Nil),
            previousStatusBeforeHold = core.previousStatus.map(statusOf(_, core.previousStatusReason)),
            accessKey = p.accessKey
          )
        }
    }

  override def findById(id: OrderId): IO[Option[Order]] =
    load(sql" WHERE id = $orderId"(id)).map(_.headOption)

  override def findByAccessKey(key: OrderAccessKey): IO[Option[Order]] =
    load(sql" WHERE access_key = $orderAccessKey"(key)).map(_.headOption)

  override def search(filter: OrderFilter): IO[List[Order]] =
    val statuses   = filter.statuses.toList.map(_.toString).sorted
    val conditions = List(
      Option.when(filter.statuses.nonEmpty)(sql"status = ANY(${SqlColumns.textList})"(statuses)),
      filter.paymentStatus.map(ps => sql"payment_status = $paymentStatus"(ps)),
      filter.customerId.map(cid => sql"customer_id = $customerId"(cid)),
      OrderSearch
        .needle(filter)
        .map(
          SqlWhere.containsAny(_, "order_number", "customer_name", "customer_email", "company_name", "company_reg_no")
        )
    ).flatten
    load(SqlWhere(conditions) |+| sql""" ORDER BY placed_at DESC, id COLLATE "C" DESC"""(Void))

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
    val row          = OrderRow(
      core = OrderCoreRow(
        id = order.id,
        orderNumber = order.orderNumber,
        status = status,
        statusReason = reason,
        previousStatus = previous.map(_._1),
        previousStatusReason = previous.flatMap(_._2),
        placedAt = order.placedAt,
        customerNote = order.customerNote
      ),
      customer = OrderCustomerRow(
        customerId = c.customerId,
        customerSegment = c.segment,
        customerName = c.fullName,
        customerEmail = c.email,
        customerPhone = c.phone,
        companyName = c.companyName,
        companyRegNo = c.companyRegNo,
        companyVatId = c.vatId,
        customerLanguage = c.language,
        billingStreet = b.street,
        billingCity = b.city,
        billingPostalCode = b.postalCode,
        billingCountryCode = b.countryCode
      ),
      delivery = OrderDeliveryRow(
        deliveryKind = deliveryKind,
        pickupLocationId = pickupId,
        courierServiceId = courier.map(_._1),
        shippingStreet = ship.map(_.street),
        shippingCity = ship.map(_.city),
        shippingPostalCode = ship.map(_.postalCode),
        shippingCountryCode = ship.map(_.countryCode),
        shippingFeeNet = courier.map(_._3),
        shippingTaxRate = courier.map(_._4)
      ),
      payment = OrderPaymentTotalsRow(
        paymentMethod = order.payment.method,
        paymentStatus = order.payment.status,
        paymentReference = order.payment.externalReference,
        paymentConfirmedAt = order.payment.confirmedAt,
        currency = t.currency,
        linesNetTotal = t.linesNetTotal,
        shippingNet = t.shippingNet,
        promoDiscountNet = t.promoDiscountNet,
        taxTotal = t.taxTotal,
        grandTotalGross = t.grandTotalGross,
        promoCodeId = promo.map(_.codeId),
        promoCode = promo.map(_.code),
        promoDiscountSnapshot = promo.map(_.discountNet),
        promoFreeDelivery = promo.map(_.freeDelivery),
        accessKey = order.accessKey
      )
    )
    db.tx { s =>
      for
        _ <- s.execute(upsertOrderCmd)(row)
        // Lines are editable by staff until production: replace them wholesale.
        _ <- replaceLines(
          s,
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
        _ <- s.execute(deleteNotesCmd)(order.id)
        _ <- order.internalNotes.zipWithIndex.traverse_ { (n, i) =>
          s.execute(insertNoteCmd)((order.id, i, n.authorId, n.authorName, n.text, n.createdAt))
        }
        // Append only the status events not yet persisted (history is immutable).
        persisted <- s.unique(countStatusEventsQ)(order.id)
        _         <- order.statusHistory.zipWithIndex.drop(persisted.toInt).traverse_ { (ev, seq) =>
          val from              = ev.from.map(statusColumns)
          val (to, toReason)    = statusColumns(ev.to)
          val (kind, ref, name) = actorColumns(ev.actor)
          s.execute(insertStatusEventCmd)(
            (order.id, seq, from.map(_._1), from.flatMap(_._2), to, toReason, kind, ref, name, ev.note, ev.occurredAt)
          )
        }
      yield ()
    }

private[ordering] final class PostgresDeliveryCatalogRepository(db: Database) extends DeliveryCatalogRepository:

  private val pickupLocationsQ: Query[Void, PickupRow] =
    sql"SELECT id, name, address, opening_hours, is_active FROM ordering.pickup_locations ORDER BY position"
      .query(pickupRowCodec)

  private val upsertPickupCmd: Command[PickupRow] =
    sql"""INSERT INTO ordering.pickup_locations (id, name, address, opening_hours, is_active)
          VALUES ${pickupRowCodec.values}
          ON CONFLICT (id) DO UPDATE SET
            name = EXCLUDED.name, address = EXCLUDED.address, opening_hours = EXCLUDED.opening_hours,
            is_active = EXCLUDED.is_active, updated_at = now()""".command

  private val deletePickupCmd: Command[DeliveryOptionId] =
    sql"DELETE FROM ordering.pickup_locations WHERE id = $deliveryOptionId".command

  private val couriersByCurrencyQ: Query[Currency, CourierRow] =
    sql"""SELECT id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net,
                 max_weight_grams, is_active
          FROM ordering.courier_options WHERE currency = $currency ORDER BY position""".query(courierRowCodec)

  private val allCouriersQ: Query[Void, CourierRow] =
    sql"""SELECT id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net,
                 max_weight_grams, is_active
          FROM ordering.courier_options ORDER BY currency, position""".query(courierRowCodec)

  private val upsertCourierCmd: Command[CourierRow] =
    sql"""INSERT INTO ordering.courier_options
            (id, name, estimated_delivery, fee_net, currency, tax_rate, free_shipping_threshold_net, max_weight_grams,
             is_active)
          VALUES ${courierRowCodec.values}
          ON CONFLICT (currency, id) DO UPDATE SET
            name = EXCLUDED.name, estimated_delivery = EXCLUDED.estimated_delivery, fee_net = EXCLUDED.fee_net,
            tax_rate = EXCLUDED.tax_rate, free_shipping_threshold_net = EXCLUDED.free_shipping_threshold_net,
            max_weight_grams = EXCLUDED.max_weight_grams, is_active = EXCLUDED.is_active,
            updated_at = now()""".command

  private val deleteCourierCmd: Command[(Currency, DeliveryOptionId)] =
    sql"DELETE FROM ordering.courier_options WHERE currency = $currency AND id = $deliveryOptionId".command

  private val bankByCurrencyQ: Query[Currency, BankAccountRow] =
    sql"SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts WHERE currency = $currency"
      .query(bankAccountRowCodec)

  private val allBanksQ: Query[Void, BankAccountRow] =
    sql"SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts".query(bankAccountRowCodec)

  private val upsertBankCmd: Command[BankAccountRow] =
    sql"""INSERT INTO ordering.bank_accounts (currency, iban, bic, account_holder)
          VALUES ${bankAccountRowCodec.values}
          ON CONFLICT (currency) DO UPDATE SET
            iban = EXCLUDED.iban, bic = EXCLUDED.bic, account_holder = EXCLUDED.account_holder,
            updated_at = now()""".command

  override def pickupLocations: IO[List[ShopPickupLocation]] =
    db.run(_.execute(pickupLocationsQ)).map(_.map(_.toDomain))

  override def savePickupLocation(loc: ShopPickupLocation): IO[Unit] =
    db.tx(_.execute(upsertPickupCmd)(PickupRow(loc.id, loc.name, loc.address, loc.openingHours, loc.isActive))).void

  override def deletePickupLocation(id: DeliveryOptionId): IO[Unit] =
    db.tx(_.execute(deletePickupCmd)(id)).void

  override def courierOptions(currency: Currency): IO[List[CourierServiceOption]] =
    db.run(_.execute(couriersByCurrencyQ)(currency)).map(_.map(_.toDomain))

  override def allCourierOptions: IO[List[CourierServiceOption]] =
    db.run(_.execute(allCouriersQ)).map(_.map(_.toDomain))

  override def saveCourierOption(o: CourierServiceOption): IO[Unit] =
    db.tx(
      _.execute(upsertCourierCmd)(
        CourierRow(
          o.id,
          o.name,
          o.estimatedDelivery,
          o.feeNet,
          o.currency,
          o.taxRate,
          o.freeShippingThresholdNet,
          o.maxWeightGrams,
          o.isActive
        )
      )
    ).void

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): IO[Unit] =
    db.tx(_.execute(deleteCourierCmd)((currency, id))).void

  override def bankAccount(currency: Currency): IO[Option[BankAccountConfig]] =
    db.run(_.option(bankByCurrencyQ)(currency)).map(_.map(_.toDomain))

  override def allBankAccounts: IO[Map[Currency, BankAccountConfig]] =
    db.run(_.execute(allBanksQ)).map(_.map(r => r.currency -> r.toDomain).toMap)

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): IO[Unit] =
    db.tx(_.execute(upsertBankCmd)(BankAccountRow(currency, config.iban, config.bic, config.accountHolder))).void

/** PostgreSQL-backed ordering repositories. */
private[ordering] final case class OrderingRepositories(
    carts: PostgresCartRepository,
    orders: PostgresOrderRepository,
    delivery: PostgresDeliveryCatalogRepository
)

object OrderingDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("ordering", EmbeddedMigrations.scripts, "V1__ordering.sql")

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
