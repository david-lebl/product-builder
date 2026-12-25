//! Live service implementations (Scala `CartServiceLive`, `CheckoutOptionsServiceLive`, `OrderServiceLive`,
//! `OrderingCoreLayers`).

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::{Decimal, RoundingStrategy};

use mp_shared::time::{self, Instant};
use mp_shared::{
    ArtworkId, ComponentKey, Currency, CustomerId, EmployeeId, EventBus, Money, NonEmptyString,
    OrderId, Quantity, Shopper, TaxRate, decimal,
};

use crate::cart::{CartLine, CartView};
use crate::checkout::{
    BankAccountConfig, CourierServiceOption, DeliveryOptionChoice, DeliveryOptionQuote,
    PaymentInstructions, PaymentOption, ShopPickupLocation,
};
use crate::core::cart::Cart;
use crate::core::order::Order;
use crate::core::repos::{CartRepository, DeliveryCatalogRepository, OrderRepository};
use crate::error::OrderError;
use crate::events::{OrderConfirmed, OrderPaymentStatusChanged, OrderPlaced, OrderStatusChanged};
use crate::ids::{DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber};
use crate::order::{
    DeliverySelection, EditOrderLineCmd, OrderActor, OrderFilter, OrderStatus, OrderView,
    PaymentMethod, PaymentStatus, PlaceOrderCmd,
};
use crate::services::{CartService, CheckoutOptionsService, OrderService, OrderingServices};
use crate::snapshot::AppliedPromoSnapshot;

/// The three services over one family of repositories (Scala `OrderingCoreLayers`).
pub(crate) fn services(
    carts: Arc<dyn CartRepository>,
    delivery: Arc<dyn DeliveryCatalogRepository>,
    orders: Arc<dyn OrderRepository>,
    bus: EventBus,
) -> OrderingServices {
    OrderingServices {
        carts: Arc::new(CartServiceLive { repo: carts }),
        checkout_options: Arc::new(CheckoutOptionsServiceLive { repo: delivery }),
        orders: Arc::new(OrderServiceLive { repo: orders, bus }),
    }
}

// ── Carts ────────────────────────────────────────────────────────────────────

pub(crate) struct CartServiceLive {
    pub(crate) repo: Arc<dyn CartRepository>,
}

impl CartServiceLive {
    /// Applies `f` to `owner`'s cart; without a cart there is nothing to change and the call fails with `missing`.
    async fn update(
        &self,
        owner: &Shopper,
        missing: OrderError,
        f: impl FnOnce(&Cart) -> Result<Cart, OrderError>,
    ) -> Result<CartView, OrderError> {
        let cart = self.repo.find(owner).await.ok_or(missing)?;
        let updated = f(&cart)?;
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }
}

#[async_trait]
impl CartService for CartServiceLive {
    async fn get_cart(&self, owner: &Shopper) -> Option<CartView> {
        self.repo.find(owner).await.map(|c| c.to_view())
    }

