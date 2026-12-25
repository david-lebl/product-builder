//! PostgreSQL adapter (Scala `02-o-db` `PostgresOrderingRepositories` + `OrderingDb`): the `ordering` schema
//! (`migrations/V1__ordering.sql`, copied verbatim), relational tables for carts, orders, lines, artwork links,
//! the insert-only status audit trail, staff notes and delivery settings. Only the frozen [`ProductSnapshot`] of a line
//! and localized display texts are JSONB. `OrderFilter` is evaluated in SQL (`search`), agreeing with the in-memory
//! `OrderSearch` reference semantics (contract tests).

use std::collections::{BTreeMap, HashMap};
use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::Decimal;
use sqlx::types::Json;
use sqlx::{PgConnection, Postgres};

use mp_platform_db::columns::{corrupt, decoded};
use mp_platform_db::{Database, Frag, MigrationSet, Numeric, SqlWhere};
use mp_shared::time::Instant;
use mp_shared::{
    Address, ArtworkId, ComponentKey, Currency, CustomerId, CustomerSegment, DiscountCodeId,
    EmailAddress, EmployeeId, EventBus, Language, LocalizedString, ManufacturingSpeed, Money,
    NonEmptyString, NonEmptyVec, OrderId, PricelistId, Quantity, QuoteId, Shopper, TaxRate,
    Version, VersionCount,
};

use crate::cart::CartLine;
use crate::checkout::{BankAccountConfig, CourierServiceOption, ShopPickupLocation};
use crate::core::cart::Cart;
use crate::core::live;
use crate::core::order::Order;
use crate::core::repos::{CartRepository, DeliveryCatalogRepository, OrderRepository};
use crate::core::search;
use crate::ids::{DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber};
use crate::order::{
    DeliverySelection, OrderActor, OrderCustomerSnapshot, OrderFilter, OrderInternalNote,
    OrderLine, OrderStatus, OrderStatusEvent, OrderStatusKind, OrderTotals, PaymentMethod,
    PaymentRecord, PaymentStatus,
};
use crate::services::OrderingServices;
use crate::snapshot::{AppliedPromoSnapshot, LinePriceSnapshot, ProductSnapshot};

/// The `ordering` migration set (Scala `OrderingDb.migrations`).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("ordering", ["V1__ordering.sql"])
}

/// The ordering services over PostgreSQL (Scala `OrderingDb.services(db, eventBus)`).
pub fn services(db: Database, bus: EventBus) -> OrderingServices {
    let r = repositories(db);
    live::services(
        Arc::new(r.carts),
        Arc::new(r.delivery),
        Arc::new(r.orders),
        bus,
    )
}

/// Seeds delivery settings and (demo) orders on an empty database — "empty" meaning no pickup location yet (Scala
/// `OrderingDb.seedIfEmpty`, used by the dev seeder). Returns whether it seeded.
pub async fn seed_if_empty(
    db: &Database,
    pickups: &[ShopPickupLocation],
    couriers: &[CourierServiceOption],
    bank_accounts: &BTreeMap<Currency, BankAccountConfig>,
    orders: &[Order],
) -> bool {
    let r = repositories(db.clone());
    if !r.delivery.pickup_locations().await.is_empty() {
        return false;
    }
    for p in pickups {
        r.delivery.save_pickup_location(p).await;
    }
    for c in couriers {
        r.delivery.save_courier_option(c).await;
    }
    for (currency, account) in bank_accounts {
        r.delivery.save_bank_account(*currency, account).await;
    }
    for o in orders {
        r.orders.save(o).await;
    }
    true
}

pub(crate) struct OrderingRepositories {
    pub(crate) carts: PostgresCartRepository,
    pub(crate) orders: PostgresOrderRepository,
    pub(crate) delivery: PostgresDeliveryCatalogRepository,
}

pub(crate) fn repositories(db: Database) -> OrderingRepositories {
    OrderingRepositories {
        carts: PostgresCartRepository { db: db.clone() },
        orders: PostgresOrderRepository { db: db.clone() },
        delivery: PostgresDeliveryCatalogRepository { db },
    }
}

// ── Column codecs ────────────────────────────────────────────────────────────

fn speed_name(s: ManufacturingSpeed) -> String {
    format!("{s:?}")
}

fn speed_of(raw: &str) -> ManufacturingSpeed {
    mp_platform_db::columns::enum_name("ManufacturingSpeed", raw, &ManufacturingSpeed::ALL, |s| {
        match s {
            ManufacturingSpeed::Express => "Express",
            ManufacturingSpeed::Standard => "Standard",
            ManufacturingSpeed::Economy => "Economy",
        }
    })
}

fn segment_name(s: CustomerSegment) -> String {
    format!("{s:?}")
}

fn segment_of(raw: &str) -> CustomerSegment {
    mp_platform_db::columns::enum_name("CustomerSegment", raw, &CustomerSegment::ALL, |s| match s {
        CustomerSegment::Individual => "Individual",
        CustomerSegment::Business => "Business",
        CustomerSegment::Agency => "Agency",
    })
}

fn currency_of(raw: &str) -> Currency {
    Currency::from_name(raw).unwrap_or_else(|| corrupt("Currency", raw, "unknown value"))
}

fn kind_of(raw: &str) -> OrderStatusKind {
    OrderStatusKind::from_name(raw)
        .unwrap_or_else(|| corrupt("OrderStatusKind", raw, "unknown value"))
}

fn nes(raw: String) -> NonEmptyString {
    decoded("NonEmptyString", &raw, NonEmptyString::new(&raw))
}

fn nes_opt(raw: Option<String>) -> Option<NonEmptyString> {
    raw.map(nes)
}

/// `(kind, reason)` columns of an order status.
fn status_columns(s: &OrderStatus) -> (&'static str, Option<String>) {
    (s.kind().name(), s.reason().map(|r| r.value().to_string()))
}

fn status_of(kind: &str, reason: Option<String>) -> OrderStatus {
    let kind = kind_of(kind);
    OrderStatus::of_kind(kind, nes_opt(reason))
        .unwrap_or_else(|| panic!("Order status {kind} requires a reason"))
}

