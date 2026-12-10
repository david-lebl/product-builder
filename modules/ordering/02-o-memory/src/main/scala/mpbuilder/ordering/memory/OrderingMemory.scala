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
import zio.*

/** In-memory `CartRepository` (one cart per shopper). */
final class InMemoryCartRepository(
    ref: Ref[Map[Shopper, Cart]]
) extends CartRepository:

  override def find(owner: Shopper): UIO[Option[Cart]] =
    ref.get.map(_.get(owner))

  override def save(cart: Cart): UIO[Unit] =
    ref.update(_ + (cart.owner -> cart))

  override def delete(owner: Shopper): UIO[Unit] =
    ref.update(_ - owner)

final class InMemoryOrderRepository(
    ref: Ref[Map[OrderId, Order]]
) extends OrderRepository:

  override def findById(id: OrderId): UIO[Option[Order]] =
    ref.get.map(_.get(id))

  override def findByAccessKey(key: OrderAccessKey): UIO[Option[Order]] =
    ref.get.map(_.values.find(_.accessKey.contains(key)))

  override def search(filter: OrderFilter): UIO[List[Order]] =
    ref.get.map(all => OrderSearch(filter, all.values))

  override def save(order: Order): UIO[Unit] =
    ref.update(_ + (order.id -> order))

final class InMemoryDeliveryCatalogRepository(
    pickupsRef: Ref[List[ShopPickupLocation]],
    couriersRef: Ref[Map[Currency, List[CourierServiceOption]]],
    accountsRef: Ref[Map[Currency, BankAccountConfig]]
) extends DeliveryCatalogRepository:

  override def pickupLocations: UIO[List[ShopPickupLocation]] =
    pickupsRef.get

  override def savePickupLocation(loc: ShopPickupLocation): UIO[Unit] =
    pickupsRef.update(list => list.filterNot(_.id == loc.id) :+ loc)

  override def deletePickupLocation(id: DeliveryOptionId): UIO[Unit] =
    pickupsRef.update(_.filterNot(_.id == id))

  override def courierOptions(currency: Currency): UIO[List[CourierServiceOption]] =
    couriersRef.get.map(_.getOrElse(currency, Nil))

  override def allCourierOptions: UIO[List[CourierServiceOption]] =
    couriersRef.get.map(_.values.flatten.toList)

  override def saveCourierOption(opt: CourierServiceOption): UIO[Unit] =
    couriersRef.update { m =>
      val current = m.getOrElse(opt.currency, Nil).filterNot(_.id == opt.id)
      m + (opt.currency -> (current :+ opt))
    }

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): UIO[Unit] =
    couriersRef.update { m =>
      m.updatedWith(currency)(_.map(_.filterNot(_.id == id)))
    }

  override def bankAccount(currency: Currency): UIO[Option[BankAccountConfig]] =
    accountsRef.get.map(_.get(currency))

  override def allBankAccounts: UIO[Map[Currency, BankAccountConfig]] =
    accountsRef.get

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): UIO[Unit] =
    accountsRef.update(_ + (currency -> config))

/** In-memory ordering adapter: repositories and the ordering services over them, starting from the given records. */
object OrderingMemory:

  def cartRepository: UIO[InMemoryCartRepository] =
    Ref.make(Map.empty[Shopper, Cart]).map(new InMemoryCartRepository(_))

  def orderRepository(initial: List[Order] = Nil): UIO[InMemoryOrderRepository] =
    Ref.make(initial.map(o => o.id -> o).toMap).map(new InMemoryOrderRepository(_))

  def deliveryCatalog(
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): UIO[InMemoryDeliveryCatalogRepository] =
    for
      p <- Ref.make(pickups)
      c <- Ref.make(couriers)
      a <- Ref.make(bankAccounts)
    yield new InMemoryDeliveryCatalogRepository(p, c, a)

  def services(
      eventBus: EventBus,
      orders: List[Order] = Nil,
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): UIO[OrderingServices] =
    for
      carts    <- cartRepository
      delivery <- deliveryCatalog(pickups, couriers, bankAccounts)
      orderRep <- orderRepository(orders)
    yield OrderingServices(
      OrderingCoreLayers.cartService(carts),
      OrderingCoreLayers.checkoutOptionsService(delivery),
      OrderingCoreLayers.orderService(orderRep, eventBus)
    )
