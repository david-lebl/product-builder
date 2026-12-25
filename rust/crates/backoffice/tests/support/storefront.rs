//! The state the **storefront** exchanges of the recorded scenario left behind for the backoffice ones, re-created
//! directly on the context services (the storefront BFF is a separate crate): orders placed at checkout, customer
//! artwork uploads and revisions, production notes, guest-order linking, address changes, promo redemptions, the
//! Design Studio design → snapshot → queued manufacturing PDF of the sticker order. Every effect mirrors what
//! Scala `StorefrontFacadeLive` does for that call, with the inputs (and the ids it drew) read from the recorded
//! storefront transcript, at the recorded time.

use mp_artwork::{
    ArtworkOwner, ArtworkSource, ArtworkSubmissionView, BeginUploadCmd, ColorSpace,
    ExtractedFileSpecs, FileUpload, PartNumber, PreflightRequirement, UploadArtworkCmd, UploadId,
    UploadOwner, UploadParts, UploadPurpose, UploadRevisionCmd, Uploader,
};
use mp_customers::{CustomerActor, UpdateCustomerAddressesCmd};
use mp_design::{
    CreateDesignCmd, CreateSnapshotCmd, DesignAssetArea, DesignDocument, GenerateProductionPdfCmd,
    ProductionOutputId, ProductionProfiles, RegisterDesignAssetCmd, SaveDesignCmd,
};
use mp_identity::SessionToken;
use mp_ordering::{
    OrderAccessKey, OrderActor, OrderLineId, OrderView, PaymentMethod, PlaceOrderCmd,
    side_ink_snapshot::SpecialInk,
};
use mp_shared::{
    Address, ArtworkId, ByteSize, ComponentKey, CustomerId, DesignId, DesignSnapshotId,
    Dimension2D, EmailAddress, GuestId, NonEmptyString, NonNegativeMm, OrderId, Shopper,
};
use serde_json::Value;

use super::{Aliases, Runtime, bo, decode, files, part_size, sf};

pub const JAN: &str = "cust-print-shop-pro";

pub fn jan() -> Shopper {
    Shopper::Customer {
        customer_id: CustomerId::unchecked(JAN),
    }
}

fn guest(name: &str) -> Shopper {
    Shopper::Guest {
        guest_id: GuestId::unchecked(name),
    }
}

/// Global position (0-based, = seconds after `START`) of storefront exchange `k` in the recorded scenario.
pub fn sf_global(k: usize) -> i64 {
    let bo_before = match k {
        ..=111 => 0,
        112..=125 => 1,
        126..=131 => 2,
        132..=167 => 3,
        168 => 11,
        169..=171 => 23,
        172 => 40,
        _ => 161,
    };
    (k - 1 + bo_before) as i64
}

/// Global position of backoffice exchange `n` (the raw checks from 162 on mutate nothing; their time is approximate).
pub fn bo_global(n: usize) -> i64 {
    let sf_before = match n {
        1 => 111,
        2 => 125,
        3 => 131,
        4..=11 => 167,
        12..=23 => 168,
        24..=40 => 171,
        41..=161 => 172,
        _ => 181,
    };
    (n - 1 + sf_before) as i64
}

/// The storefront exchanges with a backoffice-visible effect.
pub const EFFECTS: &[usize] = &[
    28, 54, 64, 66, 68, 78, 79, 84, 113, 121, 122, 136, 137, 141, 144, 148, 151, 162, 166, 167,
    171, 172,
];

/// Mutable replay state shared with the backoffice replay.
#[derive(Default)]
pub struct State {
    pub aliases: Aliases,
    /// Jan's customer session (the scenario's `custTok`).
    pub customer_token: Option<SessionToken>,
}