fn actor_columns(a: &OrderActor) -> (&'static str, Option<String>, Option<String>) {
    match a {
        OrderActor::System {} => ("System", None, None),
        OrderActor::Customer { customer_id, name } => (
            "Customer",
            customer_id.as_ref().map(|c| c.value().to_string()),
            Some(name.value().to_string()),
        ),
        OrderActor::Employee { employee_id, name } => (
            "Employee",
            Some(employee_id.value().to_string()),
            name.as_ref().map(|n| n.value().to_string()),
        ),
    }
}

fn promo_of(
    id: Option<String>,
    code: Option<String>,
    discount: Option<Decimal>,
    free: Option<bool>,
) -> Option<AppliedPromoSnapshot> {
    match (id, code, discount) {
        (Some(i), Some(c), Some(d)) => Some(AppliedPromoSnapshot {
            code_id: decoded("DiscountCodeId", &i, DiscountCodeId::new(&i)),
            code: nes(c),
            discount_net: Money::new(d),
            free_delivery: free.unwrap_or(false),
        }),
        _ => None,
    }
}

// ── Lines (shared by carts & orders; `parent_id` is the cart key / order id) ───

#[derive(sqlx::FromRow)]
struct LineRow {
    parent_id: String,
    line_id: String,
    product: Json<ProductSnapshot>,
    run_quantity: i32,
    version_count: i32,
    speed: String,
    copies: i32,
    weight_grams: Option<Numeric>,
    spec_note: Option<String>,
    production_note: Option<String>,
    quote_id: String,
    pricelist_id: String,
    pricelist_version: String,
    price_currency: String,
    unit_net: Numeric,
    tax_rate: Numeric,
    unit_tax: Numeric,
    unit_gross: Numeric,
}

impl LineRow {
    fn price(&self) -> LinePriceSnapshot {
        LinePriceSnapshot {
            quote_id: decoded("QuoteId", &self.quote_id, QuoteId::new(&self.quote_id)),
            pricelist_id: decoded(
                "PricelistId",
                &self.pricelist_id,
                PricelistId::new(&self.pricelist_id),
            ),
            pricelist_version: decoded(
                "Version",
                &self.pricelist_version,
                Version::new(&self.pricelist_version),
            ),
            currency: currency_of(&self.price_currency),
            net_amount: Money::new(self.unit_net.0),
            tax_rate: decoded("TaxRate", self.tax_rate.0, TaxRate::new(self.tax_rate.0)),
            tax_amount: Money::new(self.unit_tax.0),
            gross_amount: Money::new(self.unit_gross.0),
        }
    }

    fn line_id(&self) -> OrderLineId {
        decoded(
            "OrderLineId",
            &self.line_id,
            OrderLineId::new(&self.line_id),
        )
    }

    fn quantity(raw: i32) -> Quantity {
        decoded("Quantity", raw, Quantity::new(raw))
    }

    fn version_count(&self) -> VersionCount {
        decoded(
            "VersionCount",
            self.version_count,
            VersionCount::new(self.version_count),
        )
    }
}

#[derive(sqlx::FromRow)]
struct ArtworkLinkRow {
    parent_id: String,
    line_id: String,
    component_key: String,
    artwork_id: String,
}

type ArtworkLinks = HashMap<(String, String), BTreeMap<ComponentKey, ArtworkId>>;

/// The artwork link table of a line table (`cart_lines` → `cart_line_artworks`).
fn artworks_table(table: &str) -> String {
    format!("{}_artworks", table.strip_suffix('s').unwrap_or(table))
}

/// Selects the lines (and their artwork links) of the given parents, in line order.
async fn load_lines(
    c: &mut PgConnection,
    table: &str,
    parent_col: &str,
    spec_note: bool,
    parent_ids: &[String],
) -> Result<(Vec<LineRow>, ArtworkLinks), sqlx::Error> {
    let spec_col = if spec_note {
        "spec_note"
    } else {
        "NULL::text AS spec_note"
    };
    let lines: Vec<LineRow> = sqlx::query_as(&format!(
        "SELECT {parent_col} AS parent_id, line_id, product, run_quantity, version_count, speed, copies,
                weight_grams, {spec_col}, production_note, quote_id, pricelist_id, pricelist_version,
                price_currency, unit_net, tax_rate, unit_tax, unit_gross
         FROM ordering.{table} WHERE {parent_col} = ANY($1) ORDER BY {parent_col}, position"
    ))
    .bind(parent_ids)
    .fetch_all(&mut *c)
    .await?;
    let links: Vec<ArtworkLinkRow> = sqlx::query_as(&format!(
        "SELECT {parent_col} AS parent_id, line_id, component_key, artwork_id
         FROM ordering.{} WHERE {parent_col} = ANY($1)",
        artworks_table(table)
    ))
    .bind(parent_ids)
    .fetch_all(&mut *c)
    .await?;
    let mut by_line: ArtworkLinks = HashMap::new();
    for l in links {
        let key = decoded(
            "ComponentKey",
            &l.component_key,
            ComponentKey::new(&l.component_key),
        );
        let art = decoded("ArtworkId", &l.artwork_id, ArtworkId::new(&l.artwork_id));
        by_line
            .entry((l.parent_id, l.line_id))
            .or_default()
            .insert(key, art);
    }
    Ok((lines, by_line))
}

/// One line to write.
struct LineData {
    line_id: String,
    product: ProductSnapshot,
    run_quantity: i32,
    version_count: i32,
    speed: String,
    copies: i32,
    weight_grams: Option<Decimal>,
    spec_note: Option<String>,
    production_note: Option<String>,
    price: LinePriceSnapshot,
    /// `(component key, artwork id)`, sorted by component key.
    artworks: Vec<(String, String)>,
}

#[allow(clippy::too_many_arguments)]
fn line_data(
    line_id: &OrderLineId,
    product: &ProductSnapshot,
    run_quantity: Quantity,
    version_count: VersionCount,
    speed: ManufacturingSpeed,
    copies: Quantity,
    weight_grams: Option<Decimal>,
    spec_note: Option<String>,
    production_note: Option<String>,
    price: &LinePriceSnapshot,
    artworks: &BTreeMap<ComponentKey, ArtworkId>,
) -> LineData {
    LineData {
        line_id: line_id.value().to_string(),
        product: product.clone(),
        run_quantity: run_quantity.value(),
        version_count: version_count.value(),
        speed: speed_name(speed),
        copies: copies.value(),
        weight_grams,
        spec_note,
        production_note,
        price: price.clone(),
        artworks: artworks
            .iter()
            .map(|(k, a)| (k.value().to_string(), a.value().to_string()))
            .collect(),
    }
}

