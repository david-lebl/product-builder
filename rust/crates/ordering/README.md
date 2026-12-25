# mp-ordering

Rust port of the `ordering` bounded context:

| Rust | Scala |
|---|---|
| `ids`, `snapshot`, `checkout`, `cart`, `order`, `error`, `events`, `services` | `modules/ordering/01-c-core/…/OrderingApi.scala` |
| `core::{cart, order, totals, search, repos, live}` | `…/core/OrderingCore.scala` (`Cart`, `Order`, `TotalsCalculator`, `OrderSearch`, repositories, `*ServiceLive`) |
| `memory` | `modules/ordering/02-o-memory` (`OrderingMemory`) |
| `db` + `migrations/V1__ordering.sql` (verbatim copy) | `modules/ordering/02-o-db` (`PostgresOrderingRepositories`, `OrderingDb`) |
| serde derives on the models | `modules/json/…/OrderingCodecs.scala` (+ the exporter codec of `Order`) |

Everything below is re-exported at the crate root (`mp_ordering::OrderView`, …).

## Constructors (wiring)

```rust
// In-memory (Scala OrderingMemory.services). Carts start empty; pass empty collections for the Scala defaults.
pub fn memory::services(
    bus: EventBus,
    orders: Vec<Order>,                                       // demo-data/data/orders.json
    pickups: Vec<ShopPickupLocation>,                         // pickup-locations.json
    couriers: BTreeMap<Currency, Vec<CourierServiceOption>>,  // couriers-by-currency.json
    bank_accounts: BTreeMap<Currency, BankAccountConfig>,     // bank-accounts.json
) -> OrderingServices;

// PostgreSQL (Scala OrderingDb)
pub fn db::migrations() -> mp_platform_db::MigrationSet;      // schema "ordering"
pub fn db::services(db: Database, bus: EventBus) -> OrderingServices;
pub async fn db::seed_if_empty(db: &Database, pickups: &[ShopPickupLocation], couriers: &[CourierServiceOption],
    bank_accounts: &BTreeMap<Currency, BankAccountConfig>, orders: &[Order]) -> bool;  // dev seeder; no-op once a pickup exists

#[derive(Clone)]
pub struct OrderingServices {
    pub carts: Arc<dyn CartService>,
    pub checkout_options: Arc<dyn CheckoutOptionsService>,
    pub orders: Arc<dyn OrderService>,
}
```

`Order` (the internal aggregate, Scala `private[ordering]`) is `pub` only so demo data can be decoded
(`serde_json::from_str::<Vec<Order>>`) and passed to the constructors; its fields are crate-private. Public API:
`order.id()`, `order.to_view() -> OrderView`.

## Services (`#[async_trait]`, `Send + Sync`)

Ids are borrowed, new data owned. Scala default arguments are explicit parameters.

