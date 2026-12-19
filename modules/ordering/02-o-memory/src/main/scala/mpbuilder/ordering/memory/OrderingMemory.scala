package mpbuilder.ordering.memory

import mpbuilder.ordering.*
import mpbuilder.ordering.core.{
  Cart,
  CartRepository,
  DeliveryCatalogRepository,
  Order,
  OrderRepository,
  OrderSearch,
  OrderingCoreLayers
}
import mpbuilder.shared.*
import java.util.concurrent.atomic.AtomicReference

/** In-memory `CartRepository` (one cart per shopper). */
final class InMemoryCartRepository(
    ref: AtomicReference[Map[Shopper, Cart]]
) extends CartRepository:

  override def find(owner: Shopper): Option[Cart] =
    ref.get().get(owner)

  override def save(cart: Cart): Unit =
    ref.update(_ + (cart.owner -> cart))

  override def delete(owner: Shopper): Unit =
    ref.update(_ - owner)

final class InMemoryOrderRepository(
    ref: AtomicReference[Map[OrderId, Order]]
) extends OrderRepository:

  override def findById(id: OrderId): Option[Order] =
    ref.get().get(id)

  override def findByAccessKey(key: OrderAccessKey): Option[Order] =
    ref.get().values.find(_.accessKey.contains(key))

  override def search(filter: OrderFilter): List[Order] =
    OrderSearch(filter, ref.get().values)

  override def save(order: Order): Unit =
    ref.update(_ + (order.id -> order))

final class InMemoryDeliveryCatalogRepository(
    pickupsRef: AtomicReference[List[ShopPickupLocation]],
    couriersRef: AtomicReference[Map[Currency, List[CourierServiceOption]]],
    accountsRef: AtomicReference[Map[Currency, BankAccountConfig]]
) extends DeliveryCatalogRepository:

  override def pickupLocations: List[ShopPickupLocation] =
    pickupsRef.get()

  override def savePickupLocation(loc: ShopPickupLocation): Unit =
    pickupsRef.update(list => list.filterNot(_.id == loc.id) :+ loc)

  override def deletePickupLocation(id: DeliveryOptionId): Unit =
    pickupsRef.update(_.filterNot(_.id == id))

  override def courierOptions(currency: Currency): List[CourierServiceOption] =
    couriersRef.get().getOrElse(currency, Nil)

  override def allCourierOptions: List[CourierServiceOption] =
    couriersRef.get().values.flatten.toList

  override def saveCourierOption(opt: CourierServiceOption): Unit =
    couriersRef.update { m =>
      val current = m.getOrElse(opt.currency, Nil).filterNot(_.id == opt.id)
      m + (opt.currency -> (current :+ opt))
    }

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): Unit =
    couriersRef.update { m =>
      m.updatedWith(currency)(_.map(_.filterNot(_.id == id)))
    }

  override def bankAccount(currency: Currency): Option[BankAccountConfig] =
    accountsRef.get().get(currency)

  override def allBankAccounts: Map[Currency, BankAccountConfig] =
    accountsRef.get()

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): Unit =
    accountsRef.update(_ + (currency -> config))

/** In-memory ordering adapter: repositories and the ordering services over them, starting from the given records. */
object OrderingMemory:

  def cartRepository: InMemoryCartRepository =
    new InMemoryCartRepository(new AtomicReference(Map.empty))

  def orderRepository(initial: List[Order] = Nil): InMemoryOrderRepository =
    new InMemoryOrderRepository(new AtomicReference(initial.map(o => o.id -> o).toMap))

  def deliveryCatalog(
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): InMemoryDeliveryCatalogRepository =
    new InMemoryDeliveryCatalogRepository(
      new AtomicReference(pickups),
      new AtomicReference(couriers),
      new AtomicReference(bankAccounts)
    )

  def services(
      eventBus: EventBus,
      orders: List[Order] = Nil,
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): OrderingServices =
    val carts    = cartRepository
    val delivery = deliveryCatalog(pickups, couriers, bankAccounts)
    val orderRep = orderRepository(orders)
    OrderingServices(
      OrderingCoreLayers.cartService(carts),
      OrderingCoreLayers.checkoutOptionsService(delivery),
      OrderingCoreLayers.orderService(orderRep, eventBus)
    )
