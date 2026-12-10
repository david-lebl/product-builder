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
import kyo.*

/** In-memory `CartRepository` (one cart per shopper). */
final class InMemoryCartRepository(
    ref: AtomicRef[Map[Shopper, Cart]]
) extends CartRepository:

  override def find(owner: Shopper): AppIO[Option[Cart]] =
    ref.get.map(_.get(owner))

  override def save(cart: Cart): AppIO[Unit] =
    ref.update(_ + (cart.owner -> cart))

  override def delete(owner: Shopper): AppIO[Unit] =
    ref.update(_ - owner)

final class InMemoryOrderRepository(
    ref: AtomicRef[Map[OrderId, Order]]
) extends OrderRepository:

  override def findById(id: OrderId): AppIO[Option[Order]] =
    ref.get.map(_.get(id))

  override def findByAccessKey(key: OrderAccessKey): AppIO[Option[Order]] =
    ref.get.map(_.values.find(_.accessKey.contains(key)))

  override def search(filter: OrderFilter): AppIO[List[Order]] =
    ref.get.map(all => OrderSearch(filter, all.values))

  override def save(order: Order): AppIO[Unit] =
    ref.update(_ + (order.id -> order))

final class InMemoryDeliveryCatalogRepository(
    pickupsRef: AtomicRef[List[ShopPickupLocation]],
    couriersRef: AtomicRef[Map[Currency, List[CourierServiceOption]]],
    accountsRef: AtomicRef[Map[Currency, BankAccountConfig]]
) extends DeliveryCatalogRepository:

  override def pickupLocations: AppIO[List[ShopPickupLocation]] =
    pickupsRef.get

  override def savePickupLocation(loc: ShopPickupLocation): AppIO[Unit] =
    pickupsRef.update(list => list.filterNot(_.id == loc.id) :+ loc)

  override def deletePickupLocation(id: DeliveryOptionId): AppIO[Unit] =
    pickupsRef.update(_.filterNot(_.id == id))

  override def courierOptions(currency: Currency): AppIO[List[CourierServiceOption]] =
    couriersRef.get.map(_.getOrElse(currency, Nil))

  override def allCourierOptions: AppIO[List[CourierServiceOption]] =
    couriersRef.get.map(_.values.flatten.toList)

  override def saveCourierOption(opt: CourierServiceOption): AppIO[Unit] =
    couriersRef.update { m =>
      val current = m.getOrElse(opt.currency, Nil).filterNot(_.id == opt.id)
      m + (opt.currency -> (current :+ opt))
    }

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): AppIO[Unit] =
    couriersRef.update { m =>
      m.updatedWith(currency)(_.map(_.filterNot(_.id == id)))
    }

  override def bankAccount(currency: Currency): AppIO[Option[BankAccountConfig]] =
    accountsRef.get.map(_.get(currency))

  override def allBankAccounts: AppIO[Map[Currency, BankAccountConfig]] =
    accountsRef.get

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): AppIO[Unit] =
    accountsRef.update(_ + (currency -> config))

/** In-memory ordering adapter: repositories and the ordering services over them, starting from the given records. */
object OrderingMemory:

  def cartRepository: InMemoryCartRepository < Sync =
    AtomicRef.init(Map.empty[Shopper, Cart]).map(new InMemoryCartRepository(_))

  def orderRepository(initial: List[Order] = Nil): InMemoryOrderRepository < Sync =
    AtomicRef.init(initial.map(o => o.id -> o).toMap).map(new InMemoryOrderRepository(_))

  def deliveryCatalog(
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): InMemoryDeliveryCatalogRepository < Sync =
    for
      p <- AtomicRef.init(pickups)
      c <- AtomicRef.init(couriers)
      a <- AtomicRef.init(bankAccounts)
    yield new InMemoryDeliveryCatalogRepository(p, c, a)

  def services(
      eventBus: EventBus,
      orders: List[Order] = Nil,
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): OrderingServices < Sync =
    for
      carts    <- cartRepository
      delivery <- deliveryCatalog(pickups, couriers, bankAccounts)
      orderRep <- orderRepository(orders)
    yield OrderingServices(
      OrderingCoreLayers.cartService(carts),
      OrderingCoreLayers.checkoutOptionsService(delivery),
      OrderingCoreLayers.orderService(orderRep, eventBus)
    )