```rust
trait CartService {
    async fn get_cart(&self, owner: &Shopper) -> Option<CartView>;
    async fn add_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError>;  // starts the cart
    async fn update_line_copies(&self, owner: &Shopper, line_id: &OrderLineId, copies: Quantity) -> Result<CartView, OrderError>;
    async fn replace_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError>;
    async fn remove_line(&self, owner: &Shopper, line_id: &OrderLineId) -> Result<Option<CartView>, OrderError>; // None = cart gone
    async fn clear_cart(&self, owner: &Shopper);
    async fn apply_promo(&self, owner: &Shopper, promo: AppliedPromoSnapshot) -> Result<CartView, OrderError>; // EmptyCart without a cart
    async fn remove_promo(&self, owner: &Shopper) -> Option<CartView>;
    async fn transfer_cart(&self, from: &Shopper, to: &Shopper) -> Vec<CartLine>; // lines dropped (other currency)
}

trait CheckoutOptionsService {
    async fn available_delivery_options(&self, currency: Currency, items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>, free_delivery_promo: bool) -> Vec<DeliveryOptionQuote>;
    async fn resolve_delivery(&self, choice: &DeliveryOptionChoice, currency: Currency, items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>, free_delivery_promo: bool) -> Result<DeliverySelection, OrderError>;
    async fn available_payment_options(&self, invoice_approved: bool, card_enabled: bool) -> Vec<PaymentOption>;
    async fn generate_payment_instructions(&self, order_number: &OrderNumber, method: PaymentMethod,
        grand_total_gross: Money, currency: Currency, invoice_due_days: Option<i32>) -> PaymentInstructions;
    async fn list_all_pickup_locations(&self) -> Vec<ShopPickupLocation>;
    async fn upsert_pickup_location(&self, loc: ShopPickupLocation) -> ShopPickupLocation;
    async fn delete_pickup_location(&self, id: &DeliveryOptionId);
    async fn list_all_courier_options(&self) -> Vec<CourierServiceOption>;
    async fn upsert_courier_option(&self, opt: CourierServiceOption) -> CourierServiceOption;
    async fn delete_courier_option(&self, id: &DeliveryOptionId, currency: Currency);
    async fn list_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig>;
    async fn upsert_bank_account(&self, currency: Currency, config: BankAccountConfig) -> BankAccountConfig;
}

trait OrderService {
    async fn place_order(&self, cmd: PlaceOrderCmd) -> Result<OrderView, OrderError>;
    async fn confirm_payment(&self, order_id: &OrderId, reference: Option<String>) -> Result<OrderView, OrderError>;
    async fn mark_in_production(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn mark_ready_for_dispatch(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn mark_dispatched(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn complete(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn cancel(&self, order_id: &OrderId, reason: NonEmptyString) -> Result<OrderView, OrderError>;
    async fn get_order(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;           // only OrderNotFound
    async fn get_order_by_access_key(&self, key: &OrderAccessKey) -> Result<OrderView, OrderError>; // OrderLinkNotFound
    async fn link_guest_order_to_customer(&self, key: &OrderAccessKey, customer_id: &CustomerId, actor: OrderActor) -> Result<OrderView, OrderError>;
    async fn list_orders_by_customer(&self, customer_id: &CustomerId) -> Vec<OrderView>;
    async fn list_orders(&self, filter: &OrderFilter) -> Vec<OrderView>;                      // newest first
    async fn accept_order(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, note: Option<String>) -> Result<OrderView, OrderError>;
    async fn put_on_hold(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, reason: NonEmptyString) -> Result<OrderView, OrderError>;
    async fn resume_from_hold(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, note: Option<String>) -> Result<OrderView, OrderError>;
    async fn advance_stage(&self, order_id: &OrderId, target: OrderStatus, by: &EmployeeId, by_name: Option<NonEmptyString>, note: Option<String>) -> Result<OrderView, OrderError>;
    async fn confirm_payment_by_staff(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, reference: Option<String>) -> Result<OrderView, OrderError>;
    async fn mark_payment_status(&self, order_id: &OrderId, status: PaymentStatus, by: &EmployeeId, by_name: Option<NonEmptyString>, reference: Option<String>) -> Result<OrderView, OrderError>;
    async fn edit_order_line(&self, cmd: EditOrderLineCmd, by: &EmployeeId, by_name: Option<NonEmptyString>) -> Result<OrderView, OrderError>;
    async fn cancel_by_staff(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, reason: NonEmptyString) -> Result<OrderView, OrderError>;
    async fn add_internal_note(&self, order_id: &OrderId, by: &EmployeeId, by_name: Option<NonEmptyString>, text: NonEmptyString) -> Result<OrderView, OrderError>;
    async fn attach_artwork(&self, order_id: &OrderId, line_index: i32, component_key: ComponentKey, artwork_id: ArtworkId) -> Result<OrderView, OrderError>;
    async fn update_line_production_note(&self, order_id: &OrderId, line_id: &OrderLineId, note: Option<String>, actor: OrderActor) -> Result<OrderView, OrderError>;
}
```

## Models (all `Serialize + Deserialize`, Scala wire format)

- Ids (`string_id!`): `OrderLineId`, `OrderNumber`, `DeliveryOptionId` (trimmed, non-empty), `OrderAccessKey`
  (`[A-Za-z0-9_-]{16,128}`, `OrderAccessKey::generate()` = two v4 UUIDs without dashes, OS CSPRNG).
- Snapshots: `ProductSnapshot { category_id, category_name, catalog_version, components: NonEmptyVec<ComponentSnapshot>,
  specs: ProductSpecSnapshot, summary_notes }` (+ `component(&key)`, `bleed()`, `expected_artwork_pages(&key)`),
  `ComponentSnapshot`, `FinishSnapshot`, `InkSnapshot` (`cmyk4_0()`, `cmyk4_4()`, `notation()`), `SideInkSnapshot`,
  `LinePriceSnapshot` (per copy), `AppliedPromoSnapshot`. Scala nested enums live in modules:
  `finish_snapshot::{Side, FoilColor, Params}`, `side_ink_snapshot::{Process, SpecialInk}`,
  `product_spec_snapshot::{Orientation, FoldType, Dimensions, BindingMethod, Binding, DeliveryFormat}`.
- Cart: `CartLine` (`CartLine::new(..)` = Scala defaults; `line_net_total()`, `to_order_line()`), `CartView`,
  `production_note::{normalize, MAX_LENGTH}`.
