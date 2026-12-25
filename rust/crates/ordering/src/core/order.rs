//! The internal order aggregate (Scala `core.Order`): legal lifecycle transitions and totals.

use serde::{Deserialize, Serialize};

use mp_shared::time::Instant;
use mp_shared::{
    Address, ArtworkId, ComponentKey, CustomerId, EmployeeId, Language, Money, NonEmptyString,
    NonEmptyVec, OrderId,
};

use crate::cart::production_note;
use crate::core::totals;
use crate::error::OrderError;
use crate::ids::{OrderAccessKey, OrderLineId, OrderNumber};
use crate::order::{
    DeliverySelection, EditOrderLineCmd, OrderActor, OrderCustomerSnapshot, OrderInternalNote,
    OrderLine, OrderStatus, OrderStatusEvent, OrderTotals, OrderView, PaymentMethod, PaymentRecord,
    PaymentStatus, PlaceOrderCmd,
};
use crate::snapshot::AppliedPromoSnapshot;

/// An order with its full lifecycle state. Internal to the context (Scala `private[ordering]`) except for seeding:
/// it is (de)serializable in the shape of the Scala exporter's derived codec (`rust/crates/demo-data/data/orders.json`)
/// so demo runtimes can pass seed orders to [`memory::services`](crate::memory::services) /
/// [`db::seed_if_empty`](crate::db::seed_if_empty). Read it through [`Order::to_view`].
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Order {
    pub(crate) id: OrderId,
    pub(crate) order_number: OrderNumber,
    pub(crate) customer: OrderCustomerSnapshot,
    pub(crate) billing_address: Address,
    pub(crate) delivery: DeliverySelection,
    pub(crate) payment: PaymentRecord,
    pub(crate) status: OrderStatus,
    pub(crate) lines: NonEmptyVec<OrderLine>,
    pub(crate) totals: OrderTotals,
    pub(crate) customer_note: Option<String>,
    pub(crate) placed_at: Instant,
    pub(crate) applied_promo: Option<AppliedPromoSnapshot>,
    #[serde(default)]
    pub(crate) status_history: Vec<OrderStatusEvent>,
    #[serde(default)]
    pub(crate) internal_notes: Vec<OrderInternalNote>,
    pub(crate) previous_status_before_hold: Option<OrderStatus>,
    pub(crate) access_key: Option<OrderAccessKey>,
}

fn with_event(mut order: Order, ev: OrderStatusEvent) -> Order {
    order.status_history.push(ev);
    order
}

/// `(shipping net, shipping tax)` of a delivery selection.
fn shipping(delivery: &DeliverySelection) -> (Money, Money) {
    match delivery {
        DeliverySelection::ShopPickup { .. } => (Money::ZERO, Money::ZERO),
        DeliverySelection::Courier {
            shipping_fee_net,
            shipping_tax_rate,
            ..
        } => (
            shipping_fee_net.rounded(),
            shipping_tax_rate.tax_on_net(*shipping_fee_net),
        ),
    }
}

impl Order {
    pub fn id(&self) -> &OrderId {
        &self.id
    }

    pub fn to_view(&self) -> OrderView {
        OrderView {
            id: self.id.clone(),
            order_number: self.order_number.clone(),
            customer: self.customer.clone(),
            billing_address: self.billing_address.clone(),
            delivery: self.delivery.clone(),
            payment: self.payment.clone(),
            status: self.status.clone(),
            lines: self.lines.clone(),
            totals: self.totals.clone(),
            customer_note: self.customer_note.clone(),
            placed_at: self.placed_at,
            applied_promo: self.applied_promo.clone(),
            status_history: self.status_history.clone(),
            internal_notes: self.internal_notes.clone(),
            access_key: self.access_key.clone(),
        }
    }