    async fn add_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError> {
        let updated = match self.repo.find(owner).await {
            Some(existing) => existing.add_line(line)?,
            None => Cart::start(owner.clone(), line),
        };
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn update_line_copies(
        &self,
        owner: &Shopper,
        line_id: &OrderLineId,
        copies: Quantity,
    ) -> Result<CartView, OrderError> {
        let missing = OrderError::CartLineNotFound {
            line_id: line_id.clone(),
        };
        self.update(owner, missing, |c| {
            c.update_line(line_id, |l| CartLine { copies, ..l })
        })
        .await
    }

    async fn replace_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError> {
        let missing = OrderError::CartLineNotFound {
            line_id: line.line_id.clone(),
        };
        self.update(owner, missing, |c| c.replace_line(line)).await
    }

    async fn remove_line(
        &self,
        owner: &Shopper,
        line_id: &OrderLineId,
    ) -> Result<Option<CartView>, OrderError> {
        let cart = self
            .repo
            .find(owner)
            .await
            .ok_or_else(|| OrderError::CartLineNotFound {
                line_id: line_id.clone(),
            })?;
        let rest = cart.remove_line(line_id)?;
        match &rest {
            None => self.repo.delete(owner).await,
            Some(c) => self.repo.save(c).await,
        }
        Ok(rest.map(|c| c.to_view()))
    }

    async fn clear_cart(&self, owner: &Shopper) {
        self.repo.delete(owner).await
    }

    async fn apply_promo(
        &self,
        owner: &Shopper,
        promo: AppliedPromoSnapshot,
    ) -> Result<CartView, OrderError> {
        self.update(owner, OrderError::EmptyCart {}, |c| Ok(c.with_promo(promo)))
            .await
    }

    async fn remove_promo(&self, owner: &Shopper) -> Option<CartView> {
        let cart = self.repo.find(owner).await?;
        let updated = cart.without_promo();
        self.repo.save(&updated).await;
        Some(updated.to_view())
    }

    async fn transfer_cart(&self, from: &Shopper, to: &Shopper) -> Vec<CartLine> {
        let Some(source) = self.repo.find(from).await else {
            return Vec::new();
        };
        let (merged, dropped) = match self.repo.find(to).await {
            None => (
                Cart {
                    owner: to.clone(),
                    ..source
                },
                Vec::new(),
            ),
            Some(target) => target.absorb(source),
        };
        self.repo.save(&merged).await;
        self.repo.delete(from).await;
        dropped
    }
}

// ── Checkout options ─────────────────────────────────────────────────────────

pub(crate) struct CheckoutOptionsServiceLive {
    pub(crate) repo: Arc<dyn DeliveryCatalogRepository>,
}

/// `BigDecimal.setScale(0, CEILING)`.
fn ceil0(d: Decimal) -> Decimal {
    let mut r = d.round_dp_with_strategy(0, RoundingStrategy::ToPositiveInfinity);
    r.rescale(0);
    r
}

#[async_trait]
impl CheckoutOptionsService for CheckoutOptionsServiceLive {
    async fn available_delivery_options(
        &self,
        currency: Currency,
        items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>,
        free_delivery_promo: bool,
    ) -> Vec<DeliveryOptionQuote> {
        let pickups = self.repo.pickup_locations().await;
        let couriers = self.repo.courier_options(currency).await;
        let pickup_quotes =
            pickups
                .into_iter()
                .filter(|l| l.is_active)
                .map(|loc| DeliveryOptionQuote {
                    id: loc.id,
                    is_pickup: true,
                    name: loc.name,
                    description: loc.address,
                    fee_net: Money::ZERO,
                    tax_rate: TaxRate::ZERO,
                    fee_gross: Money::ZERO,
                    currency,
                    free_shipping_applied: false,
                    available: true,
                    unavailable_reason: None,
                });
        let courier_quotes = couriers.into_iter().filter(|c| c.is_active).map(|svc| {
            let weight_exceeded = match (svc.max_weight_grams, total_weight_grams) {
                (Some(max_g), Some(actual_g)) if actual_g > max_g => Some(format!(
                    "Shipment weight ({} g) exceeds courier limit ({} g)",
                    ceil0(actual_g),
                    ceil0(max_g)
                )),
                _ => None,
            };
            let free_threshold_met = svc
                .free_shipping_threshold_net
                .is_some_and(|th| items_net_subtotal >= th);
            let is_free = free_delivery_promo || free_threshold_met;
            let eff_fee_net = if is_free {
                Money::ZERO
            } else {
                svc.fee_net.rounded()
            };
            let eff_fee_gross = (eff_fee_net + svc.tax_rate.tax_on_net(eff_fee_net)).rounded();
            DeliveryOptionQuote {
                id: svc.id,
                is_pickup: false,
                name: svc.name,
                description: svc.estimated_delivery,
                fee_net: eff_fee_net,
                tax_rate: svc.tax_rate,
                fee_gross: eff_fee_gross,
                currency: svc.currency,
                free_shipping_applied: is_free && svc.fee_net.is_positive(),
                available: weight_exceeded.is_none(),
                unavailable_reason: weight_exceeded,
            }
        });
        pickup_quotes.chain(courier_quotes).collect()
    }