/// Replaces all lines (and artwork links) of one parent.
async fn replace_lines(
    c: &mut PgConnection,
    table: &str,
    parent_col: &str,
    parent_id: &str,
    lines: &[LineData],
) -> Result<(), sqlx::Error> {
    let with_spec = table == "order_lines";
    sqlx::query(&format!(
        "DELETE FROM ordering.{table} WHERE {parent_col} = $1"
    ))
    .bind(parent_id)
    .execute(&mut *c)
    .await?;
    let insert = if with_spec {
        format!(
            "INSERT INTO ordering.{table}
               ({parent_col}, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                spec_note, production_note, quote_id, pricelist_id, pricelist_version, price_currency, unit_net,
                tax_rate, unit_tax, unit_gross)
             VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19)"
        )
    } else {
        format!(
            "INSERT INTO ordering.{table}
               ({parent_col}, line_id, position, product, run_quantity, version_count, speed, copies, weight_grams,
                production_note, quote_id, pricelist_id, pricelist_version, price_currency, unit_net,
                tax_rate, unit_tax, unit_gross)
             VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18)"
        )
    };
    for (position, l) in lines.iter().enumerate() {
        let mut q = sqlx::query::<Postgres>(&insert)
            .bind(parent_id)
            .bind(&l.line_id)
            .bind(position as i32)
            .bind(Json(&l.product))
            .bind(l.run_quantity)
            .bind(l.version_count)
            .bind(&l.speed)
            .bind(l.copies)
            .bind(l.weight_grams.map(Numeric));
        if with_spec {
            q = q.bind(&l.spec_note);
        }
        q.bind(&l.production_note)
            .bind(l.price.quote_id.value())
            .bind(l.price.pricelist_id.value())
            .bind(l.price.pricelist_version.value())
            .bind(l.price.currency.name())
            .bind(Numeric(l.price.net_amount.value()))
            .bind(Numeric(l.price.tax_rate.value()))
            .bind(Numeric(l.price.tax_amount.value()))
            .bind(Numeric(l.price.gross_amount.value()))
            .execute(&mut *c)
            .await?;
    }
    let insert_artwork = format!(
        "INSERT INTO ordering.{} ({parent_col}, line_id, component_key, artwork_id) VALUES ($1, $2, $3, $4)",
        artworks_table(table)
    );
    for l in lines {
        for (key, art) in &l.artworks {
            sqlx::query(&insert_artwork)
                .bind(parent_id)
                .bind(&l.line_id)
                .bind(key)
                .bind(art)
                .execute(&mut *c)
                .await?;
        }
    }
    Ok(())
}

// ── Carts ────────────────────────────────────────────────────────────────────

/// The `cart_key` the line tables reference (generated from the owner columns).
fn cart_key(owner: &Shopper) -> String {
    format!("{}:{}", owner.kind(), owner.reference())
}

#[derive(sqlx::FromRow)]
struct CartRow {
    promo_code_id: Option<String>,
    promo_code: Option<String>,
    promo_discount_net: Option<Numeric>,
    promo_free_delivery: Option<bool>,
}

pub(crate) struct PostgresCartRepository {
    db: Database,
}

#[async_trait]
impl CartRepository for PostgresCartRepository {
    async fn find(&self, owner: &Shopper) -> Option<Cart> {
        let key = cart_key(owner);
        let (row, lines, artworks) = self
            .db
            .run(async |c| {
                let row: Option<CartRow> = sqlx::query_as(
                    "SELECT promo_code_id, promo_code, promo_discount_net, promo_free_delivery
                     FROM ordering.carts WHERE cart_key = $1",
                )
                .bind(&key)
                .fetch_optional(&mut *c)
                .await?;
                let (lines, artworks) = load_lines(
                    c,
                    "cart_lines",
                    "cart_key",
                    false,
                    std::slice::from_ref(&key),
                )
                .await?;
                Ok((row, lines, artworks))
            })
            .await;
        let row = row?;
        let cart_lines: Vec<CartLine> = lines
            .into_iter()
            .map(|l| CartLine {
                line_id: l.line_id(),
                price: l.price(),
                run_quantity: LineRow::quantity(l.run_quantity),
                version_count: l.version_count(),
                speed: speed_of(&l.speed),
                artwork_ids: artworks
                    .get(&(l.parent_id.clone(), l.line_id.clone()))
                    .cloned()
                    .unwrap_or_default(),
                copies: LineRow::quantity(l.copies),
                weight_grams: Numeric::unwrap_opt(l.weight_grams),
                production_note: l.production_note,
                product: l.product.0,
            })
            .collect();
        let lines = NonEmptyVec::from_vec(cart_lines)?;
        Some(Cart {
            owner: owner.clone(),
            lines,
            applied_promo: promo_of(
                row.promo_code_id,
                row.promo_code,
                Numeric::unwrap_opt(row.promo_discount_net),
                row.promo_free_delivery,
            ),
        })
    }

    async fn save(&self, cart: &Cart) {
        let key = cart_key(&cart.owner);
        let promo = cart.applied_promo.as_ref();
        let lines: Vec<LineData> = cart
            .lines
            .iter()
            .map(|l| {
                line_data(
                    &l.line_id,
                    &l.product,
                    l.run_quantity,
                    l.version_count,
                    l.speed,
                    l.copies,
                    l.weight_grams,
                    None,
                    l.production_note.clone(),
                    &l.price,
                    &l.artwork_ids,
                )
            })
            .collect();
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO ordering.carts
                       (owner_kind, owner_ref, promo_code_id, promo_code, promo_discount_net, promo_free_delivery)
                     VALUES ($1, $2, $3, $4, $5, $6)
                     ON CONFLICT (owner_kind, owner_ref) DO UPDATE SET
                       promo_code_id = EXCLUDED.promo_code_id, promo_code = EXCLUDED.promo_code,
                       promo_discount_net = EXCLUDED.promo_discount_net,
                       promo_free_delivery = EXCLUDED.promo_free_delivery, updated_at = now()",
                )
                .bind(cart.owner.kind())
                .bind(cart.owner.reference())
                .bind(promo.map(|p| p.code_id.value()))
                .bind(promo.map(|p| p.code.value()))
                .bind(promo.map(|p| Numeric(p.discount_net.value())))
                .bind(promo.map(|p| p.free_delivery))
                .execute(&mut *c)
                .await?;
                replace_lines(c, "cart_lines", "cart_key", &key, &lines).await
            })
            .await
    }

    async fn delete(&self, owner: &Shopper) {
        let key = cart_key(owner);
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM ordering.carts WHERE cart_key = $1")
                    .bind(&key)
                    .execute(&mut *c)
                    .await
                    .map(|_| ())
            })
            .await
    }
}

