//! Outbound ports (Scala `core` repositories, `private[ordering]`).

use std::collections::BTreeMap;

use async_trait::async_trait;

use mp_shared::{Currency, OrderId, Shopper};

use crate::checkout::{BankAccountConfig, CourierServiceOption, ShopPickupLocation};
use crate::core::cart::Cart;
use crate::core::order::Order;
use crate::ids::{DeliveryOptionId, OrderAccessKey};
use crate::order::OrderFilter;

#[async_trait]
pub(crate) trait CartRepository: Send + Sync {
    async fn find(&self, owner: &Shopper) -> Option<Cart>;
    async fn save(&self, cart: &Cart);
    async fn delete(&self, owner: &Shopper);
}

#[async_trait]
pub(crate) trait OrderRepository: Send + Sync {
    async fn find_by_id(&self, id: &OrderId) -> Option<Order>;
    async fn find_by_access_key(&self, key: &OrderAccessKey) -> Option<Order>;
    /// Orders matching `filter` (semantics: [`search::matches`](crate::core::search::matches)), newest first.
    async fn search(&self, filter: &OrderFilter) -> Vec<Order>;
    async fn save(&self, order: &Order);
}

#[async_trait]
pub(crate) trait DeliveryCatalogRepository: Send + Sync {
    async fn pickup_locations(&self) -> Vec<ShopPickupLocation>;
    async fn save_pickup_location(&self, _loc: &ShopPickupLocation) {}
    async fn delete_pickup_location(&self, _id: &DeliveryOptionId) {}
    async fn courier_options(&self, currency: Currency) -> Vec<CourierServiceOption>;
    async fn all_courier_options(&self) -> Vec<CourierServiceOption> {
        let mut all = Vec::new();
        for c in Currency::ALL {
            all.extend(self.courier_options(*c).await);
        }
        all
    }
    async fn save_courier_option(&self, _opt: &CourierServiceOption) {}
    async fn delete_courier_option(&self, _id: &DeliveryOptionId, _currency: Currency) {}
    async fn bank_account(&self, currency: Currency) -> Option<BankAccountConfig>;
    async fn all_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig> {
        let mut all = BTreeMap::new();
        for c in Currency::ALL {
            if let Some(a) = self.bank_account(*c).await {
                all.insert(*c, a);
            }
        }
        all
    }
    async fn save_bank_account(&self, _currency: Currency, _config: &BankAccountConfig) {}
}
