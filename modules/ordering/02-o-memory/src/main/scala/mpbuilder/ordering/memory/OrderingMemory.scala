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
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** In-memory `CartRepository` (one cart per shopper). */
final class InMemoryCartRepository(
    ref: Ref[IO, Map[Shopper, Cart]]
) extends CartRepository:

  override def find(owner: Shopper): IO[Option[Cart]] =
    ref.get.map(_.get(owner))

  override def save(cart: Cart): IO[Unit] =
    ref.update(_ + (cart.owner -> cart))

  override def delete(owner: Shopper): IO[Unit] =
    ref.update(_ - owner)

final class InMemoryOrderRepository(
    ref: Ref[IO, Map[OrderId, Order]]
) extends OrderRepository:

  override def findById(id: OrderId): IO[Option[Order]] =
    ref.get.map(_.get(id))

  override def findByAccessKey(key: OrderAccessKey): IO[Option[Order]] =
    ref.get.map(_.values.find(_.accessKey.contains(key)))

  override def search(filter: OrderFilter): IO[List[Order]] =
    ref.get.map(all => OrderSearch(filter, all.values))

  override def save(order: Order): IO[Unit] =
    ref.update(_ + (order.id -> order))

final class InMemoryDeliveryCatalogRepository(
    pickupsRef: Ref[IO, List[ShopPickupLocation]],
    couriersRef: Ref[IO, Map[Currency, List[CourierServiceOption]]],
    accountsRef: Ref[IO, Map[Currency, BankAccountConfig]]
) extends DeliveryCatalogRepository:

  override def pickupLocations: IO[List[ShopPickupLocation]] =
    pickupsRef.get

  override def savePickupLocation(loc: ShopPickupLocation): IO[Unit] =
    pickupsRef.update(list => list.filterNot(_.id == loc.id) :+ loc)

  override def deletePickupLocation(id: DeliveryOptionId): IO[Unit] =
    pickupsRef.update(_.filterNot(_.id == id))

  override def courierOptions(currency: Currency): IO[List[CourierServiceOption]] =
    couriersRef.get.map(_.getOrElse(currency, Nil))

  override def allCourierOptions: IO[List[CourierServiceOption]] =
    couriersRef.get.map(_.values.flatten.toList)

  override def saveCourierOption(opt: CourierServiceOption): IO[Unit] =
    couriersRef.update { m =>
      val current = m.getOrElse(opt.currency, Nil).filterNot(_.id == opt.id)
      m + (opt.currency -> (current :+ opt))
    }

  override def deleteCourierOption(id: DeliveryOptionId, currency: Currency): IO[Unit] =
    couriersRef.update { m =>
      m.updatedWith(currency)(_.map(_.filterNot(_.id == id)))
    }

  override def bankAccount(currency: Currency): IO[Option[BankAccountConfig]] =
    accountsRef.get.map(_.get(currency))

  override def allBankAccounts: IO[Map[Currency, BankAccountConfig]] =
    accountsRef.get

  override def saveBankAccount(currency: Currency, config: BankAccountConfig): IO[Unit] =
    accountsRef.update(_ + (currency -> config))

/** In-memory ordering adapter: repositories and the ordering services over them, starting from the given records. */
object OrderingMemory:

  def cartRepository: IO[InMemoryCartRepository] =
    IO.ref(Map.empty[Shopper, Cart]).map(new InMemoryCartRepository(_))

  def orderRepository(initial: List[Order] = Nil): IO[InMemoryOrderRepository] =
    IO.ref(initial.map(o => o.id -> o).toMap).map(new InMemoryOrderRepository(_))

  def deliveryCatalog(
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): IO[InMemoryDeliveryCatalogRepository] =
    for
      p <- IO.ref(pickups)
      c <- IO.ref(couriers)
      a <- IO.ref(bankAccounts)
    yield new InMemoryDeliveryCatalogRepository(p, c, a)

  def services(
      eventBus: EventBus,
      orders: List[Order] = Nil,
      pickups: List[ShopPickupLocation] = Nil,
      couriers: Map[Currency, List[CourierServiceOption]] = Map.empty,
      bankAccounts: Map[Currency, BankAccountConfig] = Map.empty
  ): IO[OrderingServices] =
    for
      carts    <- cartRepository
      delivery <- deliveryCatalog(pickups, couriers, bankAccounts)
      orderRep <- orderRepository(orders)
    yield OrderingServices(
      OrderingCoreLayers.cartService(carts),
      OrderingCoreLayers.checkoutOptionsService(delivery),
      OrderingCoreLayers.orderService(orderRep, eventBus)
    )