    /// Places an order. `access_key` becomes the order's link secret when it is a guest order (customers' orders
    /// have none).
    pub(crate) fn place(
        cmd: PlaceOrderCmd,
        now: Instant,
        access_key: OrderAccessKey,
    ) -> Result<Order, OrderError> {
        let base_currency = cmd.lines.first().price.currency;
        if let Some(mismatched) = cmd.lines.iter().find(|l| l.price.currency != base_currency) {
            return Err(OrderError::CurrencyMismatch {
                expected: base_currency,
                actual: mismatched.price.currency,
            });
        }
        if cmd.payment_method == PaymentMethod::InvoiceOnAccount && !cmd.invoice_approved {
            return Err(OrderError::InvoiceNotAllowed {
                customer_email: cmd.customer.email.clone(),
            });
        }
        let promo_raw = cmd
            .applied_promo
            .as_ref()
            .map_or(Money::ZERO, |p| p.discount_net);
        let nets: Vec<_> = cmd
            .lines
            .iter()
            .map(|l| (l.line_net_total(), l.price.tax_rate))
            .collect();
        let (lines_net, promo_discount, lines_tax) =
            totals::compute_lines_net_and_tax(&nets, promo_raw);
        let (ship_net, ship_tax) = shipping(&cmd.delivery);
        let discounted_lines_net = (lines_net - promo_discount).rounded();
        let total_tax = (lines_tax + ship_tax).rounded();
        let grand_gross = (discounted_lines_net + ship_net + total_tax).rounded();
        let totals = OrderTotals {
            lines_net_total: lines_net,
            shipping_net: ship_net,
            tax_total: total_tax,
            grand_total_gross: grand_gross,
            currency: base_currency,
            promo_discount_net: promo_discount,
        };

        // Approved InvoiceOnAccount orders skip AwaitingPayment and go straight to Confirmed
        let (initial_status, payment_status) = match cmd.payment_method {
            PaymentMethod::InvoiceOnAccount => {
                (OrderStatus::Confirmed {}, PaymentStatus::Authorized)
            }
            _ => (OrderStatus::AwaitingPayment {}, PaymentStatus::Pending),
        };
        let initial_event = OrderStatusEvent {
            from: None,
            to: initial_status.clone(),
            actor: OrderActor::Customer {
                customer_id: cmd.customer.customer_id.clone(),
                name: cmd.customer.full_name.clone(),
            },
            note: cmd.customer_note.clone(),
            occurred_at: now,
        };
        let is_guest = cmd.customer.customer_id.is_none();
        Ok(Order {
            id: cmd.order_id,
            order_number: cmd.order_number,
            customer: cmd.customer,
            billing_address: cmd.billing_address,
            delivery: cmd.delivery,
            payment: PaymentRecord::new(cmd.payment_method, payment_status),
            status: initial_status,
            lines: cmd.lines,
            totals,
            customer_note: cmd.customer_note,
            placed_at: now,
            applied_promo: cmd.applied_promo,
            status_history: vec![initial_event],
            internal_notes: Vec::new(),
            previous_status_before_hold: None,
            access_key: is_guest.then_some(access_key),
        })
    }

    pub(crate) fn confirm_payment(
        &self,
        reference: Option<String>,
        now: Instant,
        actor: OrderActor,
    ) -> Result<Order, OrderError> {
        let confirmed_payment = |p: &PaymentRecord| PaymentRecord {
            status: PaymentStatus::Confirmed,
            external_reference: reference.clone().or_else(|| p.external_reference.clone()),
            confirmed_at: Some(now),
            ..p.clone()
        };
        match &self.status {
            OrderStatus::Placed {} | OrderStatus::AwaitingPayment {} => {
                let next = OrderStatus::Confirmed {};
                let ev = OrderStatusEvent {
                    from: Some(self.status.clone()),
                    to: next.clone(),
                    actor,
                    note: reference
                        .as_ref()
                        .map(|r| format!("Payment confirmed ({r})")),
                    occurred_at: now,
                };
                let order = Order {
                    payment: confirmed_payment(&self.payment),
                    status: next,
                    ..self.clone()
                };
                Ok(with_event(order, ev))
            }
            // Allow staff to confirm payment even if they already accepted the order or placed it on hold
            OrderStatus::Accepted {}
            | OrderStatus::InProduction {}
            | OrderStatus::ReadyForDispatch {}
            | OrderStatus::OnHold { .. }
                if self.payment.status != PaymentStatus::Confirmed =>
            {
                let ev = OrderStatusEvent {
                    from: Some(self.status.clone()),
                    to: self.status.clone(),
                    actor,
                    note: Some(match &reference {
                        Some(r) => format!("Payment confirmed ({r})"),
                        None => "Payment confirmed".to_string(),
                    }),
                    occurred_at: now,
                };
                let order = Order {
                    payment: confirmed_payment(&self.payment),
                    ..self.clone()
                };
                Ok(with_event(order, ev))
            }
            other => Err(OrderError::InvalidStatusTransition {
                order_id: self.id.clone(),
                from: other.clone(),
                to: OrderStatus::Confirmed {},
            }),
        }
    }