/// Stages the upload announced by storefront exchange `k_begin` (and sent by the following part exchanges) for
/// `owner`, learning the alias of its random id.
async fn stage(
    rt: &Runtime,
    st: &mut State,
    k_begin: usize,
    owner: &Shopper,
    uploader: Uploader,
) -> UploadId {
    let t = sf(k_begin);
    let req = &t["requestBody"];
    let size = req["sizeBytes"].as_u64().unwrap() as usize;
    let ticket = rt
        .artwork
        .begin_upload(BeginUploadCmd {
            owner: UploadOwner::shopper(owner.clone()),
            purpose: decode::<UploadPurpose>(&req["purpose"]),
            file_name: decode::<NonEmptyString>(&req["fileName"]),
            size: ByteSize::bytes(size as i64),
            uploader,
        })
        .await
        .expect("begin upload");
    st.aliases.learn(
        ticket.id.value(),
        t["responseBody"]["uploadId"].as_str().unwrap(),
    );
    let bytes = files::of_size(size);
    let parts = UploadParts::new(ticket.size, part_size());
    for part in parts.all() {
        let offset = parts.offset_of(part) as usize;
        let len = parts.size_of(part).unwrap().to_bytes() as usize;
        rt.artwork
            .receive_upload(
                &ticket.id,
                &UploadOwner::shopper(owner.clone()),
                part,
                mp_shared::blob::stream_of(bytes[offset..offset + len].to_vec()),
            )
            .await
            .expect("receive part");
    }
    let _ = PartNumber::FIRST;
    ticket.id
}

/// `ArtworkUploadPayload.file` with recorded upload ids translated to this run's.
fn payload_file(st: &State, payload: &Value) -> FileUpload {
    let id = |v: &Value| UploadId::unchecked(st.aliases.actual_of(v.as_str().unwrap()));
    FileUpload {
        original: id(&payload["file"]["original"]),
        preview: payload["file"].get("preview").map(id),
    }
}

/// `ArtworkUploadPayload.extractedSpecs(trimSize, pageCount)`.
fn extracted_specs(payload: &Value, trim_size: Dimension2D, page_count: i32) -> ExtractedFileSpecs {
    ExtractedFileSpecs {
        resolution_dpi: payload
            .get("resolutionDpi")
            .and_then(Value::as_i64)
            .unwrap_or(300) as i32,
        trim_size,
        bleed: NonNegativeMm::unchecked_int(
            payload
                .get("bleedMm")
                .and_then(Value::as_i64)
                .unwrap_or(3)
                .max(0) as i32,
        ),
        color_space: payload
            .get("colorSpace")
            .map(decode::<ColorSpace>)
            .unwrap_or(ColorSpace::CMYK),
        page_count,
        fonts_embedded: payload
            .get("fontsEmbedded")
            .and_then(Value::as_bool)
            .unwrap_or(true),
        has_unflattened_transparency: payload
            .get("hasUnflattenedTransparency")
            .and_then(Value::as_bool)
            .unwrap_or(false),
    }
}

fn page_count_of(payload: &Value) -> Option<i32> {
    payload
        .get("pageCount")
        .and_then(Value::as_i64)
        .map(|n| n as i32)
}

fn trim_override(payload: &Value) -> Option<Dimension2D> {
    payload.get("trimSizeOverride").map(decode)
}

/// Scala `StorefrontFacadeLive.buildPreflightRequirement`.
fn requirement(
    trim: Dimension2D,
    pages: Option<i32>,
    bleed: Option<NonNegativeMm>,
) -> PreflightRequirement {
    let limit = rust_decimal::Decimal::from(400);
    let large = trim.width.value() >= limit || trim.height.value() >= limit;
    let mut req = PreflightRequirement::new(trim, bleed.unwrap_or(NonNegativeMm::unchecked_int(3)));
    req.min_resolution_dpi = if large { 150 } else { 300 };
    req.expected_page_count = pages;
    req
}

fn check_artwork(k: usize, view: &ArtworkSubmissionView) {
    assert_eq!(
        view.id.value(),
        sf(k)["responseBody"]["id"].as_str().unwrap(),
        "storefront {k}: artwork id"
    );
}

/// Scala `placeOrder` part of `submitCheckout`, from the recorded confirmation: returns the placed order.
async fn place_order(rt: &Runtime, st: &mut State, k: usize) -> OrderView {
    let recorded = &sf(k)["responseBody"]["order"];
    let view: OrderView = decode(recorded);
    let cmd = PlaceOrderCmd {
        order_id: view.id.clone(),
        order_number: view.order_number.clone(),
        customer: view.customer.clone(),
        billing_address: view.billing_address.clone(),
        delivery: view.delivery.clone(),
        payment_method: view.payment.method,
        invoice_approved: view.payment.method == PaymentMethod::InvoiceOnAccount,
        lines: view.lines.clone(),
        customer_note: view.customer_note.clone(),
        applied_promo: view.applied_promo.clone(),
    };
    let placed = rt
        .ordering
        .orders
        .place_order(cmd)
        .await
        .expect("place order");
    if let (Some(actual), Some(rec)) = (&placed.access_key, &view.access_key) {
        st.aliases.learn(actual.value(), rec.value());
    }
    if let Some(p) = &view.applied_promo {
        rt.pricing
            .redeem_promo_code(&p.code_id)
            .await
            .expect("redeem promo");
    }
    placed
}

