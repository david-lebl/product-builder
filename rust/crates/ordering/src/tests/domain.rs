//! Port of `modules/ordering/01-c-core/src/test/scala/mpbuilder/ordering/OrderingDomainSpec.scala`.

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;

use mp_shared::time::Instant;
use mp_shared::*;

use crate::core::cart::Cart;
use crate::core::live;
use crate::core::order::Order;
use crate::core::repos::DeliveryCatalogRepository;
use crate::memory;
use crate::*;

fn now() -> Instant {
    "2026-03-10T10:00:00Z".parse().unwrap()
}

fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}

fn address() -> Address {
    Address {
        street: nes("Karlova 12"),
        city: nes("Praha"),
        postal_code: nes("11000"),
        country_code: nes("CZ"),
    }
}

fn customer_snap() -> OrderCustomerSnapshot {
    OrderCustomerSnapshot {
        company_name: Some(nes("Agency s.r.o.")),
        ..OrderCustomerSnapshot::new(
            Some(CustomerId::unchecked("cust-1")),
            CustomerSegment::Business,
            nes("Petra Svobodová"),
            EmailAddress::unchecked("petra@agency.cz"),
        )
    }
}

fn money(s: &str) -> Money {
    Money::lit(s)
}

pub(crate) fn sample_line(id: &str, currency: Currency, net: Money) -> OrderLine {
    let tax = TaxRate::CZ_STANDARD.tax_on_net(net);
    let gross = (net + tax).rounded();
    OrderLine {
        line_id: OrderLineId::unchecked(id),
        product: ProductSnapshot {
            category_id: CategoryId::unchecked("business-cards"),
            category_name: LocalizedString::en("Business Cards"),
            catalog_version: Version::unchecked("2026.1"),
            components: NonEmptyVec::of(ComponentSnapshot {
                key: ComponentKey::main(),
                material_id: MaterialId::unchecked("art-350"),
                material_name: LocalizedString::en("Art 350g"),
                printing_method_id: Some(PrintingMethodId::unchecked("digital")),
                ink: Some(InkSnapshot::cmyk4_4()),
                finishes: vec![FinishSnapshot {
                    finish_id: FinishId::unchecked("matte-lam"),
                    name: LocalizedString::en("Matte Lamination"),
                    finish_type: "Lamination".to_string(),
                    side: Some(finish_snapshot::Side::Both),
                    params: None,
                }],
                flat_size: Dimension2D::unchecked_mm(90, 50),
                finished_size: Dimension2D::unchecked_mm(90, 50),
                sheets_used: 25,
            }),
            specs: ProductSpecSnapshot {
                dimensions: product_spec_snapshot::Dimensions::Flat2D {
                    size: Dimension2D::unchecked_mm(90, 50),
                },
                orientation: Some(product_spec_snapshot::Orientation::Landscape),
                bleed: NonNegativeMm::unchecked_int(3),
                binding: None,
                delivery_format: product_spec_snapshot::DeliveryFormat::CutSingles {},
            },
            summary_notes: None,
        },
        run_quantity: Quantity::unchecked(500),
        version_count: VersionCount::unchecked(5),
        speed: ManufacturingSpeed::Standard,
        price: LinePriceSnapshot {
            quote_id: QuoteId::unchecked(format!("q-{id}")),
            pricelist_id: PricelistId::unchecked("czk-2026"),
            pricelist_version: Version::unchecked("2026.1"),
            currency,
            net_amount: net,
            tax_rate: TaxRate::CZ_STANDARD,
            tax_amount: tax,
            gross_amount: gross,
        },
        artwork_ids: BTreeMap::from([(ComponentKey::main(), ArtworkId::unchecked("art-1"))]),
        copies: Quantity::ONE,
        weight_grams: None,
        spec_note: None,
        production_note: None,
    }
}

fn cart_line_of(l: &OrderLine) -> CartLine {
    CartLine::new(
        l.line_id.clone(),
        l.product.clone(),
        l.run_quantity,
        l.version_count,
        l.speed,
        l.price.clone(),
    )
}

/// The spec's fixed delivery catalog.
struct StubDelivery;

#[async_trait]
impl DeliveryCatalogRepository for StubDelivery {
    async fn pickup_locations(&self) -> Vec<ShopPickupLocation> {
        vec![ShopPickupLocation {
            id: DeliveryOptionId::unchecked("shop-prague"),
            name: LocalizedString::new("Prague HQ", "Praha HQ"),
            address: LocalizedString::new("Wenceslas Sq 1", "Václavské nám. 1"),
            opening_hours: None,
            is_active: true,
        }]
    }