    pub(crate) fn accept(
        &self,
        actor: OrderActor,
        note: Option<String>,
        now: Instant,
    ) -> Result<Order, OrderError> {
        match &self.status {
            OrderStatus::Placed {}
            | OrderStatus::AwaitingPayment {}
            | OrderStatus::Confirmed {} => {
                let ev = OrderStatusEvent {
                    from: Some(self.status.clone()),
                    to: OrderStatus::Accepted {},
                    actor,
                    note,
                    occurred_at: now,
                };
                let order = Order {
                    status: OrderStatus::Accepted {},
                    ..self.clone()
                };
                Ok(with_event(order, ev))
            }
            other => Err(OrderError::InvalidStatusTransition {
                order_id: self.id.clone(),
                from: other.clone(),
                to: OrderStatus::Accepted {},
            }),
        }
    }

    pub(crate) fn put_on_hold(
        &self,
        reason: NonEmptyString,
        actor: OrderActor,
        now: Instant,
    ) -> Result<Order, OrderError> {
        match &self.status {
            OrderStatus::Completed {}
            | OrderStatus::Cancelled { .. }
            | OrderStatus::OnHold { .. } => Err(OrderError::InvalidStatusTransition {
                order_id: self.id.clone(),
                from: self.status.clone(),
                to: OrderStatus::OnHold { reason },
            }),
            current => {
                let next = OrderStatus::OnHold {
                    reason: reason.clone(),
                };
                let ev = OrderStatusEvent {
                    from: Some(current.clone()),
                    to: next.clone(),
                    actor,
                    note: Some(reason.value().to_string()),
                    occurred_at: now,
                };
                let order = Order {
                    status: next,
                    previous_status_before_hold: Some(current.clone()),
                    ..self.clone()
                };
                Ok(with_event(order, ev))
            }
        }
    }

    pub(crate) fn resume_from_hold(
        &self,
        actor: OrderActor,
        note: Option<String>,
        now: Instant,
    ) -> Result<Order, OrderError> {
        match &self.status {
            OrderStatus::OnHold { .. } => {
                let restored = self
                    .previous_status_before_hold
                    .clone()
                    .unwrap_or(OrderStatus::Accepted {});
                let ev = OrderStatusEvent {
                    from: Some(self.status.clone()),
                    to: restored.clone(),
                    actor,
                    note,
                    occurred_at: now,
                };
                let order = Order {
                    status: restored,
                    previous_status_before_hold: None,
                    ..self.clone()
                };
                Ok(with_event(order, ev))
            }
            other => Err(OrderError::OrderNotOnHold {
                order_id: self.id.clone(),
                current_status: other.clone(),
            }),
        }
    }

    pub(crate) fn transition_to(
        &self,
        next: OrderStatus,
        actor: OrderActor,
        note: Option<String>,
        now: Instant,
    ) -> Result<Order, OrderError> {
        use OrderStatus as S;
        let allowed = match (&self.status, &next) {
            (S::Placed {} | S::AwaitingPayment {} | S::Confirmed {}, S::Accepted {}) => true,
            (S::Confirmed {} | S::Accepted {}, S::InProduction {}) => true,
            (S::Accepted {} | S::InProduction {}, S::ReadyForDispatch {}) => true,
            (S::ReadyForDispatch {}, S::Dispatched {}) => true,
            (S::Dispatched {} | S::ReadyForDispatch {}, S::Completed {}) => true,
            (s, S::OnHold { .. }) if !s.is_terminal() && !s.is_on_hold() => true,
            (
                S::Placed {}
                | S::AwaitingPayment {}
                | S::Confirmed {}
                | S::Accepted {}
                | S::OnHold { .. },
                S::Cancelled { .. },
            ) => true,
            _ => false,
        };
        if allowed {
            let ev = OrderStatusEvent {
                from: Some(self.status.clone()),
                to: next.clone(),
                actor,
                note,
                occurred_at: now,
            };
            let prev_hold = next.is_on_hold().then(|| self.status.clone());
            let order = Order {
                status: next,
                previous_status_before_hold: prev_hold,
                ..self.clone()
            };
            Ok(with_event(order, ev))
        } else {
            Err(OrderError::InvalidStatusTransition {
                order_id: self.id.clone(),
                from: self.status.clone(),
                to: next,
            })
        }
    }