// ── Orders ───────────────────────────────────────────────────────────────────

#[derive(sqlx::FromRow)]
struct OrderRow {
    id: String,
    order_number: String,
    status: String,
    status_reason: Option<String>,
    previous_status: Option<String>,
    previous_status_reason: Option<String>,
    placed_at: Instant,
    customer_note: Option<String>,
    customer_id: Option<String>,
    customer_segment: String,
    customer_name: String,
    customer_email: String,
    customer_phone: Option<String>,
    company_name: Option<String>,
    company_reg_no: Option<String>,
    company_vat_id: Option<String>,
    customer_language: String,
    billing_street: String,
    billing_city: String,
    billing_postal_code: String,
    billing_country_code: String,
    delivery_kind: String,
    pickup_location_id: Option<String>,
    courier_service_id: Option<String>,
    shipping_street: Option<String>,
    shipping_city: Option<String>,
    shipping_postal_code: Option<String>,
    shipping_country_code: Option<String>,
    shipping_fee_net: Option<Numeric>,
    shipping_tax_rate: Option<Numeric>,
    payment_method: String,
    payment_status: String,
    payment_reference: Option<String>,
    payment_confirmed_at: Option<Instant>,
    currency: String,
    lines_net_total: Numeric,
    shipping_net: Numeric,
    promo_discount_net: Numeric,
    tax_total: Numeric,
    grand_total_gross: Numeric,
    promo_code_id: Option<String>,
    promo_code: Option<String>,
    promo_discount_snapshot: Option<Numeric>,
    promo_free_delivery: Option<bool>,
    access_key: Option<String>,
}

fn required<T>(column: &str, value: Option<T>) -> T {
    value.unwrap_or_else(|| panic!("Courier delivery row without {column}"))
}

impl OrderRow {
    fn delivery(&self) -> DeliverySelection {
        if self.delivery_kind == "Courier" {
            DeliverySelection::Courier {
                service_id: nes(required(
                    "courier_service_id",
                    self.courier_service_id.clone(),
                )),
                shipping_address: Address {
                    street: nes(required("shipping_street", self.shipping_street.clone())),
                    city: nes(required("shipping_city", self.shipping_city.clone())),
                    postal_code: nes(required(
                        "shipping_postal_code",
                        self.shipping_postal_code.clone(),
                    )),
                    country_code: nes(required(
                        "shipping_country_code",
                        self.shipping_country_code.clone(),
                    )),
                },
                shipping_fee_net: Money::new(required("shipping_fee_net", self.shipping_fee_net).0),
                shipping_tax_rate: {
                    let t = required("shipping_tax_rate", self.shipping_tax_rate).0;
                    decoded("TaxRate", t, TaxRate::new(t))
                },
            }
        } else {
            DeliverySelection::ShopPickup {
                location_id: nes(self.pickup_location_id.clone().unwrap_or_else(|| {
                    panic!("ShopPickup delivery row without pickup_location_id")
                })),
            }
        }
    }
}

#[derive(sqlx::FromRow)]
struct StatusEventRow {
    order_id: String,
    from_status: Option<String>,
    from_reason: Option<String>,
    to_status: String,
    to_reason: Option<String>,
    actor_kind: String,
    actor_ref: Option<String>,
    actor_name: Option<String>,
    note: Option<String>,
    occurred_at: Instant,
}

impl StatusEventRow {
    fn into_event(self) -> OrderStatusEvent {
        let actor = match self.actor_kind.as_str() {
            "Customer" => OrderActor::Customer {
                customer_id: self
                    .actor_ref
                    .map(|r| decoded("CustomerId", &r, CustomerId::new(&r))),
                name: nes(self
                    .actor_name
                    .unwrap_or_else(|| panic!("Customer actor without a name"))),
            },
            "Employee" => {
                let r = self
                    .actor_ref
                    .unwrap_or_else(|| panic!("Employee actor without a reference"));
                OrderActor::Employee {
                    employee_id: decoded("EmployeeId", &r, EmployeeId::new(&r)),
                    name: nes_opt(self.actor_name),
                }
            }
            _ => OrderActor::System {},
        };
        OrderStatusEvent {
            from: self.from_status.map(|s| status_of(&s, self.from_reason)),
            to: status_of(&self.to_status, self.to_reason),
            actor,
            note: self.note,
            occurred_at: self.occurred_at,
        }
    }
}

#[derive(sqlx::FromRow)]
struct InternalNoteRow {
    order_id: String,
    author_id: String,
    author_name: Option<String>,
    text: String,
    created_at: Instant,
}

const SELECT_ORDERS: &str = "SELECT id, order_number, status, status_reason, previous_status, previous_status_reason,
        placed_at, customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
        company_name, company_reg_no, company_vat_id, customer_language,
        billing_street, billing_city, billing_postal_code, billing_country_code,
        delivery_kind, pickup_location_id, courier_service_id,
        shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
        shipping_fee_net, shipping_tax_rate,
        payment_method, payment_status, payment_reference, payment_confirmed_at,
        currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
        promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery, access_key
 FROM ordering.orders";

/// Orders are stored relationally: the order row, its lines (+ artwork links), staff notes and an insert-only
/// `order_status_events` table that is the source of truth for the audit timeline.
pub(crate) struct PostgresOrderRepository {
    db: Database,
}