    async fn courier_options(&self, currency: Currency) -> Vec<CourierServiceOption> {
        if currency == Currency::CZK {
            vec![CourierServiceOption {
                id: DeliveryOptionId::unchecked("courier-standard"),
                name: LocalizedString::new("Standard Courier", "Standardní kurýr"),
                estimated_delivery: LocalizedString::new("2-3 days", "2-3 dny"),
                fee_net: money("100.00"),
                currency: Currency::CZK,
                tax_rate: TaxRate::CZ_STANDARD,
                free_shipping_threshold_net: Some(money("5000.00")),
                max_weight_grams: Some(Decimal::from(20000)),
                is_active: true,
            }]
        } else {
            Vec::new()
        }
    }

    async fn bank_account(&self, _currency: Currency) -> Option<BankAccountConfig> {
        Some(BankAccountConfig {
            iban: nes("CZ6508000000192000145399"),
            bic: None,
            account_holder: nes("PrintShop s.r.o."),
        })
    }
}

fn services() -> (OrderingServices, EventBus) {
    let bus = EventBus::new();
    let s = live::services(
        Arc::new(memory::cart_repository()),
        Arc::new(StubDelivery),
        Arc::new(memory::order_repository(Vec::new())),
        bus.clone(),
    );
    (s, bus)
}

fn place_cmd(
    order_id: &str,
    number: &str,
    line: OrderLine,
    method: PaymentMethod,
) -> PlaceOrderCmd {
    PlaceOrderCmd {
        order_id: OrderId::unchecked(order_id),
        order_number: OrderNumber::unchecked(number),
        customer: customer_snap(),
        billing_address: address(),
        delivery: DeliverySelection::ShopPickup {
            location_id: nes("prague-hq"),
        },
        payment_method: method,
        invoice_approved: false,
        lines: NonEmptyVec::of(line),
        customer_note: None,
        applied_promo: None,
    }
}

#[test]
fn product_snapshot_derives_artwork_page_counts_from_the_ordered_binding_and_print_sides() {
    use product_spec_snapshot::{Binding, BindingMethod};
    let product = sample_line("l-pages", Currency::CZK, Money::from(100)).product;
    let mut one_sided = product.clone();
    one_sided.components = one_sided.components.map(|c| ComponentSnapshot {
        ink: Some(InkSnapshot::cmyk4_0()),
        ..c
    });
    let head = product.components.first().clone();
    let mut booklet = product.clone();
    booklet.components = NonEmptyVec::with_tail(
        ComponentSnapshot {
            key: ComponentKey::cover(),
            ..head.clone()
        },
        [ComponentSnapshot {
            key: ComponentKey::body(),
            ..head
        }],
    );
    booklet.specs.bleed = NonNegativeMm::unchecked_int(5);
    booklet.specs.binding = Some(Binding {
        method: BindingMethod::SaddleStitch,
        total_pages: 16,
        self_cover: false,
    });
    let mut self_cover = booklet.clone();
    self_cover.specs.binding = Some(Binding {
        method: BindingMethod::SaddleStitch,
        total_pages: 16,
        self_cover: true,
    });
    // Unbound product: one page per printed side
    assert_eq!(product.expected_artwork_pages(&ComponentKey::main()), 2);
    assert_eq!(one_sided.expected_artwork_pages(&ComponentKey::main()), 1);
    assert_eq!(booklet.expected_artwork_pages(&ComponentKey::body()), 12);
    assert_eq!(booklet.expected_artwork_pages(&ComponentKey::cover()), 2);
    assert_eq!(self_cover.expected_artwork_pages(&ComponentKey::body()), 16);
    assert_eq!(booklet.bleed(), NonNegativeMm::unchecked_int(5));
}