    pub(crate) fn set_payment_status(
        &self,
        next_payment_status: PaymentStatus,
        reference: Option<String>,
        now: Instant,
        actor: OrderActor,
    ) -> Result<Order, OrderError> {
        if self.status.is_cancelled() && next_payment_status != PaymentStatus::Refunded {
            return Err(OrderError::OrderAlreadyCancelled {
                order_id: self.id.clone(),
            });
        }
        let next_confirmed_at = if next_payment_status == PaymentStatus::Confirmed {
            self.payment.confirmed_at.or(Some(now))
        } else {
            None
        };
        let next_order_status = if next_payment_status == PaymentStatus::Confirmed
            && self.status == (OrderStatus::AwaitingPayment {})
        {
            OrderStatus::Confirmed {}
        } else {
            self.status.clone()
        };
        let label = match next_payment_status {
            PaymentStatus::Confirmed => "Payment marked as Paid",
            PaymentStatus::Pending => "Payment marked as Unpaid (Pending)",
            PaymentStatus::Authorized => "Payment marked as Authorized",
            PaymentStatus::Failed => "Payment marked as Failed",
            PaymentStatus::Refunded => "Payment marked as Refunded",
        };
        let reference = reference.filter(|r| !r.trim().is_empty());
        let note_text = match &reference {
            Some(r) => format!("{label} ({r})"),
            None => label.to_string(),
        };
        let ev = OrderStatusEvent {
            from: Some(self.status.clone()),
            to: next_order_status.clone(),
            actor,
            note: Some(note_text),
            occurred_at: now,
        };
        let order = Order {
            payment: PaymentRecord {
                status: next_payment_status,
                external_reference: reference.or_else(|| self.payment.external_reference.clone()),
                confirmed_at: next_confirmed_at,
                ..self.payment.clone()
            },
            status: next_order_status,
            ..self.clone()
        };
        Ok(with_event(order, ev))
    }

    pub(crate) fn edit_line(
        &self,
        cmd: &EditOrderLineCmd,
        actor: OrderActor,
        now: Instant,
    ) -> Result<Order, OrderError> {
        if matches!(
            self.status,
            OrderStatus::Dispatched {} | OrderStatus::Completed {} | OrderStatus::Cancelled { .. }
        ) {
            return Err(OrderError::OrderNotEditable {
                order_id: self.id.clone(),
                status: self.status.clone(),
            });
        }
        let Some(target) = self.lines.iter().find(|l| l.line_id == cmd.line_id) else {
            return Err(OrderError::OrderLineNotFound {
                order_id: self.id.clone(),
                line_id: cmd.line_id.clone(),
            });
        };
        let next_qty = cmd.run_quantity.unwrap_or(target.run_quantity);
        let next_copies = cmd.copies.unwrap_or(target.copies);
        let next_speed = cmd.speed.unwrap_or(target.speed);
        let next_note = match &cmd.spec_note {
            Some(note) => note
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string),
            None => target.spec_note.clone(),
        };

        // Scale per-copy net price proportionally if runQuantity changed (keeps subtotal accurate in-memory)
        let next_price = if next_qty != target.run_quantity && target.run_quantity.value() > 0 {
            let factor = mp_shared::decimal::div(
                next_qty.value().into(),
                target.run_quantity.value().into(),
            );
            let new_net = (target.price.net_amount * factor).rounded();
            let new_tax = target.price.tax_rate.tax_on_net(new_net);
            let new_gross = (new_net + new_tax).rounded();
            crate::snapshot::LinePriceSnapshot {
                net_amount: new_net,
                tax_amount: new_tax,
                gross_amount: new_gross,
                ..target.price.clone()
            }
        } else {
            target.price.clone()
        };