/// Applies the backoffice-visible effect of storefront exchange `k` (see [`EFFECTS`]).
pub async fn apply(rt: &Runtime, st: &mut State, k: usize) {
    let t = sf(k);
    let req = &t["requestBody"];
    match k {
        // Jan signs in (the scenario's customer token)
        28 => {
            let session = rt
                .identity
                .login_with_password(
                    &EmailAddress::new("jan@printshoppro.cz").unwrap(),
                    &NonEmptyString::new("demo1234").unwrap(),
                )
                .await
                .expect("Jan signs in");
            st.customer_token = Some(session.token);
        }
        54 | 64 | 66 | 113 | 137 | 171 | 172 => {
            place_order(rt, st, k).await;
        }
        // updateMyAddresses
        68 => {
            let c = rt
                .customers
                .get_by_id(&CustomerId::unchecked(JAN))
                .await
                .unwrap();
            let actor = CustomerActor::CustomerSelf {
                customer_id: c.id.clone(),
                name: NonEmptyString::new(format!(
                    "{} {}",
                    c.contact.first_name.value(),
                    c.contact.last_name.value()
                ))
                .unwrap(),
            };
            rt.customers
                .update_addresses(UpdateCustomerAddressesCmd {
                    id: c.id.clone(),
                    billing_address: decode::<Address>(&req["billingAddress"]),
                    shipping_addresses: decode::<Vec<Address>>(&req["shippingAddresses"]),
                    default_shipping_index: req["defaultShippingIndex"].as_i64().map(|n| n as i32),
                    actor,
                })
                .await
                .expect("update addresses");
        }
        // reuploadOrderArtwork (Mine) on a seeded order
        78 => {
            stage(rt, st, 74, &jan(), Uploader::B2b).await;
            revise(
                rt,
                st,
                k,
                &OrderId::unchecked("ord-seed-0902"),
                "art-seed-0902",
                &jan(),
                Uploader::B2b,
            )
            .await;
        }
        136 => {
            let g = guest("guest-sf-114");
            stage(rt, st, 132, &g, Uploader::Standard).await;
            revise(
                rt,
                st,
                k,
                &OrderId::unchecked("ord-42"),
                "art-44",
                &g,
                Uploader::Standard,
            )
            .await;
        }
        // updateOrderLineProductionNote
        79 | 122 => {
            let order_id = if k == 79 { "ord-31" } else { "ord-42" };
            let order = rt
                .ordering
                .orders
                .get_order(&OrderId::unchecked(order_id))
                .await
                .unwrap();
            let line_id = if k == 79 { "line-20" } else { "line-41" };
            let actor = OrderActor::Customer {
                customer_id: order.customer.customer_id.clone(),
                name: order.customer.full_name.clone(),
            };
            rt.ordering
                .orders
                .update_line_production_note(
                    &order.id,
                    &OrderLineId::unchecked(line_id),
                    req["note"].as_str().map(str::to_string),
                    actor,
                )
                .await
                .expect("production note");
        }
        // uploadOrderLineArtwork (new artwork)
        84 | 121 => {
            let (order_id, owner, uploader, k_begin) = if k == 84 {
                ("ord-31", jan(), Uploader::B2b, 80)
            } else {
                ("ord-42", guest("guest-sf-114"), Uploader::Standard, 117)
            };
            stage(rt, st, k_begin, &owner, uploader).await;
            let order = rt
                .ordering
                .orders
                .get_order(&OrderId::unchecked(order_id))
                .await
                .unwrap();
            let line_index = req["lineIndex"].as_i64().unwrap() as i32;
            let key: ComponentKey = decode(&req["componentKey"]);
            let payload = &req["payload"];
            let line = &order.lines[line_index as usize];
            let comp = line.product.component(&key);
            let exp_pages = line.product.expected_artwork_pages(&key);
            let trim = trim_override(payload).unwrap_or(comp.finished_size);
            let pages = page_count_of(payload).unwrap_or(exp_pages);
            let view = rt
                .artwork
                .upload(UploadArtworkCmd {
                    artwork_id: decode(&t["responseBody"]["id"]),
                    owner: ArtworkOwner::order_line(order.id.clone(), line_index),
                    component_key: key.clone(),
                    file: payload_file(st, payload),
                    extracted_specs: extracted_specs(payload, trim, pages),
                    requirement: Some(requirement(
                        comp.finished_size,
                        Some(exp_pages),
                        Some(line.product.bleed()),
                    )),
                    uploader,
                    uploaded_by: UploadOwner::shopper(owner),
                    version_index: 1,
                    source: ArtworkSource::default(),
                })
                .await
                .expect("upload order-line artwork");
            check_artwork(k, &view);
            rt.ordering
                .orders
                .attach_artwork(&order.id, line_index, key, view.id.clone())
                .await
                .expect("attach artwork");
        }
        // linkGuestOrderToAccount
        141 => {
            let recorded_key = t["requestHeaders"]["X-Order-Key"].as_str().unwrap();
            let key = OrderAccessKey::unchecked(st.aliases.actual_of(recorded_key));
            let c = rt
                .customers
                .get_by_id(&CustomerId::unchecked(JAN))
                .await
                .unwrap();
            let actor = OrderActor::Customer {
                customer_id: Some(c.id.clone()),
                name: NonEmptyString::new(format!(
                    "{} {}",
                    c.contact.first_name.value(),
                    c.contact.last_name.value()
                ))
                .unwrap(),
            };
            rt.ordering
                .orders
                .link_guest_order_to_customer(&key, &c.id, actor)
                .await
                .expect("link guest order");
        }
        // createDesign (guest)
        144 => {
            rt.design
                .designs
                .create(CreateDesignCmd {
                    id: decode(&req["id"]),
                    owner: guest("guest-sf-143"),
                    name: req["name"].as_str().unwrap().to_string(),
                    document: decode::<DesignDocument>(&req["document"]),
                })
                .await
                .expect("create design");
        }
        // registerDesignAsset
        148 => {
            let g = guest("guest-sf-143");
            let upload = stage(rt, st, 146, &g, Uploader::Standard).await;
            let (file_name, stored) = rt
                .artwork
                .claim_design_asset_upload(
                    &upload,
                    &UploadOwner::shopper(g.clone()),
                    &DesignAssetArea::asset_key,
                )
                .await
                .expect("claim design asset");
            rt.design
                .designs
                .register_asset(RegisterDesignAssetCmd {
                    owner: g,
                    file_name,
                    storage_key: stored.key,
                    format: stored.format,
                    size: stored.size,
                    sha256: stored.sha256,
                    pixel_width: req["pixelWidth"].as_i64().unwrap() as i32,
                    pixel_height: req["pixelHeight"].as_i64().unwrap() as i32,
                })
                .await
                .expect("register asset");
        }
        // sign-in of the design guest: designs & drafts move to Jan
        151 => {
            let g = guest("guest-sf-143");
            rt.design.designs.transfer_designs(&g, &jan()).await;
            rt.artwork.transfer_drafts(&g, &jan()).await;
        }
        // uploadDraftArtwork (Design Studio preview)
        162 => {
            stage(rt, st, 160, &jan(), Uploader::B2b).await;
            let payload = &req["payload"];
            let expected: Dimension2D = decode(&req["expectedTrimSize"]);
            let expected_pages = req
                .get("expectedPageCount")
                .and_then(Value::as_i64)
                .map(|n| n as i32);
            let trim = trim_override(payload).unwrap_or(expected);
            let pages = page_count_of(payload).or(expected_pages).unwrap_or(1);
            let source = match payload.get("designId") {
                Some(d) => ArtworkSource::DesignStudio {
                    design_id: decode::<DesignId>(d),
                    snapshot_id: None,
                },
                None => ArtworkSource::default(),
            };
            let view = rt
                .artwork
                .upload(UploadArtworkCmd {
                    artwork_id: decode(&t["responseBody"]["id"]),
                    owner: ArtworkOwner::draft(jan()),
                    component_key: decode(&req["componentKey"]),
                    file: payload_file(st, payload),
                    extracted_specs: extracted_specs(payload, trim, pages),
                    requirement: Some(requirement(expected, expected_pages, None)),
                    uploader: Uploader::B2b,
                    uploaded_by: UploadOwner::shopper(jan()),
                    version_index: 1,
                    source,
                })
                .await
                .expect("draft artwork");
            check_artwork(k, &view);
        }
        // saveDesign
        166 => {
            rt.design
                .designs
                .save(SaveDesignCmd {
                    id: DesignId::unchecked("design-e2e-sticker"),
                    requester: jan(),
                    expected_revision: req["expectedRevision"].as_i64().unwrap(),
                    name: req["name"].as_str().unwrap().to_string(),
                    document: decode::<DesignDocument>(&req["document"]),
                })
                .await
                .expect("save design");
        }
        // submitCheckout of the Design Studio sticker: order + artwork claimed + snapshot + queued PDF
        167 => {
            let order = place_order(rt, st, k).await;
            let snapshot_id: DesignSnapshotId = decode(&bo(5)["responseBody"][0]["id"]);
            let output_id: ProductionOutputId = decode(&bo(6)["responseBody"][0]["id"]);
            for (line_idx, line) in order.lines.iter().enumerate() {
                for (key, art_id) in &line.artwork_ids {
                    let art = rt.artwork.get_by_id(art_id).await.unwrap();
                    rt.artwork
                        .reassign_owner(
                            art_id,
                            ArtworkOwner::order_line(order.id.clone(), line_idx as i32),
                        )
                        .await
                        .expect("reassign");
                    if let ArtworkSource::DesignStudio { design_id, .. } = &art.source {
                        let snap = rt
                            .design
                            .designs
                            .create_snapshot(CreateSnapshotCmd {
                                snapshot_id: snapshot_id.clone(),
                                design_id: design_id.clone(),
                                requester: jan(),
                                order_id: order.id.clone(),
                                line_index: line_idx as i32,
                                component_key: key.clone(),
                                artwork_id: art_id.clone(),
                            })
                            .await
                            .expect("snapshot");
                        rt.artwork
                            .attach_design_snapshot(art_id, &snap.id)
                            .await
                            .expect("attach snapshot");
                        let has_white = line.product.component(key).ink.as_ref().is_some_and(|i| {
                            i.front.special_inks.contains(&SpecialInk::White)
                                || i.back.special_inks.contains(&SpecialInk::White)
                        });
                        rt.design
                            .production
                            .enqueue(GenerateProductionPdfCmd {
                                output_id: output_id.clone(),
                                snapshot_id: snap.id.clone(),
                                profile_id: ProductionProfiles::recommend_for(&snap.document).id,
                                requested_by: None,
                                include_white_underprint: has_white,
                            })
                            .await
                            .expect("enqueue");
                    }
                }
            }
        }
        _ => panic!("no storefront effect for exchange {k}"),
    }
}