#[test]
fn cart_enforces_currency_consistency_scales_copies_and_applies_cart_level_promo_with_vat() {
    let czk_line = sample_line("l1", Currency::CZK, Money::from(1000));
    let eur_line = sample_line("l2", Currency::EUR, Money::from(40));
    let cart_line_czk = CartLine {
        weight_grams: Some(Decimal::from(500)),
        ..cart_line_of(&czk_line)
    };
    let cart_line_eur = cart_line_of(&eur_line);

    let added1 = Cart::start(
        Shopper::guest(GuestId::unchecked("guest-1")),
        cart_line_czk.clone(),
    );
    let added2 = added1.add_line(cart_line_eur);
    let doubled = added1.update_line(&cart_line_czk.line_id, |l| CartLine {
        copies: Quantity::unchecked(2),
        ..l
    });
    let removed = added1.remove_line(&cart_line_czk.line_id);
    let promo = AppliedPromoSnapshot {
        code_id: DiscountCodeId::unchecked("save10"),
        code: nes("SAVE10"),
        discount_net: money("200.00"),
        free_delivery: false,
    };
    let with_pr = doubled.map(|c| c.with_promo(promo).to_view()).unwrap();

    // 2 copies × 1000 net = 2000 net; -200 promo = 1800 net; 21% VAT = 378.00; gross = 2178.00; weight = 1000g
    assert_eq!(added1.currency(), Currency::CZK);
    assert_eq!(added1.to_view().net_total, money("1000.00"));
    assert_eq!(removed, Ok(None));
    assert_eq!(
        added2,
        Err(OrderError::CurrencyMismatch {
            expected: Currency::CZK,
            actual: Currency::EUR
        })
    );
    assert_eq!(with_pr.lines_net_total, money("2000.00"));
    assert_eq!(with_pr.promo_discount_net, money("200.00"));
    assert_eq!(with_pr.net_total, money("1800.00"));
    assert_eq!(with_pr.tax_total, money("378.00"));
    assert_eq!(with_pr.gross_total, money("2178.00"));
    assert_eq!(with_pr.total_weight_grams, Some(Decimal::from(1000)));
}

#[tokio::test]
async fn an_artwork_backs_at_most_one_cart_line() {
    let art = ArtworkId::unchecked("art-1");
    let owner = Shopper::guest(GuestId::unchecked("guest-art"));
    let with_art = |id: &str| CartLine {
        artwork_ids: BTreeMap::from([(ComponentKey::main(), art.clone())]),
        ..cart_line_of(&sample_line(id, Currency::CZK, Money::from(100)))
    };
    let (s, _) = services();
    let first = s.carts.add_line(&owner, with_art("a1")).await.unwrap();
    let second = s.carts.add_line(&owner, with_art("a2")).await;
    assert_eq!(first.lines.len(), 1);
    assert_eq!(
        second,
        Err(OrderError::ArtworkAlreadyInCart { artwork_id: art })
    );
}

#[tokio::test]
async fn replace_line_swaps_a_lines_product_in_place_and_keeps_the_carts_invariants() {
    let owner = Shopper::guest(GuestId::unchecked("guest-edit"));
    let cart_line = |id: &str, currency: Currency, net: Money, art: Option<&str>| CartLine {
        artwork_ids: art
            .map(|a| BTreeMap::from([(ComponentKey::main(), ArtworkId::unchecked(a))]))
            .unwrap_or_default(),
        ..cart_line_of(&sample_line(id, currency, net))
    };
    let czk = Currency::CZK;
    let hundred = Money::from(100);
    let (s, _) = services();
    s.carts
        .add_line(&owner, cart_line("e1", czk, hundred, None))
        .await
        .unwrap();
    s.carts
        .add_line(&owner, cart_line("e2", czk, hundred, Some("art-e2")))
        .await
        .unwrap();
    s.carts
        .add_line(&owner, cart_line("e3", czk, hundred, None))
        .await
        .unwrap();
    s.carts
        .update_line_copies(
            &owner,
            &OrderLineId::unchecked("e1"),
            Quantity::unchecked(3),
        )
        .await
        .unwrap();
    let replaced = s
        .carts
        .replace_line(
            &owner,
            CartLine {
                copies: Quantity::unchecked(3),
                ..cart_line("e1", czk, Money::from(250), None)
            },
        )
        .await
        .unwrap();
    let missing = s
        .carts
        .replace_line(&owner, cart_line("nope", czk, hundred, None))
        .await;
    let clash = s
        .carts
        .replace_line(&owner, cart_line("e1", czk, hundred, Some("art-e2")))
        .await;
    let currency = s
        .carts
        .replace_line(&owner, cart_line("e1", Currency::EUR, hundred, None))
        .await;

    let ids: Vec<&str> = replaced.lines.iter().map(|l| l.line_id.value()).collect();
    assert_eq!(ids, vec!["e1", "e2", "e3"]);
    assert_eq!(replaced.lines[0].price.net_amount, Money::from(250));
    assert_eq!(replaced.lines[0].copies, Quantity::unchecked(3));
    assert_eq!(
        missing,
        Err(OrderError::CartLineNotFound {
            line_id: OrderLineId::unchecked("nope")
        })
    );
    assert_eq!(
        clash,
        Err(OrderError::ArtworkAlreadyInCart {
            artwork_id: ArtworkId::unchecked("art-e2")
        })
    );
    assert_eq!(
        currency,
        Err(OrderError::CurrencyMismatch {
            expected: Currency::CZK,
            actual: Currency::EUR
        })
    );
}