- Checkout: `ShopPickupLocation`, `CourierServiceOption`, `BankAccountConfig`, `DeliveryOptionChoice`
  (`ShopPickup{location_id}` / `Courier{service_id, shipping_address}`), `DeliveryOptionQuote`, `PaymentOption`,
  `PaymentInstructions` (`BankTransferQR{…, qr_payload}` / `CardPending{checkout_url, message}` /
  `InvoiceScheduled{due_days, invoice_reference}`).
- Orders: `OrderView` (`priority()`, `calculated_deadline()`, `has_mixed_speeds()`, `is_paid()`), `OrderLine`,
  `OrderTotals`, `OrderCustomerSnapshot` (`::new(..)` = Scala defaults), `DeliverySelection`, `PaymentRecord`,
  `PaymentMethod` / `PaymentStatus` / `OrderStatusKind` / `OrderPriority` (string enums, `name()`/`from_name()`),
  `OrderStatus` (wrapped sum `Placed {}` … `OnHold { reason }`, `Cancelled { reason }`; `kind()`, `is_terminal()`,
  `allows_customer_artwork_upload()`, `of_kind()`, `Display` = Scala `toString`), `OrderActor`
  (`System {}` / `Customer { customer_id, name }` / `Employee { employee_id, name }`), `OrderStatusEvent`,
  `OrderInternalNote`, `OrderFilter` (`Default` = no filter).
- Commands: `PlaceOrderCmd`, `EditOrderLineCmd` (`::new(order_id, line_id)`; `spec_note: Option<Option<String>>` —
  `None` keep, `Some(None)` clear, `Some(Some(t))` set; wire `absent` / `{"None":{}}` / `{"Some":{"value":t}}`).
- Errors: `OrderError` — Scala case names (`CartLineNotFound`, `OrderNotFound`, `OrderLinkNotFound {}`,
  `OrderLineNotFound`, `OrderNotEditable`, `EmptyCart {}`, `CurrencyMismatch`, `ArtworkAlreadyInCart`,
  `InvoiceNotAllowed`, `DeliveryOptionNotFound`, `DeliveryOptionUnavailable`, `InvalidStatusTransition`,
  `OrderAlreadyCancelled`, `OrderNotOnHold`, `OrderAlreadyLinked`, `ProductionNoteLocked`), `message()` (= `Display`)
  with the exact Scala texts, `case_name()`.
- Events (`mp_shared::DomainEvent`, `Clone`): `OrderPlaced { order_id, order_number, customer_id, grand_total_gross,
  currency, occurred_at }`, `OrderConfirmed { order_id, order_number, lines, occurred_at }`,
  `OrderStatusChanged { order_id, order_number, from, to, actor, note, occurred_at }`,
  `OrderPaymentStatusChanged { order_id, order_number, method, from, to, occurred_at }`.

## Tests

- `tests/wire_fixtures.rs`: every file of `rust/fixtures/ordering/` round-trips (an unmapped file fails the test),
  `OrderError.messages.json` against `message()`, and the demo data (`orders`, pickups, couriers, bank accounts)
  decodes and seeds `memory::services`.
- `src/tests/domain.rs`: port of `OrderingDomainSpec` (+ edit-line / production-note / cancellation coverage).
- `src/tests/contract.rs`: port of `OrderingRepositoryContractSpec`, each scenario against memory and PostgreSQL
  (`search` == `OrderSearch` on 14 filters), plus `db::services` / `seed_if_empty` and byte-equal JSON of orders
  read back from PostgreSQL.

## Deviations from Scala

- Scala nested types → modules (`finish_snapshot::Side`); `getOrder` returns the general `OrderError` (only ever
  `OrderNotFound`); default arguments are explicit; Scala `Set`s are `BTreeSet`s (declaration order — matches every
  fixture) and `Map[Currency, _]` is `BTreeMap` (so `list_all_courier_options` in memory is in `Currency` declaration
  order rather than Scala map insertion order).
- `production_note::normalize` caps at 1000 Unicode chars (Scala: UTF-16 units); variable symbols keep ASCII digits only
  (Java `isDigit` also accepts other Unicode digits).
- `db`: every `NUMERIC` column is read/bound through `mp_platform_db::Numeric`, because sqlx 0.8 drops the scale of a
  zero `Decimal` (`0.00` → `0`), which would change the wire output after a round trip (contract test
  `zero_amounts_keep_their_scale`).
- No compare-and-set exists in the Scala ordering adapter; none was added. Reads of corrupt rows panic (Scala defects).