impl PostgresOrderRepository {
    async fn load(&self, condition: Frag<'static>) -> Vec<Order> {
        let (rows, lines, artworks, events, notes) = self
            .db
            .run(async move |c| {
                let mut qb = (Frag::lit(SELECT_ORDERS) + condition).into_builder();
                let rows: Vec<OrderRow> = qb.build_query_as().fetch_all(&mut *c).await?;
                let ids: Vec<String> = rows.iter().map(|r| r.id.clone()).collect();
                let (lines, artworks) = load_lines(c, "order_lines", "order_id", true, &ids).await?;
                let events: Vec<StatusEventRow> = sqlx::query_as(
                    "SELECT order_id, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref,
                            actor_name, note, occurred_at
                     FROM ordering.order_status_events WHERE order_id = ANY($1)
                     ORDER BY order_id, seq",
                )
                .bind(&ids)
                .fetch_all(&mut *c)
                .await?;
                let notes: Vec<InternalNoteRow> = sqlx::query_as(
                    "SELECT order_id, author_id, author_name, text, created_at
                     FROM ordering.order_internal_notes WHERE order_id = ANY($1)
                     ORDER BY order_id, position",
                )
                .bind(&ids)
                .fetch_all(&mut *c)
                .await?;
                Ok((rows, lines, artworks, events, notes))
            })
            .await;

        let mut lines_by: HashMap<String, Vec<OrderLine>> = HashMap::new();
        for l in lines {
            let line = OrderLine {
                line_id: l.line_id(),
                price: l.price(),
                run_quantity: LineRow::quantity(l.run_quantity),
                version_count: l.version_count(),
                speed: speed_of(&l.speed),
                artwork_ids: artworks
                    .get(&(l.parent_id.clone(), l.line_id.clone()))
                    .cloned()
                    .unwrap_or_default(),
                copies: LineRow::quantity(l.copies),
                weight_grams: Numeric::unwrap_opt(l.weight_grams),
                spec_note: l.spec_note,
                production_note: l.production_note,
                product: l.product.0,
            };
            lines_by.entry(l.parent_id).or_default().push(line);
        }
        let mut events_by: HashMap<String, Vec<OrderStatusEvent>> = HashMap::new();
        for e in events {
            events_by
                .entry(e.order_id.clone())
                .or_default()
                .push(e.into_event());
        }
        let mut notes_by: HashMap<String, Vec<OrderInternalNote>> = HashMap::new();
        for n in notes {
            notes_by
                .entry(n.order_id.clone())
                .or_default()
                .push(OrderInternalNote {
                    author_id: decoded("EmployeeId", &n.author_id, EmployeeId::new(&n.author_id)),
                    author_name: nes_opt(n.author_name),
                    text: nes(n.text),
                    created_at: n.created_at,
                });
        }

        rows.into_iter()
            .map(|r| {
                let delivery = r.delivery();
                let lines = NonEmptyVec::from_vec(lines_by.remove(&r.id).unwrap_or_default())
                    .unwrap_or_else(|| panic!("Order '{}' has no lines", r.id));
                Order {
                    order_number: decoded(
                        "OrderNumber",
                        &r.order_number,
                        OrderNumber::new(&r.order_number),
                    ),
                    customer: OrderCustomerSnapshot {
                        customer_id: r
                            .customer_id
                            .map(|c| decoded("CustomerId", &c, CustomerId::new(&c))),
                        segment: segment_of(&r.customer_segment),
                        full_name: nes(r.customer_name),
                        email: decoded(
                            "EmailAddress",
                            &r.customer_email,
                            EmailAddress::new(&r.customer_email),
                        ),
                        phone: nes_opt(r.customer_phone),
                        company_name: nes_opt(r.company_name),
                        company_reg_no: nes_opt(r.company_reg_no),
                        vat_id: nes_opt(r.company_vat_id),
                        language: Language::from_name(&r.customer_language).unwrap_or_else(|| {
                            corrupt("Language", &r.customer_language, "unknown value")
                        }),
                    },
                    billing_address: Address {
                        street: nes(r.billing_street),
                        city: nes(r.billing_city),
                        postal_code: nes(r.billing_postal_code),
                        country_code: nes(r.billing_country_code),
                    },
                    delivery,
                    payment: PaymentRecord {
                        method: PaymentMethod::from_name(&r.payment_method).unwrap_or_else(|| {
                            corrupt("PaymentMethod", &r.payment_method, "unknown value")
                        }),
                        status: PaymentStatus::from_name(&r.payment_status).unwrap_or_else(|| {
                            corrupt("PaymentStatus", &r.payment_status, "unknown value")
                        }),
                        external_reference: r.payment_reference,
                        confirmed_at: r.payment_confirmed_at,
                    },
                    status: status_of(&r.status, r.status_reason),
                    lines,
                    totals: OrderTotals {
                        lines_net_total: Money::new(r.lines_net_total.value()),
                        shipping_net: Money::new(r.shipping_net.value()),
                        tax_total: Money::new(r.tax_total.value()),
                        grand_total_gross: Money::new(r.grand_total_gross.value()),
                        currency: currency_of(&r.currency),
                        promo_discount_net: Money::new(r.promo_discount_net.value()),
                    },
                    customer_note: r.customer_note,
                    placed_at: r.placed_at,
                    applied_promo: promo_of(
                        r.promo_code_id,
                        r.promo_code,
                        Numeric::unwrap_opt(r.promo_discount_snapshot),
                        r.promo_free_delivery,
                    ),
                    status_history: events_by.remove(&r.id).unwrap_or_default(),
                    internal_notes: notes_by.remove(&r.id).unwrap_or_default(),
                    previous_status_before_hold: r
                        .previous_status
                        .map(|s| status_of(&s, r.previous_status_reason)),
                    access_key: r
                        .access_key
                        .map(|k| decoded("OrderAccessKey", &k, OrderAccessKey::new(&k))),
                    id: decoded("OrderId", &r.id, OrderId::new(&r.id)),
                }
            })
            .collect()
    }
}

#[async_trait]
impl OrderRepository for PostgresOrderRepository {
    async fn find_by_id(&self, id: &OrderId) -> Option<Order> {
        self.load(Frag::lit(" WHERE id = ") + Frag::bind(id.value().to_string()))
            .await
            .into_iter()
            .next()
    }

    async fn find_by_access_key(&self, key: &OrderAccessKey) -> Option<Order> {
        self.load(Frag::lit(" WHERE access_key = ") + Frag::bind(key.value().to_string()))
            .await
            .into_iter()
            .next()
    }