#[tokio::test]
async fn transfer_cart_moves_a_guest_cart_or_merges_it_and_reports_lines_in_another_currency() {
    let cart_line =
        |id: &str, currency: Currency| cart_line_of(&sample_line(id, currency, Money::from(100)));
    let guest_a = Shopper::guest(GuestId::unchecked("guest-a"));
    let guest_b = Shopper::guest(GuestId::unchecked("guest-b"));
    let customer = Shopper::customer(CustomerId::unchecked("cust-1"));
    let (s, _) = services();
    let carts = &s.carts;
    let none = carts.get_cart(&guest_a).await;
    carts
        .add_line(&guest_a, cart_line("g1", Currency::CZK))
        .await
        .unwrap();
    carts.transfer_cart(&guest_a, &customer).await;
    let moved = carts.get_cart(&customer).await;
    let gone_a = carts.get_cart(&guest_a).await;
    carts
        .add_line(&guest_b, cart_line("g2", Currency::CZK))
        .await
        .unwrap();
    carts
        .add_line(&guest_b, cart_line("g3", Currency::CZK))
        .await
        .unwrap();
    let no_drops = carts.transfer_cart(&guest_b, &customer).await;
    let merged = carts.get_cart(&customer).await;
    carts
        .add_line(&guest_a, cart_line("e1", Currency::EUR))
        .await
        .unwrap();
    let dropped = carts.transfer_cart(&guest_a, &customer).await;
    let after_eur = carts.get_cart(&customer).await;
    let no_source = carts.transfer_cart(&guest_a, &customer).await;

    let ids = |c: &Option<CartView>| -> Option<Vec<String>> {
        c.as_ref().map(|c| {
            c.lines
                .iter()
                .map(|l| l.line_id.value().to_string())
                .collect()
        })
    };
    assert!(none.is_none());
    assert_eq!(moved.as_ref().map(|c| &c.owner), Some(&customer));
    assert_eq!(ids(&moved), Some(vec!["g1".to_string()]));
    assert!(gone_a.is_none());
    assert!(no_drops.is_empty());
    assert_eq!(
        ids(&merged),
        Some(vec!["g1".to_string(), "g2".to_string(), "g3".to_string()])
    );
    let dropped_ids: Vec<&str> = dropped.iter().map(|l| l.line_id.value()).collect();
    assert_eq!(dropped_ids, vec!["e1"]);
    assert_eq!(after_eur, merged);
    assert!(no_source.is_empty());
}

#[test]
fn order_place_rejects_unapproved_invoice_computes_shipping_vat_and_auto_confirms_approved_invoice()
{
    let line = sample_line("l1", Currency::CZK, Money::from(1000));
    let courier = DeliverySelection::Courier {
        service_id: nes("ppl-standard"),
        shipping_address: address(),
        shipping_fee_net: Money::from(100),
        shipping_tax_rate: TaxRate::CZ_STANDARD,
    };
    let unapproved = PlaceOrderCmd {
        delivery: courier,
        ..place_cmd(
            "ord-unapp",
            "ORD-2026-0001",
            line,
            PaymentMethod::InvoiceOnAccount,
        )
    };
    let approved = PlaceOrderCmd {
        order_id: OrderId::unchecked("ord-app"),
        invoice_approved: true,
        ..unapproved.clone()
    };
    let key = OrderAccessKey::unchecked("test-access-key-0001");
    let rejected = Order::place(unapproved, now(), key.clone());
    let accepted = Order::place(approved, now(), key).unwrap();

    // Lines net=1000 (tax 210), Shipping net=100 (tax 21) -> total tax=231, grand gross=1331
    assert_eq!(
        rejected,
        Err(OrderError::InvoiceNotAllowed {
            customer_email: customer_snap().email
        })
    );
    assert_eq!(accepted.status, OrderStatus::Confirmed {});
    assert_eq!(accepted.payment.status, PaymentStatus::Authorized);
    assert_eq!(accepted.totals.tax_total, money("231.00"));
    assert_eq!(accepted.totals.grand_total_gross, money("1331.00"));
}