    async fn resolve_delivery(
        &self,
        choice: &DeliveryOptionChoice,
        currency: Currency,
        items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>,
        free_delivery_promo: bool,
    ) -> Result<DeliverySelection, OrderError> {
        match choice {
            DeliveryOptionChoice::ShopPickup { location_id } => {
                let locs = self.repo.pickup_locations().await;
                match locs.iter().find(|l| &l.id == location_id && l.is_active) {
                    None => Err(OrderError::DeliveryOptionNotFound {
                        option_id: location_id.clone(),
                    }),
                    Some(loc) => Ok(DeliverySelection::ShopPickup {
                        location_id: NonEmptyString::unchecked(loc.id.value()),
                    }),
                }
            }
            DeliveryOptionChoice::Courier {
                service_id,
                shipping_address,
            } => {
                let quotes = self
                    .available_delivery_options(
                        currency,
                        items_net_subtotal,
                        total_weight_grams,
                        free_delivery_promo,
                    )
                    .await;
                match quotes
                    .into_iter()
                    .find(|q| !q.is_pickup && &q.id == service_id)
                {
                    None => Err(OrderError::DeliveryOptionNotFound {
                        option_id: service_id.clone(),
                    }),
                    Some(q) if !q.available => Err(OrderError::DeliveryOptionUnavailable {
                        option_id: service_id.clone(),
                        reason: q
                            .unavailable_reason
                            .unwrap_or_else(|| "Unavailable".to_string()),
                    }),
                    Some(q) => Ok(DeliverySelection::Courier {
                        service_id: NonEmptyString::unchecked(q.id.value()),
                        shipping_address: shipping_address.clone(),
                        shipping_fee_net: q.fee_net,
                        shipping_tax_rate: q.tax_rate,
                    }),
                }
            }
        }
    }

    async fn available_payment_options(
        &self,
        invoice_approved: bool,
        card_enabled: bool,
    ) -> Vec<PaymentOption> {
        vec![
            PaymentOption {
                method: PaymentMethod::BankTransferQR,
                available: true,
                unavailable_reason: None,
            },
            PaymentOption {
                method: PaymentMethod::Card,
                available: card_enabled,
                unavailable_reason: (!card_enabled)
                    .then(|| "Online card payment coming soon".to_string()),
            },
            PaymentOption {
                method: PaymentMethod::InvoiceOnAccount,
                available: invoice_approved,
                unavailable_reason: (!invoice_approved).then(|| {
                    "Available only for approved corporate accounts with NetInvoice terms"
                        .to_string()
                }),
            },
        ]
    }