/// Scala `reviseOrderArtwork`: a customer's new revision of an order artwork.
async fn revise(
    rt: &Runtime,
    st: &mut State,
    k: usize,
    order_id: &OrderId,
    artwork_id: &str,
    owner: &Shopper,
    uploader: Uploader,
) {
    let payload = &sf(k)["requestBody"];
    let order = rt.ordering.orders.get_order(order_id).await.unwrap();
    let existing = rt
        .artwork
        .get_by_id(&ArtworkId::unchecked(artwork_id))
        .await
        .unwrap();
    let line = match &existing.owner {
        ArtworkOwner::OrderLineRef { line_index, .. } => order.lines.get(*line_index as usize),
        _ => None,
    };
    let exp_trim = line
        .map(|l| l.product.component(&existing.component_key).finished_size)
        .unwrap_or(existing.latest_revision.extracted_specs.trim_size);
    let trim = trim_override(payload).unwrap_or(exp_trim);
    let latest_pages = existing.latest_revision.extracted_specs.page_count;
    let pages = page_count_of(payload).unwrap_or(latest_pages);
    let view = rt
        .artwork
        .upload_revision(UploadRevisionCmd {
            artwork_id: existing.id.clone(),
            file: payload_file(st, payload),
            extracted_specs: extracted_specs(payload, trim, pages),
            requirement: Some(requirement(
                exp_trim,
                Some(latest_pages),
                line.map(|l| l.product.bleed()),
            )),
            uploader,
            uploaded_by: UploadOwner::shopper(owner.clone()),
        })
        .await
        .expect("revision");
    check_artwork(k, &view);
}