#[tokio::test]
async fn order_service_enforces_strict_state_machine_transitions_emits_events_and_lists_by_customer()
 {
    let line = sample_line("l1", Currency::CZK, Money::from(2000));
    let cmd = place_cmd("ord-card", "ORD-2026-0002", line, PaymentMethod::Card);
    let (s, bus) = services();
    let svc = &s.orders;
    let queue = bus.subscribe();
    let placed = svc.place_order(cmd).await.unwrap();
    let history = svc
        .list_orders_by_customer(customer_snap().customer_id.as_ref().unwrap())
        .await;
    let illegal1 = svc.mark_in_production(&placed.id).await; // cannot start production before payment!
    let confirmed = svc
        .confirm_payment(&placed.id, Some("STRIPE-999".into()))
        .await
        .unwrap();
    let in_prod = svc.mark_in_production(&placed.id).await.unwrap();
    let cant_cancel = svc.cancel(&placed.id, nes("Changed mind")).await; // cannot cancel once InProduction!
    let ready = svc.mark_ready_for_dispatch(&placed.id).await.unwrap();
    let shipped = svc.mark_dispatched(&placed.id).await.unwrap();
    let done = svc.complete(&placed.id).await.unwrap();
    let events = queue.drain();

    assert_eq!(placed.status, OrderStatus::AwaitingPayment {});
    assert_eq!(
        history.iter().map(|o| o.id.clone()).collect::<Vec<_>>(),
        vec![placed.id.clone()]
    );
    assert!(illegal1.is_err());
    assert_eq!(confirmed.status, OrderStatus::Confirmed {});
    assert_eq!(in_prod.status, OrderStatus::InProduction {});
    assert!(cant_cancel.is_err());
    assert_eq!(ready.status, OrderStatus::ReadyForDispatch {});
    assert_eq!(shipped.status, OrderStatus::Dispatched {});
    assert_eq!(done.status, OrderStatus::Completed {});
    assert!(events[0].is::<OrderPlaced>());
    // Payment confirmation: payment change, status change, then the production hand-off.
    let payments: Vec<_> = events
        .iter()
        .filter_map(|e| e.downcast_ref::<OrderPaymentStatusChanged>())
        .map(|e| (e.from, e.to))
        .collect();
    assert_eq!(
        payments,
        vec![(PaymentStatus::Pending, PaymentStatus::Confirmed)]
    );
    let confirmations: Vec<_> = events
        .iter()
        .filter_map(|e| e.downcast_ref::<OrderConfirmed>())
        .map(|e| e.order_id.clone())
        .collect();
    assert_eq!(confirmations, vec![placed.id.clone()]);
    // Every transition is announced once, `System` ones included; refused ones are not.
    let changes: Vec<_> = events
        .iter()
        .filter_map(|e| e.downcast_ref::<OrderStatusChanged>())
        .map(|e| (e.from.clone(), e.to.clone(), e.actor.clone()))
        .collect();
    let sys = OrderActor::System {};
    assert_eq!(
        changes,
        vec![
            (
                OrderStatus::AwaitingPayment {},
                OrderStatus::Confirmed {},
                sys.clone()
            ),
            (
                OrderStatus::Confirmed {},
                OrderStatus::InProduction {},
                sys.clone()
            ),
            (
                OrderStatus::InProduction {},
                OrderStatus::ReadyForDispatch {},
                sys.clone()
            ),
            (
                OrderStatus::ReadyForDispatch {},
                OrderStatus::Dispatched {},
                sys.clone()
            ),
            (OrderStatus::Dispatched {}, OrderStatus::Completed {}, sys),
        ]
    );
}

fn guest_cmd(order_id: &str, number: &str, line: OrderLine) -> PlaceOrderCmd {
    PlaceOrderCmd {
        customer: OrderCustomerSnapshot {
            customer_id: None,
            segment: CustomerSegment::Individual,
            company_name: None,
            ..customer_snap()
        },
        ..place_cmd(order_id, number, line, PaymentMethod::BankTransferQR)
    }
}