    async fn generate_payment_instructions(
        &self,
        order_number: &OrderNumber,
        method: PaymentMethod,
        grand_total_gross: Money,
        currency: Currency,
        invoice_due_days: Option<i32>,
    ) -> PaymentInstructions {
        match method {
            PaymentMethod::BankTransferQR => {
                let acct =
                    self.repo
                        .bank_account(currency)
                        .await
                        .unwrap_or_else(|| BankAccountConfig {
                            iban: NonEmptyString::unchecked("CZ6508000000192000145399"),
                            bic: Some(NonEmptyString::unchecked("GIBACZPX")),
                            account_holder: NonEmptyString::unchecked("PrintShop s.r.o."),
                        });
                let digits: Vec<char> = order_number
                    .value()
                    .chars()
                    .filter(char::is_ascii_digit)
                    .collect();
                let vs_raw: String = if digits.is_empty() {
                    "0".to_string()
                } else {
                    digits[digits.len().saturating_sub(10)..].iter().collect()
                };
                let vs = NonEmptyString::unchecked(vs_raw);
                let amount = grand_total_gross.rounded();
                let amount_str = decimal::round_half_up(amount.value(), 2).to_string();
                let qr_payload = format!(
                    "SPD*1.0*ACC:{}*AM:{amount_str}*CC:{currency}*X-VS:{}*MSG:Order {}",
                    acct.iban,
                    vs,
                    order_number.value()
                );
                PaymentInstructions::BankTransferQR {
                    iban: acct.iban,
                    bic: acct.bic,
                    account_holder: acct.account_holder,
                    variable_symbol: vs,
                    amount,
                    currency,
                    qr_payload,
                }
            }
            PaymentMethod::Card => PaymentInstructions::CardPending {
                checkout_url: None,
                message: "Redirect to card payment gateway".to_string(),
            },
            PaymentMethod::InvoiceOnAccount => PaymentInstructions::InvoiceScheduled {
                due_days: invoice_due_days.unwrap_or(14),
                invoice_reference: NonEmptyString::unchecked(order_number.value()),
            },
        }
    }

    async fn list_all_pickup_locations(&self) -> Vec<ShopPickupLocation> {
        self.repo.pickup_locations().await
    }

    async fn upsert_pickup_location(&self, loc: ShopPickupLocation) -> ShopPickupLocation {
        self.repo.save_pickup_location(&loc).await;
        loc
    }

    async fn delete_pickup_location(&self, id: &DeliveryOptionId) {
        self.repo.delete_pickup_location(id).await
    }

    async fn list_all_courier_options(&self) -> Vec<CourierServiceOption> {
        self.repo.all_courier_options().await
    }

    async fn upsert_courier_option(&self, opt: CourierServiceOption) -> CourierServiceOption {
        self.repo.save_courier_option(&opt).await;
        opt
    }

    async fn delete_courier_option(&self, id: &DeliveryOptionId, currency: Currency) {
        self.repo.delete_courier_option(id, currency).await
    }

    async fn list_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig> {
        self.repo.all_bank_accounts().await
    }

    async fn upsert_bank_account(
        &self,
        currency: Currency,
        config: BankAccountConfig,
    ) -> BankAccountConfig {
        self.repo.save_bank_account(currency, &config).await;
        config
    }
}

// ── Orders ───────────────────────────────────────────────────────────────────

pub(crate) struct OrderServiceLive {
    pub(crate) repo: Arc<dyn OrderRepository>,
    pub(crate) bus: EventBus,
}

fn staff(by: &EmployeeId, by_name: Option<NonEmptyString>) -> OrderActor {
    OrderActor::Employee {
        employee_id: by.clone(),
        name: by_name,
    }
}

impl OrderServiceLive {
    fn not_found(order_id: &OrderId) -> OrderError {
        OrderError::OrderNotFound {
            order_id: order_id.clone(),
        }
    }

    /// Loads the order, applies `f`, saves the result and announces what changed. Every mutation of a placed order
    /// goes through here, so each status or payment change is published exactly once, whichever entry point caused
    /// it.
    async fn change(
        &self,
        order_id: &OrderId,
        f: impl FnOnce(&Order, Instant) -> Result<Order, OrderError> + Send,
    ) -> Result<OrderView, OrderError> {
        let now = time::now();
        let before = self
            .repo
            .find_by_id(order_id)
            .await
            .ok_or_else(|| Self::not_found(order_id))?;
        let after = f(&before, now)?;
        self.repo.save(&after).await;
        self.publish_changes(&before, &after, now).await;
        Ok(after.to_view())
    }

    async fn transition(
        &self,
        order_id: &OrderId,
        next: OrderStatus,
        actor: OrderActor,
        note: Option<String>,
    ) -> Result<OrderView, OrderError> {
        self.change(order_id, |o, now| o.transition_to(next, actor, note, now))
            .await
    }