    async fn search(&self, filter: &OrderFilter) -> Vec<Order> {
        let mut conditions: Vec<Frag<'static>> = Vec::new();
        if !filter.statuses.is_empty() {
            let mut statuses: Vec<String> = filter
                .statuses
                .iter()
                .map(|s| s.name().to_string())
                .collect();
            statuses.sort();
            conditions.push(Frag::lit("status = ANY(") + Frag::bind(statuses) + Frag::lit(")"));
        }
        if let Some(ps) = filter.payment_status {
            conditions.push(Frag::lit("payment_status = ") + Frag::bind(ps.name().to_string()));
        }
        if let Some(cid) = &filter.customer_id {
            conditions.push(Frag::lit("customer_id = ") + Frag::bind(cid.value().to_string()));
        }
        if let Some(q) = search::needle(filter) {
            conditions.push(SqlWhere::contains_any(
                &q,
                &[
                    "order_number",
                    "customer_name",
                    "customer_email",
                    "company_name",
                    "company_reg_no",
                ],
            ));
        }
        self.load(
            SqlWhere::all(conditions)
                + Frag::lit(r#" ORDER BY placed_at DESC, id COLLATE "C" DESC"#),
        )
        .await
    }

    async fn save(&self, order: &Order) {
        let c = &order.customer;
        let b = &order.billing_address;
        let t = &order.totals;
        let promo = order.applied_promo.as_ref();
        let (status, reason) = status_columns(&order.status);
        let previous = order
            .previous_status_before_hold
            .as_ref()
            .map(status_columns);
        let (delivery_kind, pickup_id, courier) = match &order.delivery {
            DeliverySelection::ShopPickup { location_id } => {
                ("ShopPickup", Some(location_id.value().to_string()), None)
            }
            DeliverySelection::Courier {
                service_id,
                shipping_address,
                shipping_fee_net,
                shipping_tax_rate,
            } => (
                "Courier",
                None,
                Some((
                    service_id.value().to_string(),
                    shipping_address.clone(),
                    shipping_fee_net.value(),
                    shipping_tax_rate.value(),
                )),
            ),
        };
        let ship = courier.as_ref().map(|c| &c.1);
        let oid = order.id.value().to_string();
        let lines: Vec<LineData> = order
            .lines
            .iter()
            .map(|l| {
                line_data(
                    &l.line_id,
                    &l.product,
                    l.run_quantity,
                    l.version_count,
                    l.speed,
                    l.copies,
                    l.weight_grams,
                    l.spec_note.clone(),
                    l.production_note.clone(),
                    &l.price,
                    &l.artwork_ids,
                )
            })
            .collect();
        let s = |v: &NonEmptyString| v.value().to_string();
        let so = |v: &Option<NonEmptyString>| v.as_ref().map(|x| x.value().to_string());
        self.db
            .tx(async |conn| {
                sqlx::query(
                    "INSERT INTO ordering.orders
                       (id, order_number, status, status_reason, previous_status, previous_status_reason, placed_at,
                        customer_note, customer_id, customer_segment, customer_name, customer_email, customer_phone,
                        company_name, company_reg_no, company_vat_id, customer_language,
                        billing_street, billing_city, billing_postal_code, billing_country_code,
                        delivery_kind, pickup_location_id, courier_service_id,
                        shipping_street, shipping_city, shipping_postal_code, shipping_country_code,
                        shipping_fee_net, shipping_tax_rate,
                        payment_method, payment_status, payment_reference, payment_confirmed_at,
                        currency, lines_net_total, shipping_net, promo_discount_net, tax_total, grand_total_gross,
                        promo_code_id, promo_code, promo_discount_snapshot, promo_free_delivery, access_key)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19,
                             $20, $21, $22, $23, $24, $25, $26, $27, $28, $29, $30, $31, $32, $33, $34, $35, $36,
                             $37, $38, $39, $40, $41, $42, $43, $44, $45)
                     ON CONFLICT (id) DO UPDATE SET
                       order_number = EXCLUDED.order_number, status = EXCLUDED.status,
                       status_reason = EXCLUDED.status_reason, previous_status = EXCLUDED.previous_status,
                       previous_status_reason = EXCLUDED.previous_status_reason, placed_at = EXCLUDED.placed_at,
                       customer_note = EXCLUDED.customer_note, customer_id = EXCLUDED.customer_id,
                       customer_segment = EXCLUDED.customer_segment, customer_name = EXCLUDED.customer_name,
                       customer_email = EXCLUDED.customer_email, customer_phone = EXCLUDED.customer_phone,
                       company_name = EXCLUDED.company_name, company_reg_no = EXCLUDED.company_reg_no,
                       company_vat_id = EXCLUDED.company_vat_id, customer_language = EXCLUDED.customer_language,
                       billing_street = EXCLUDED.billing_street, billing_city = EXCLUDED.billing_city,
                       billing_postal_code = EXCLUDED.billing_postal_code,
                       billing_country_code = EXCLUDED.billing_country_code,
                       delivery_kind = EXCLUDED.delivery_kind, pickup_location_id = EXCLUDED.pickup_location_id,
                       courier_service_id = EXCLUDED.courier_service_id,
                       shipping_street = EXCLUDED.shipping_street, shipping_city = EXCLUDED.shipping_city,
                       shipping_postal_code = EXCLUDED.shipping_postal_code,
                       shipping_country_code = EXCLUDED.shipping_country_code,
                       shipping_fee_net = EXCLUDED.shipping_fee_net, shipping_tax_rate = EXCLUDED.shipping_tax_rate,
                       payment_method = EXCLUDED.payment_method, payment_status = EXCLUDED.payment_status,
                       payment_reference = EXCLUDED.payment_reference,
                       payment_confirmed_at = EXCLUDED.payment_confirmed_at,
                       currency = EXCLUDED.currency, lines_net_total = EXCLUDED.lines_net_total,
                       shipping_net = EXCLUDED.shipping_net, promo_discount_net = EXCLUDED.promo_discount_net,
                       tax_total = EXCLUDED.tax_total, grand_total_gross = EXCLUDED.grand_total_gross,
                       promo_code_id = EXCLUDED.promo_code_id, promo_code = EXCLUDED.promo_code,
                       promo_discount_snapshot = EXCLUDED.promo_discount_snapshot,
                       promo_free_delivery = EXCLUDED.promo_free_delivery, access_key = EXCLUDED.access_key,
                       updated_at = now()",
                )
                .bind(&oid)
                .bind(order.order_number.value())
                .bind(status)
                .bind(&reason)
                .bind(previous.as_ref().map(|p| p.0))
                .bind(previous.as_ref().and_then(|p| p.1.clone()))
                .bind(order.placed_at)
                .bind(&order.customer_note)
                .bind(c.customer_id.as_ref().map(|x| x.value().to_string()))
                .bind(segment_name(c.segment))
                .bind(s(&c.full_name))
                .bind(c.email.value())
                .bind(so(&c.phone))
                .bind(so(&c.company_name))
                .bind(so(&c.company_reg_no))
                .bind(so(&c.vat_id))
                .bind(c.language.name())
                .bind(s(&b.street))
                .bind(s(&b.city))
                .bind(s(&b.postal_code))
                .bind(s(&b.country_code))
                .bind(delivery_kind)
                .bind(&pickup_id)
                .bind(courier.as_ref().map(|c| c.0.clone()))
                .bind(ship.map(|a| s(&a.street)))
                .bind(ship.map(|a| s(&a.city)))
                .bind(ship.map(|a| s(&a.postal_code)))
                .bind(ship.map(|a| s(&a.country_code)))
                .bind(courier.as_ref().map(|c| Numeric(c.2)))
                .bind(courier.as_ref().map(|c| Numeric(c.3)))
                .bind(order.payment.method.name())
                .bind(order.payment.status.name())
                .bind(&order.payment.external_reference)
                .bind(order.payment.confirmed_at)
                .bind(t.currency.name())
                .bind(Numeric(t.lines_net_total.value()))
                .bind(Numeric(t.shipping_net.value()))
                .bind(Numeric(t.promo_discount_net.value()))
                .bind(Numeric(t.tax_total.value()))
                .bind(Numeric(t.grand_total_gross.value()))
                .bind(promo.map(|p| p.code_id.value().to_string()))
                .bind(promo.map(|p| p.code.value().to_string()))
                .bind(promo.map(|p| Numeric(p.discount_net.value())))
                .bind(promo.map(|p| p.free_delivery))
                .bind(order.access_key.as_ref().map(|k| k.value().to_string()))
                .execute(&mut *conn)
                .await?;

                // Lines are editable by staff until production: replace them wholesale.
                replace_lines(conn, "order_lines", "order_id", &oid, &lines).await?;

                sqlx::query("DELETE FROM ordering.order_internal_notes WHERE order_id = $1")
                    .bind(&oid)
                    .execute(&mut *conn)
                    .await?;
                for (i, n) in order.internal_notes.iter().enumerate() {
                    sqlx::query(
                        "INSERT INTO ordering.order_internal_notes
                           (order_id, position, author_id, author_name, text, created_at)
                         VALUES ($1, $2, $3, $4, $5, $6)",
                    )
                    .bind(&oid)
                    .bind(i as i32)
                    .bind(n.author_id.value())
                    .bind(so(&n.author_name))
                    .bind(n.text.value())
                    .bind(n.created_at)
                    .execute(&mut *conn)
                    .await?;
                }

                // Append only the status events not yet persisted (history is immutable).
                let persisted: i64 = sqlx::query_scalar(
                    "SELECT count(*) FROM ordering.order_status_events WHERE order_id = $1",
                )
                .bind(&oid)
                .fetch_one(&mut *conn)
                .await?;
                for (seq, ev) in order
                    .status_history
                    .iter()
                    .enumerate()
                    .skip(persisted.max(0) as usize)
                {
                    let from = ev.from.as_ref().map(status_columns);
                    let (to, to_reason) = status_columns(&ev.to);
                    let (kind, actor_ref, actor_name) = actor_columns(&ev.actor);
                    sqlx::query(
                        "INSERT INTO ordering.order_status_events
                           (order_id, seq, from_status, from_reason, to_status, to_reason, actor_kind, actor_ref,
                            actor_name, note, occurred_at)
                         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
                         ON CONFLICT (order_id, seq) DO NOTHING",
                    )
                    .bind(&oid)
                    .bind(seq as i32)
                    .bind(from.as_ref().map(|f| f.0))
                    .bind(from.as_ref().and_then(|f| f.1.clone()))
                    .bind(to)
                    .bind(to_reason)
                    .bind(kind)
                    .bind(actor_ref)
                    .bind(actor_name)
                    .bind(&ev.note)
                    .bind(ev.occurred_at)
                    .execute(&mut *conn)
                    .await?;
                }
                Ok(())
            })
            .await
    }
}