        let updated_line = OrderLine {
            run_quantity: next_qty,
            copies: next_copies,
            speed: next_speed,
            price: next_price,
            spec_note: next_note.clone(),
            ..target.clone()
        };
        let updated_lines = self.lines.clone().map(|l| {
            if l.line_id == cmd.line_id {
                updated_line.clone()
            } else {
                l
            }
        });
        let promo_raw = self
            .applied_promo
            .as_ref()
            .map_or(Money::ZERO, |p| p.discount_net);
        let nets: Vec<_> = updated_lines
            .iter()
            .map(|l| (l.line_net_total(), l.price.tax_rate))
            .collect();
        let (lines_net, promo_discount, lines_tax) =
            totals::compute_lines_net_and_tax(&nets, promo_raw);
        let (ship_net, ship_tax) = shipping(&self.delivery);
        let discounted_lines_net = (lines_net - promo_discount).rounded();
        let total_tax = (lines_tax + ship_tax).rounded();
        let grand_gross = (discounted_lines_net + ship_net + total_tax).rounded();
        let new_totals = OrderTotals {
            lines_net_total: lines_net,
            shipping_net: ship_net,
            tax_total: total_tax,
            grand_total_gross: grand_gross,
            promo_discount_net: promo_discount,
            ..self.totals.clone()
        };
        let mut changes = Vec::new();
        if next_qty != target.run_quantity {
            changes.push(format!(
                "qty {}→{}",
                target.run_quantity.value(),
                next_qty.value()
            ));
        }
        if next_copies != target.copies {
            changes.push(format!(
                "copies {}→{}",
                target.copies.value(),
                next_copies.value()
            ));
        }
        if next_speed != target.speed {
            changes.push(format!("speed {:?}→{:?}", target.speed, next_speed));
        }
        if next_note != target.spec_note {
            changes.push("specification note updated".to_string());
        }
        let summary = format!(
            "Edited line {}: {}",
            target.product.category_name.get(Language::En),
            if changes.is_empty() {
                "no changes".to_string()
            } else {
                changes.join(", ")
            }
        );
        let ev = OrderStatusEvent {
            from: Some(self.status.clone()),
            to: self.status.clone(),
            actor,
            note: Some(summary),
            occurred_at: now,
        };
        let order = Order {
            lines: updated_lines,
            totals: new_totals,
            ..self.clone()
        };
        Ok(with_event(order, ev))
    }

    pub(crate) fn add_note(
        &self,
        author_id: EmployeeId,
        author_name: Option<NonEmptyString>,
        text: NonEmptyString,
        now: Instant,
    ) -> Order {
        let mut order = self.clone();
        order.internal_notes.push(OrderInternalNote {
            author_id,
            author_name,
            text,
            created_at: now,
        });
        order
    }

    pub(crate) fn update_line_production_note(
        &self,
        line_id: &OrderLineId,
        note: Option<String>,
        actor: OrderActor,
        now: Instant,
    ) -> Result<Order, OrderError> {
        if !self.status.allows_customer_artwork_upload() {
            return Err(OrderError::ProductionNoteLocked {
                order_id: self.id.clone(),
                status: self.status.clone(),
            });
        }
        let Some(target) = self.lines.iter().find(|l| &l.line_id == line_id) else {
            return Err(OrderError::OrderLineNotFound {
                order_id: self.id.clone(),
                line_id: line_id.clone(),
            });
        };
        let normalized = production_note::normalize(note.as_deref());
        if normalized == target.production_note {
            return Ok(self.clone());
        }
        let summary = format!(
            "Production instructions {} for line {}",
            if normalized.is_none() {
                "removed"
            } else {
                "updated"
            },
            target.product.category_name.get(Language::En)
        );
        let updated_lines = self.lines.clone().map(|l| {
            if &l.line_id == line_id {
                OrderLine {
                    production_note: normalized.clone(),
                    ..l
                }
            } else {
                l
            }
        });
        let ev = OrderStatusEvent {
            from: Some(self.status.clone()),
            to: self.status.clone(),
            actor,
            note: Some(summary),
            occurred_at: now,
        };
        let order = Order {
            lines: updated_lines,
            ..self.clone()
        };
        Ok(with_event(order, ev))
    }

    pub(crate) fn attach_artwork(
        &self,
        line_index: i32,
        component_key: ComponentKey,
        artwork_id: ArtworkId,
    ) -> Result<Order, OrderError> {
        if line_index < 0 || line_index as usize >= self.lines.len() {
            return Err(OrderError::OrderLineNotFound {
                order_id: self.id.clone(),
                line_id: OrderLineId::unchecked(format!("index-{line_index}")),
            });
        }
        let mut order = self.clone();
        let mut lines = order.lines.into_vec();
        lines[line_index as usize]
            .artwork_ids
            .insert(component_key, artwork_id);
        order.lines = NonEmptyVec::from_vec(lines).expect("non-empty lines");
        Ok(order)
    }

    /// Links a guest order to an existing customer account, revoking its bearer access key and recording an audit
    /// event. The frozen checkout contact/billing snapshot is preserved; only `customer_id` is attached.
    pub(crate) fn link_to_customer(
        &self,
        customer_id: CustomerId,
        actor: OrderActor,
        now: Instant,
    ) -> Result<Order, OrderError> {
        if self.customer.customer_id.is_some() {
            return Err(OrderError::OrderAlreadyLinked {
                order_id: self.id.clone(),
            });
        }
        let ev = OrderStatusEvent {
            from: Some(self.status.clone()),
            to: self.status.clone(),
            actor,
            note: Some("Order linked to customer account".to_string()),
            occurred_at: now,
        };
        let order = Order {
            customer: OrderCustomerSnapshot {
                customer_id: Some(customer_id),
                ..self.customer.clone()
            },
            access_key: None,
            ..self.clone()
        };
        Ok(with_event(order, ev))
    }
}