    async fn publish_changes(&self, before: &Order, after: &Order, now: Instant) {
        let status_changed = before.status != after.status;
        if status_changed {
            let recorded = after.status_history.last();
            self.bus
                .publish(OrderStatusChanged {
                    order_id: after.id.clone(),
                    order_number: after.order_number.clone(),
                    from: before.status.clone(),
                    to: after.status.clone(),
                    actor: recorded.map_or(OrderActor::System {}, |e| e.actor.clone()),
                    note: recorded.and_then(|e| e.note.clone()),
                    occurred_at: now,
                })
                .await;
        }
        if before.payment.status != after.payment.status {
            self.bus
                .publish(OrderPaymentStatusChanged {
                    order_id: after.id.clone(),
                    order_number: after.order_number.clone(),
                    method: after.payment.method,
                    from: before.payment.status,
                    to: after.payment.status,
                    occurred_at: now,
                })
                .await;
        }
        if status_changed && after.status == (OrderStatus::Confirmed {}) {
            self.bus
                .publish(OrderConfirmed {
                    order_id: after.id.clone(),
                    order_number: after.order_number.clone(),
                    lines: after.lines.clone(),
                    occurred_at: now,
                })
                .await;
        }
    }
}

#[async_trait]
impl OrderService for OrderServiceLive {
    async fn place_order(&self, cmd: PlaceOrderCmd) -> Result<OrderView, OrderError> {
        let now = time::now();
        let key = OrderAccessKey::generate();
        let order = Order::place(cmd, now, key)?;
        self.repo.save(&order).await;
        self.bus
            .publish(OrderPlaced {
                order_id: order.id.clone(),
                order_number: order.order_number.clone(),
                customer_id: order.customer.customer_id.clone(),
                grand_total_gross: order.totals.grand_total_gross,
                currency: order.totals.currency,
                occurred_at: now,
            })
            .await;
        if order.status == (OrderStatus::Confirmed {}) {
            self.bus
                .publish(OrderConfirmed {
                    order_id: order.id.clone(),
                    order_number: order.order_number.clone(),
                    lines: order.lines.clone(),
                    occurred_at: now,
                })
                .await;
        }
        Ok(order.to_view())
    }

