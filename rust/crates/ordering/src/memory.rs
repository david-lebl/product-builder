//! In-memory adapter (Scala `02-o-memory` `OrderingMemory`): repositories over `Mutex`-guarded maps and the ordering
//! services over them, starting from the given records.

use std::collections::{BTreeMap, HashMap};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;

use mp_shared::{Currency, EventBus, OrderId, Shopper};

use crate::checkout::{BankAccountConfig, CourierServiceOption, ShopPickupLocation};
use crate::core::cart::Cart;
use crate::core::live;
use crate::core::order::Order;
use crate::core::repos::{CartRepository, DeliveryCatalogRepository, OrderRepository};
use crate::core::search;
use crate::ids::{DeliveryOptionId, OrderAccessKey};
use crate::order::OrderFilter;
use crate::services::OrderingServices;

/// One cart per shopper.
#[derive(Default)]
pub(crate) struct InMemoryCartRepository {
    carts: Mutex<HashMap<Shopper, Cart>>,
}

#[async_trait]
impl CartRepository for InMemoryCartRepository {
    async fn find(&self, owner: &Shopper) -> Option<Cart> {
        self.carts.lock().expect("carts").get(owner).cloned()
    }

    async fn save(&self, cart: &Cart) {
        self.carts
            .lock()
            .expect("carts")
            .insert(cart.owner.clone(), cart.clone());
    }

    async fn delete(&self, owner: &Shopper) {
        self.carts.lock().expect("carts").remove(owner);
    }
}

pub(crate) struct InMemoryOrderRepository {
    orders: Mutex<HashMap<OrderId, Order>>,
}

#[async_trait]
impl OrderRepository for InMemoryOrderRepository {
    async fn find_by_id(&self, id: &OrderId) -> Option<Order> {
        self.orders.lock().expect("orders").get(id).cloned()
    }

    async fn find_by_access_key(&self, key: &OrderAccessKey) -> Option<Order> {
        self.orders
            .lock()
            .expect("orders")
            .values()
            .find(|o| o.access_key.as_ref() == Some(key))
            .cloned()
    }

    async fn search(&self, filter: &OrderFilter) -> Vec<Order> {
        search::search(filter, self.orders.lock().expect("orders").values())
    }

    async fn save(&self, order: &Order) {
        self.orders
            .lock()
            .expect("orders")
            .insert(order.id.clone(), order.clone());
    }
}

pub(crate) struct InMemoryDeliveryCatalogRepository {
    pickups: Mutex<Vec<ShopPickupLocation>>,
    couriers: Mutex<BTreeMap<Currency, Vec<CourierServiceOption>>>,
    accounts: Mutex<BTreeMap<Currency, BankAccountConfig>>,
}

#[async_trait]
impl DeliveryCatalogRepository for InMemoryDeliveryCatalogRepository {
    async fn pickup_locations(&self) -> Vec<ShopPickupLocation> {
        self.pickups.lock().expect("pickups").clone()
    }

    async fn save_pickup_location(&self, loc: &ShopPickupLocation) {
        let mut list = self.pickups.lock().expect("pickups");
        list.retain(|l| l.id != loc.id);
        list.push(loc.clone());
    }

    async fn delete_pickup_location(&self, id: &DeliveryOptionId) {
        self.pickups
            .lock()
            .expect("pickups")
            .retain(|l| &l.id != id);
    }

    async fn courier_options(&self, currency: Currency) -> Vec<CourierServiceOption> {
        self.couriers
            .lock()
            .expect("couriers")
            .get(&currency)
            .cloned()
            .unwrap_or_default()
    }

    async fn all_courier_options(&self) -> Vec<CourierServiceOption> {
        self.couriers
            .lock()
            .expect("couriers")
            .values()
            .flatten()
            .cloned()
            .collect()
    }

    async fn save_courier_option(&self, opt: &CourierServiceOption) {
        let mut m = self.couriers.lock().expect("couriers");
        let list = m.entry(opt.currency).or_default();
        list.retain(|o| o.id != opt.id);
        list.push(opt.clone());
    }

    async fn delete_courier_option(&self, id: &DeliveryOptionId, currency: Currency) {
        if let Some(list) = self.couriers.lock().expect("couriers").get_mut(&currency) {
            list.retain(|o| &o.id != id);
        }
    }

    async fn bank_account(&self, currency: Currency) -> Option<BankAccountConfig> {
        self.accounts
            .lock()
            .expect("accounts")
            .get(&currency)
            .cloned()
    }

    async fn all_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig> {
        self.accounts.lock().expect("accounts").clone()
    }

    async fn save_bank_account(&self, currency: Currency, config: &BankAccountConfig) {
        self.accounts
            .lock()
            .expect("accounts")
            .insert(currency, config.clone());
    }
}

pub(crate) fn cart_repository() -> InMemoryCartRepository {
    InMemoryCartRepository::default()
}

pub(crate) fn order_repository(initial: Vec<Order>) -> InMemoryOrderRepository {
    InMemoryOrderRepository {
        orders: Mutex::new(initial.into_iter().map(|o| (o.id.clone(), o)).collect()),
    }
}

pub(crate) fn delivery_catalog(
    pickups: Vec<ShopPickupLocation>,
    couriers: BTreeMap<Currency, Vec<CourierServiceOption>>,
    bank_accounts: BTreeMap<Currency, BankAccountConfig>,
) -> InMemoryDeliveryCatalogRepository {
    InMemoryDeliveryCatalogRepository {
        pickups: Mutex::new(pickups),
        couriers: Mutex::new(couriers),
        accounts: Mutex::new(bank_accounts),
    }
}

/// The ordering services over fresh in-memory repositories seeded with `orders` and the delivery settings (Scala
/// `OrderingMemory.services(eventBus, orders, pickups, couriers, bankAccounts)`; pass empty collections for the
/// Scala defaults). Carts start empty.
pub fn services(
    bus: EventBus,
    orders: Vec<Order>,
    pickups: Vec<ShopPickupLocation>,
    couriers: BTreeMap<Currency, Vec<CourierServiceOption>>,
    bank_accounts: BTreeMap<Currency, BankAccountConfig>,
) -> OrderingServices {
    live::services(
        Arc::new(cart_repository()),
        Arc::new(delivery_catalog(pickups, couriers, bank_accounts)),
        Arc::new(order_repository(orders)),
        bus,
    )
}