// ── Delivery settings ────────────────────────────────────────────────────────

#[derive(sqlx::FromRow)]
struct PickupRow {
    id: String,
    name: Json<LocalizedString>,
    address: Json<LocalizedString>,
    opening_hours: Option<Json<LocalizedString>>,
    is_active: bool,
}

impl PickupRow {
    fn into_domain(self) -> ShopPickupLocation {
        ShopPickupLocation {
            id: decoded(
                "DeliveryOptionId",
                &self.id,
                DeliveryOptionId::new(&self.id),
            ),
            name: self.name.0,
            address: self.address.0,
            opening_hours: self.opening_hours.map(|j| j.0),
            is_active: self.is_active,
        }
    }
}

#[derive(sqlx::FromRow)]
struct CourierRow {
    id: String,
    name: Json<LocalizedString>,
    estimated_delivery: Json<LocalizedString>,
    fee_net: Numeric,
    currency: String,
    tax_rate: Numeric,
    free_shipping_threshold_net: Option<Numeric>,
    max_weight_grams: Option<Numeric>,
    is_active: bool,
}

impl CourierRow {
    fn into_domain(self) -> CourierServiceOption {
        CourierServiceOption {
            id: decoded(
                "DeliveryOptionId",
                &self.id,
                DeliveryOptionId::new(&self.id),
            ),
            name: self.name.0,
            estimated_delivery: self.estimated_delivery.0,
            fee_net: Money::new(self.fee_net.0),
            currency: currency_of(&self.currency),
            tax_rate: decoded("TaxRate", self.tax_rate.0, TaxRate::new(self.tax_rate.0)),
            free_shipping_threshold_net: Numeric::unwrap_opt(self.free_shipping_threshold_net)
                .map(Money::new),
            max_weight_grams: Numeric::unwrap_opt(self.max_weight_grams),
            is_active: self.is_active,
        }
    }
}