#[tokio::test]
async fn guest_orders_get_a_link_key_that_opens_them_customers_orders_get_none() {
    let line = sample_line("l1", Currency::CZK, Money::from(500));
    let guest_cmd = guest_cmd("ord-guest", "ORD-2026-0010", line);
    let customer_cmd = PlaceOrderCmd {
        order_id: OrderId::unchecked("ord-cust"),
        order_number: OrderNumber::unchecked("ORD-2026-0011"),
        customer: customer_snap(),
        ..guest_cmd.clone()
    };
    let (s, _) = services();
    let guest = s.orders.place_order(guest_cmd.clone()).await.unwrap();
    let customer = s.orders.place_order(customer_cmd).await.unwrap();
    let key = guest.access_key.clone().unwrap();
    let opened = s.orders.get_order_by_access_key(&key).await.unwrap();
    let unknown = s
        .orders
        .get_order_by_access_key(&OrderAccessKey::unchecked("no-such-order-link-key"))
        .await;
    let other = s
        .orders
        .place_order(PlaceOrderCmd {
            order_id: OrderId::unchecked("ord-guest-2"),
            ..guest_cmd
        })
        .await
        .unwrap();

    assert_eq!(opened.id, guest.id);
    assert!(customer.access_key.is_none());
    assert_eq!(unknown, Err(OrderError::OrderLinkNotFound {}));
    // Keys are random and URL-safe: every guest order has its own.
    assert!(other.access_key.as_ref().is_some_and(|k| k != &key));
    assert!(OrderAccessKey::new(key.value()).is_ok());
    assert!(OrderAccessKey::new("too-short").is_err());
    assert!(OrderAccessKey::new("has spaces in it okay?").is_err());
}

#[tokio::test]
async fn link_guest_order_to_customer_attaches_a_guest_order_and_revokes_its_access_key() {
    let line = sample_line("l-link", Currency::CZK, Money::from(500));
    let cmd = guest_cmd("ord-guest-link", "ORD-2026-0012", line);
    let target = CustomerId::unchecked("cust-target-1");
    let actor = OrderActor::customer(Some(target.clone()), nes("Target Customer"));
    let (s, _) = services();
    let guest = s.orders.place_order(cmd).await.unwrap();
    let key = guest.access_key.clone().unwrap();
    let linked = s
        .orders
        .link_guest_order_to_customer(&key, &target, actor.clone())
        .await
        .unwrap();
    let by_cust = s.orders.list_orders_by_customer(&target).await;
    let revoked = s.orders.get_order_by_access_key(&key).await;
    let again = s
        .orders
        .link_guest_order_to_customer(&key, &target, actor.clone())
        .await;

    assert_eq!(linked.id, guest.id);
    assert_eq!(linked.customer.customer_id, Some(target));
    // Frozen checkout contact details are preserved.
    assert_eq!(linked.customer.email, guest.customer.email);
    assert_eq!(linked.customer.full_name, guest.customer.full_name);
    assert!(linked.access_key.is_none());
    let last = linked.status_history.last().unwrap();
    assert_eq!(last.actor, actor);
    assert!(last.note.as_deref().is_some_and(|n| n.contains("linked")));
    assert_eq!(
        by_cust.iter().map(|o| o.id.clone()).collect::<Vec<_>>(),
        vec![guest.id]
    );
    assert_eq!(revoked, Err(OrderError::OrderLinkNotFound {}));
    assert_eq!(again, Err(OrderError::OrderLinkNotFound {}));
}

#[tokio::test]
async fn checkout_options_compute_courier_fees_honor_freeship_threshold_weight_caps_and_build_spd_qr()
 {
    let (s, _) = services();
    let opts = &s.checkout_options;
    let courier = DeliveryOptionId::unchecked("courier-standard");
    let w500 = Some(Decimal::from(500));
    let std_quotes = opts
        .available_delivery_options(Currency::CZK, money("1000"), w500, false)
        .await;
    let free_by_promo = opts
        .available_delivery_options(Currency::CZK, money("1000"), w500, true)
        .await;
    let free_by_thresh = opts
        .available_delivery_options(Currency::CZK, money("6000"), w500, false)
        .await;
    let overweight = opts
        .resolve_delivery(
            &DeliveryOptionChoice::Courier {
                service_id: courier.clone(),
                shipping_address: address(),
            },
            Currency::CZK,
            money("1000"),
            Some(Decimal::from(25000)),
            false,
        )
        .await;
    let guest_pay = opts.available_payment_options(false, false).await;
    let corp_pay = opts.available_payment_options(true, false).await;
    let qr = opts
        .generate_payment_instructions(
            &OrderNumber::unchecked("ORD-2026-0042"),
            PaymentMethod::BankTransferQR,
            money("1331.00"),
            Currency::CZK,
            None,
        )
        .await;

    let find = |qs: &[DeliveryOptionQuote]| qs.iter().find(|q| q.id == courier).cloned().unwrap();
    assert_eq!(find(&std_quotes).fee_net, money("100.00"));
    let p = find(&free_by_promo);
    assert!(p.fee_net == Money::ZERO && p.free_shipping_applied);
    let t = find(&free_by_thresh);
    assert!(t.fee_net == Money::ZERO && t.free_shipping_applied);
    assert_eq!(
        overweight,
        Err(OrderError::DeliveryOptionUnavailable {
            option_id: courier.clone(),
            reason: "Shipment weight (25000 g) exceeds courier limit (20000 g)".to_string()
        })
    );
    let invoice = |ps: &[PaymentOption]| {
        ps.iter()
            .find(|p| p.method == PaymentMethod::InvoiceOnAccount)
            .unwrap()
            .available
    };
    assert!(!invoice(&guest_pay));
    assert!(invoice(&corp_pay));
    match qr {
        PaymentInstructions::BankTransferQR {
            variable_symbol,
            amount,
            currency,
            qr_payload,
            ..
        } => {
            assert_eq!(variable_symbol.value(), "20260042");
            assert_eq!(amount, money("1331.00"));
            assert_eq!(currency, Currency::CZK);
            assert_eq!(
                qr_payload,
                "SPD*1.0*ACC:CZ6508000000192000145399*AM:1331.00*CC:CZK*X-VS:20260042*MSG:Order ORD-2026-0042"
            );
        }
        other => panic!("unexpected {other:?}"),
    }
}