    async fn confirm_payment(
        &self,
        order_id: &OrderId,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError> {
        self.change(order_id, |o, now| {
            o.confirm_payment(reference, now, OrderActor::System {})
        })
        .await
    }

    async fn mark_in_production(&self, order_id: &OrderId) -> Result<OrderView, OrderError> {
        self.transition(
            order_id,
            OrderStatus::InProduction {},
            OrderActor::System {},
            None,
        )
        .await
    }

    async fn mark_ready_for_dispatch(&self, order_id: &OrderId) -> Result<OrderView, OrderError> {
        self.transition(
            order_id,
            OrderStatus::ReadyForDispatch {},
            OrderActor::System {},
            None,
        )
        .await
    }

    async fn mark_dispatched(&self, order_id: &OrderId) -> Result<OrderView, OrderError> {
        self.transition(
            order_id,
            OrderStatus::Dispatched {},
            OrderActor::System {},
            None,
        )
        .await
    }

    async fn complete(&self, order_id: &OrderId) -> Result<OrderView, OrderError> {
        self.transition(
            order_id,
            OrderStatus::Completed {},
            OrderActor::System {},
            None,
        )
        .await
    }

    async fn cancel(
        &self,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError> {
        let note = Some(reason.value().to_string());
        self.transition(
            order_id,
            OrderStatus::Cancelled { reason },
            OrderActor::System {},
            note,
        )
        .await
    }

    async fn get_order(&self, order_id: &OrderId) -> Result<OrderView, OrderError> {
        self.repo
            .find_by_id(order_id)
            .await
            .map(|o| o.to_view())
            .ok_or_else(|| Self::not_found(order_id))
    }

    async fn get_order_by_access_key(&self, key: &OrderAccessKey) -> Result<OrderView, OrderError> {
        self.repo
            .find_by_access_key(key)
            .await
            .map(|o| o.to_view())
            .ok_or(OrderError::OrderLinkNotFound {})
    }

    async fn link_guest_order_to_customer(
        &self,
        key: &OrderAccessKey,
        customer_id: &CustomerId,
        actor: OrderActor,
    ) -> Result<OrderView, OrderError> {
        let now = time::now();
        let before = self
            .repo
            .find_by_access_key(key)
            .await
            .ok_or(OrderError::OrderLinkNotFound {})?;
        let after = before.link_to_customer(customer_id.clone(), actor, now)?;
        self.repo.save(&after).await;
        Ok(after.to_view())
    }

    async fn list_orders_by_customer(&self, customer_id: &CustomerId) -> Vec<OrderView> {
        self.list_orders(&OrderFilter {
            customer_id: Some(customer_id.clone()),
            ..OrderFilter::default()
        })
        .await
    }

    async fn list_orders(&self, filter: &OrderFilter) -> Vec<OrderView> {
        self.repo
            .search(filter)
            .await
            .iter()
            .map(Order::to_view)
            .collect()
    }

    async fn accept_order(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        self.change(order_id, |o, now| o.accept(actor, note, now))
            .await
    }

    async fn put_on_hold(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        self.change(order_id, |o, now| o.put_on_hold(reason, actor, now))
            .await
    }

    async fn resume_from_hold(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        self.change(order_id, |o, now| o.resume_from_hold(actor, note, now))
            .await
    }

    async fn advance_stage(
        &self,
        order_id: &OrderId,
        target: OrderStatus,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError> {
        match target {
            OrderStatus::Accepted {} => self.accept_order(order_id, by, by_name, note).await,
            OrderStatus::OnHold { reason } => self.put_on_hold(order_id, by, by_name, reason).await,
            OrderStatus::Cancelled { reason } => {
                self.cancel_by_staff(order_id, by, by_name, reason).await
            }
            other => {
                self.transition(order_id, other, staff(by, by_name), note)
                    .await
            }
        }
    }

    async fn confirm_payment_by_staff(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        self.change(order_id, |o, now| o.confirm_payment(reference, now, actor))
            .await
    }

    async fn mark_payment_status(
        &self,
        order_id: &OrderId,
        status: PaymentStatus,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        self.change(order_id, |o, now| {
            o.set_payment_status(status, reference, now, actor)
        })
        .await
    }

    async fn edit_order_line(
        &self,
        cmd: EditOrderLineCmd,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
    ) -> Result<OrderView, OrderError> {
        let actor = staff(by, by_name);
        let order_id = cmd.order_id.clone();
        self.change(&order_id, |o, now| o.edit_line(&cmd, actor, now))
            .await
    }

    async fn cancel_by_staff(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError> {
        let note = Some(reason.value().to_string());
        self.transition(
            order_id,
            OrderStatus::Cancelled { reason },
            staff(by, by_name),
            note,
        )
        .await
    }

    async fn add_internal_note(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        text: NonEmptyString,
    ) -> Result<OrderView, OrderError> {
        let by = by.clone();
        self.change(order_id, |o, now| Ok(o.add_note(by, by_name, text, now)))
            .await
    }

    async fn attach_artwork(
        &self,
        order_id: &OrderId,
        line_index: i32,
        component_key: ComponentKey,
        artwork_id: ArtworkId,
    ) -> Result<OrderView, OrderError> {
        self.change(order_id, |o, _| {
            o.attach_artwork(line_index, component_key, artwork_id)
        })
        .await
    }

    async fn update_line_production_note(
        &self,
        order_id: &OrderId,
        line_id: &OrderLineId,
        note: Option<String>,
        actor: OrderActor,
    ) -> Result<OrderView, OrderError> {
        self.change(order_id, |o, now| {
            o.update_line_production_note(line_id, note, actor, now)
        })
        .await
    }
}