#[derive(sqlx::FromRow)]
struct BankAccountRow {
    currency: String,
    iban: String,
    bic: Option<String>,
    account_holder: String,
}

impl BankAccountRow {
    fn into_domain(self) -> (Currency, BankAccountConfig) {
        (
            currency_of(&self.currency),
            BankAccountConfig {
                iban: nes(self.iban),
                bic: nes_opt(self.bic),
                account_holder: nes(self.account_holder),
            },
        )
    }
}

const SELECT_COURIERS: &str = "SELECT id, name, estimated_delivery, fee_net, currency, tax_rate,
        free_shipping_threshold_net, max_weight_grams, is_active
 FROM ordering.courier_options";

const SELECT_BANKS: &str = "SELECT currency, iban, bic, account_holder FROM ordering.bank_accounts";

pub(crate) struct PostgresDeliveryCatalogRepository {
    db: Database,
}

#[async_trait]
impl DeliveryCatalogRepository for PostgresDeliveryCatalogRepository {
    async fn pickup_locations(&self) -> Vec<ShopPickupLocation> {
        let rows: Vec<PickupRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(
                    "SELECT id, name, address, opening_hours, is_active FROM ordering.pickup_locations
                     ORDER BY position",
                )
                .fetch_all(&mut *c)
                .await
            })
            .await;
        rows.into_iter().map(PickupRow::into_domain).collect()
    }

    async fn save_pickup_location(&self, loc: &ShopPickupLocation) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO ordering.pickup_locations (id, name, address, opening_hours, is_active)
                     VALUES ($1, $2, $3, $4, $5)
                     ON CONFLICT (id) DO UPDATE SET
                       name = EXCLUDED.name, address = EXCLUDED.address, opening_hours = EXCLUDED.opening_hours,
                       is_active = EXCLUDED.is_active, updated_at = now()",
                )
                .bind(loc.id.value())
                .bind(Json(&loc.name))
                .bind(Json(&loc.address))
                .bind(loc.opening_hours.as_ref().map(Json))
                .bind(loc.is_active)
                .execute(&mut *c)
                .await
                .map(|_| ())
            })
            .await
    }

    async fn delete_pickup_location(&self, id: &DeliveryOptionId) {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM ordering.pickup_locations WHERE id = $1")
                    .bind(id.value())
                    .execute(&mut *c)
                    .await
                    .map(|_| ())
            })
            .await
    }

    async fn courier_options(&self, currency: Currency) -> Vec<CourierServiceOption> {
        let rows: Vec<CourierRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&format!(
                    "{SELECT_COURIERS} WHERE currency = $1 ORDER BY position"
                ))
                .bind(currency.name())
                .fetch_all(&mut *c)
                .await
            })
            .await;
        rows.into_iter().map(CourierRow::into_domain).collect()
    }

    async fn all_courier_options(&self) -> Vec<CourierServiceOption> {
        let rows: Vec<CourierRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&format!("{SELECT_COURIERS} ORDER BY currency, position"))
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        rows.into_iter().map(CourierRow::into_domain).collect()
    }

    async fn save_courier_option(&self, o: &CourierServiceOption) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO ordering.courier_options
                       (currency, id, name, estimated_delivery, fee_net, tax_rate, free_shipping_threshold_net,
                        max_weight_grams, is_active)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                     ON CONFLICT (currency, id) DO UPDATE SET
                       name = EXCLUDED.name, estimated_delivery = EXCLUDED.estimated_delivery,
                       fee_net = EXCLUDED.fee_net, tax_rate = EXCLUDED.tax_rate,
                       free_shipping_threshold_net = EXCLUDED.free_shipping_threshold_net,
                       max_weight_grams = EXCLUDED.max_weight_grams, is_active = EXCLUDED.is_active,
                       updated_at = now()",
                )
                .bind(o.currency.name())
                .bind(o.id.value())
                .bind(Json(&o.name))
                .bind(Json(&o.estimated_delivery))
                .bind(Numeric(o.fee_net.value()))
                .bind(Numeric(o.tax_rate.value()))
                .bind(o.free_shipping_threshold_net.map(|m| Numeric(m.value())))
                .bind(o.max_weight_grams.map(Numeric))
                .bind(o.is_active)
                .execute(&mut *c)
                .await
                .map(|_| ())
            })
            .await
    }

    async fn delete_courier_option(&self, id: &DeliveryOptionId, currency: Currency) {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM ordering.courier_options WHERE currency = $1 AND id = $2")
                    .bind(currency.name())
                    .bind(id.value())
                    .execute(&mut *c)
                    .await
                    .map(|_| ())
            })
            .await
    }

    async fn bank_account(&self, currency: Currency) -> Option<BankAccountConfig> {
        let row: Option<BankAccountRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&format!("{SELECT_BANKS} WHERE currency = $1"))
                    .bind(currency.name())
                    .fetch_optional(&mut *c)
                    .await
            })
            .await;
        row.map(|r| r.into_domain().1)
    }

    async fn all_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig> {
        let rows: Vec<BankAccountRow> = self
            .db
            .run(async |c| sqlx::query_as(SELECT_BANKS).fetch_all(&mut *c).await)
            .await;
        rows.into_iter().map(BankAccountRow::into_domain).collect()
    }

    async fn save_bank_account(&self, currency: Currency, config: &BankAccountConfig) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO ordering.bank_accounts (currency, iban, bic, account_holder)
                     VALUES ($1, $2, $3, $4)
                     ON CONFLICT (currency) DO UPDATE SET
                       iban = EXCLUDED.iban, bic = EXCLUDED.bic, account_holder = EXCLUDED.account_holder,
                       updated_at = now()",
                )
                .bind(currency.name())
                .bind(config.iban.value())
                .bind(config.bic.as_ref().map(|b| b.value().to_string()))
                .bind(config.account_holder.value())
                .execute(&mut *c)
                .await
                .map(|_| ())
            })
            .await
    }
}