#[tokio::test]
async fn staff_order_intake_accept_hold_resume_payment_stages_notes_and_filters() {
    let line = sample_line("l-intake", Currency::CZK, Money::from(1500));
    let staff_id = EmployeeId::unchecked("emp-intake-1");
    let staff_name = Some(nes("Operations Lead"));
    let cmd = place_cmd(
        "ord-intake-1",
        "ORD-2026-0101",
        line,
        PaymentMethod::BankTransferQR,
    );
    let (s, _) = services();
    let svc = &s.orders;
    let placed = svc.place_order(cmd).await.unwrap();
    let id = &placed.id;
    let accepted = svc
        .accept_order(
            id,
            &staff_id,
            staff_name.clone(),
            Some("Checked artwork and stock".into()),
        )
        .await
        .unwrap();
    let paid = svc
        .confirm_payment_by_staff(id, &staff_id, staff_name.clone(), Some("WIRE-771".into()))
        .await
        .unwrap();
    let on_hold = svc
        .put_on_hold(
            id,
            &staff_id,
            staff_name.clone(),
            nes("Waiting for bleed fix"),
        )
        .await
        .unwrap();
    let resumed = svc
        .resume_from_hold(
            id,
            &staff_id,
            staff_name.clone(),
            Some("Corrected PDF received".into()),
        )
        .await
        .unwrap();
    let noted = svc
        .add_internal_note(
            id,
            &staff_id,
            staff_name.clone(),
            nes("Customer picks up after 16:00"),
        )
        .await
        .unwrap();
    let in_prod = svc
        .advance_stage(
            id,
            OrderStatus::InProduction {},
            &staff_id,
            staff_name.clone(),
            Some("Press #2".into()),
        )
        .await
        .unwrap();
    let ready = svc
        .advance_stage(
            id,
            OrderStatus::ReadyForDispatch {},
            &staff_id,
            staff_name.clone(),
            None,
        )
        .await
        .unwrap();
    let completed = svc
        .advance_stage(
            id,
            OrderStatus::Completed {},
            &staff_id,
            staff_name.clone(),
            Some("Handed over at reception".into()),
        )
        .await
        .unwrap();
    let by_status = svc
        .list_orders(&OrderFilter {
            statuses: [OrderStatusKind::Completed].into(),
            ..OrderFilter::default()
        })
        .await;
    let by_query = svc
        .list_orders(&OrderFilter {
            query: Some("0101".into()),
            ..OrderFilter::default()
        })
        .await;
    let by_paid = svc
        .list_orders(&OrderFilter {
            payment_status: Some(PaymentStatus::Confirmed),
            ..OrderFilter::default()
        })
        .await;
    let bad_resume = svc.resume_from_hold(id, &staff_id, staff_name, None).await;

    let ids = |v: &[OrderView]| v.iter().map(|o| o.id.clone()).collect::<Vec<_>>();
    assert_eq!(placed.status, OrderStatus::AwaitingPayment {});
    assert_eq!(accepted.status, OrderStatus::Accepted {});
    assert_eq!(paid.status, OrderStatus::Accepted {});
    assert_eq!(paid.payment.status, PaymentStatus::Confirmed);
    assert_eq!(
        on_hold.status,
        OrderStatus::on_hold(nes("Waiting for bleed fix"))
    );
    assert_eq!(resumed.status, OrderStatus::Accepted {});
    assert_eq!(noted.internal_notes.len(), 1);
    assert_eq!(in_prod.status, OrderStatus::InProduction {});
    assert_eq!(ready.status, OrderStatus::ReadyForDispatch {});
    assert_eq!(completed.status, OrderStatus::Completed {});
    assert_eq!(completed.status_history.len(), 8);
    assert_eq!(ids(&by_status), vec![id.clone()]);
    assert_eq!(ids(&by_query), vec![id.clone()]);
    assert_eq!(ids(&by_paid), vec![id.clone()]);
    assert_eq!(
        bad_resume,
        Err(OrderError::OrderNotOnHold {
            order_id: id.clone(),
            current_status: OrderStatus::Completed {}
        })
    );
}

// ── Extra coverage of rules the Scala spec exercises only through the BFFs ──

#[tokio::test]
async fn edit_line_rescales_price_records_a_summary_and_production_notes_lock_after_acceptance() {
    let line = sample_line("l-edit", Currency::CZK, Money::from(1000));
    let staff_id = EmployeeId::unchecked("emp-1");
    let cmd = place_cmd(
        "ord-edit",
        "ORD-2026-0200",
        line,
        PaymentMethod::BankTransferQR,
    );
    let (s, _) = services();
    let svc = &s.orders;
    let placed = svc.place_order(cmd).await.unwrap();
    let id = &placed.id;
    let lid = OrderLineId::unchecked("l-edit");
    let edited = svc
        .edit_order_line(
            EditOrderLineCmd {
                run_quantity: Some(Quantity::unchecked(1000)),
                speed: Some(ManufacturingSpeed::Express),
                spec_note: Some(Some("  Matte  ".into())),
                ..EditOrderLineCmd::new(id.clone(), lid.clone())
            },
            &staff_id,
            None,
        )
        .await
        .unwrap();
    assert_eq!(edited.lines[0].price.net_amount, money("2000.00"));
    assert_eq!(edited.lines[0].spec_note.as_deref(), Some("Matte"));
    assert_eq!(edited.totals.lines_net_total, money("2000.00"));
    assert_eq!(edited.totals.grand_total_gross, money("2420.00"));
    assert_eq!(
        edited.status_history.last().unwrap().note.as_deref(),
        Some(
            "Edited line Business Cards: qty 500→1000, speed Standard→Express, specification note updated"
        )
    );
    assert_eq!(edited.priority(), OrderPriority::Urgent);

    let customer = OrderActor::customer(None, nes("Petra"));
    let noted = svc
        .update_line_production_note(id, &lid, Some("  Logo first ".into()), customer.clone())
        .await
        .unwrap();
    assert_eq!(
        noted.lines[0].production_note.as_deref(),
        Some("Logo first")
    );
    assert_eq!(
        noted.status_history.last().unwrap().note.as_deref(),
        Some("Production instructions updated for line Business Cards")
    );
    svc.accept_order(id, &staff_id, None, None).await.unwrap();
    let locked = svc
        .update_line_production_note(id, &lid, None, customer)
        .await;
    assert_eq!(
        locked.unwrap_err().message(),
        "Production instructions of order 'ord-edit' can no longer be changed (status: Accepted)"
    );
    let bad_index = svc
        .attach_artwork(id, 3, ComponentKey::main(), ArtworkId::unchecked("a"))
        .await;
    assert_eq!(
        bad_index,
        Err(OrderError::OrderLineNotFound {
            order_id: id.clone(),
            line_id: OrderLineId::unchecked("index-3")
        })
    );
    let cancelled = svc
        .cancel_by_staff(id, &staff_id, None, nes("Duplicate order"))
        .await
        .unwrap();
    let refused = svc
        .accept_order(id, &staff_id, None, None)
        .await
        .unwrap_err();
    assert_eq!(
        cancelled.status,
        OrderStatus::cancelled(nes("Duplicate order"))
    );
    assert_eq!(
        refused.message(),
        "Cannot transition order 'ord-edit' from Cancelled(Duplicate order) to Accepted"
    );
    let unpaid = svc
        .mark_payment_status(id, PaymentStatus::Pending, &staff_id, None, None)
        .await;
    assert_eq!(
        unpaid,
        Err(OrderError::OrderAlreadyCancelled {
            order_id: id.clone()
        })
    );
}
