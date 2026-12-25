//! Shared helpers of the full-graph specs: port of `ShowcaseTestEnv` (runtime + pinned clock), `UploadFixtures`
//! and the test-only `DomainBridges` of `apps/runtime/showcase/src/test/scala/mpbuilder/sample/`.

#![allow(dead_code, clippy::result_large_err)]

use std::future::Future;

use mp_artwork::{
    ColorSpace, FileUpload, PartNumber, PreflightRequirement, ReceivedUpload, UploadId,
    UploadParts, UploadProgress, UploadPurpose, UploadTarget, UploadTicket,
};
use mp_backoffice::{BackofficeError, BackofficeFacade};
use mp_catalog::{
    ConfigureProductCmd, ConfiguredProduct, FinishType, ImpositionResult, PrintingProcessType,
};
use mp_identity::SessionToken;
use mp_manufacturing::{
    ComponentPrintJob, FinishingOperation, PrintStationKind, ProductionComponentSpec,
    ProductionSpec,
};
use mp_shared::time::Instant;
use mp_shared::{
    ByteSize, ByteStream, ComponentKey, EmailAddress, Language, ManualClock, ManufacturingSpeed,
    NonEmptyString, NonEmptyVec, NonNegativeMm, OrderId, blob::stream_of,
};
use mp_storefront::{ArtworkUploadPayload, StorefrontError, StorefrontFacade};
use mp_wiring::{SampleShowcaseRuntime, ShowcaseOptions, ShowcaseRuntime};

// ── Runtime & clock (ShowcaseTestEnv) ─────────────────────────────────────────

/// `provideRuntime(useSheetCzk = true, seedSampleOrders)`: a fresh in-memory runtime.
pub async fn runtime(seed_sample_orders: bool) -> ShowcaseRuntime {
    SampleShowcaseRuntime::make(ShowcaseOptions {
        seed_sample_orders,
        ..ShowcaseOptions::default()
    })
    .await
}

pub fn instant(s: &str) -> Instant {
    s.parse().expect("ISO instant")
}

/// `.atTime(instant)`: runs `fut` (runtime creation included) with the wall clock pinned to `at`.
pub async fn at_time<F: Future>(at: &str, fut: F) -> F::Output {
    ManualClock::new(instant(at)).scope(fut).await
}

pub fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}

pub fn email(s: &str) -> EmailAddress {
    EmailAddress::unchecked(s)
}

pub fn addr(street: &str, city: &str, postal_code: &str, country_code: &str) -> mp_shared::Address {
    mp_shared::Address {
        street: nes(street),
        city: nes(city),
        postal_code: nes(postal_code),
        country_code: nes(country_code),
    }
}

// ── UploadFixtures ────────────────────────────────────────────────────────────

pub fn pdf() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(2000)).into_bytes()
}

pub fn svg_preview() -> Vec<u8> {
    br#"<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>"#.to_vec()
}

pub fn html() -> Vec<u8> {
    b"<html><script>alert(1)</script></html>".to_vec()
}

pub fn size_of(bytes: &[u8]) -> ByteSize {
    ByteSize::from_bytes(bytes.len() as i64)
}

/// Sends `bytes` as the consecutive parts `ticket` asks for, through `send`; the upload once the last part
/// completed it.
pub async fn send_parts<E>(
    ticket: &UploadTicket,
    bytes: &[u8],
    mut send: impl AsyncFnMut(PartNumber, ByteStream) -> Result<UploadProgress, E>,
) -> Result<ReceivedUpload, E> {
    let UploadTarget::ThroughApi { part_size } = &ticket.target else {
        panic!("not a through-API upload")
    };
    let parts = UploadParts::new(ticket.size, *part_size);
    let mut last = None;
    for part in parts.all() {
        let offset = parts.offset_of(part) as usize;
        let end = (offset + part_size.to_bytes() as usize).min(bytes.len());
        last = Some(send(part, stream_of(bytes[offset..end].to_vec())).await?);
    }
    Ok(completed(last.expect("at least one part")))
}

/// The upload a final part completed.
pub fn completed(progress: UploadProgress) -> ReceivedUpload {
    match progress {
        UploadProgress::Complete { upload } => upload,
        other => panic!("upload not complete: {other:?}"),
    }
}

/// Stages `bytes` as the session shopper's upload (begin, then send through the API).
pub async fn stage(
    sf: &dyn StorefrontFacade,
    token: &SessionToken,
    bytes: &[u8],
    purpose: UploadPurpose,
    file_name: &str,
) -> Result<UploadId, StorefrontError> {
    let ticket = sf
        .begin_upload(token, purpose, nes(file_name), size_of(bytes))
        .await?;
    let received = send_parts(&ticket, bytes, async |part, body| {
        sf.receive_upload(token, &ticket.id, part, body).await
    })
    .await?;
    Ok(received.id)
}

/// `stage(sf, token)` with the defaults: the PDF, as an original, `flyer.pdf`.
pub async fn stage_pdf(
    sf: &dyn StorefrontFacade,
    token: &SessionToken,
    file_name: &str,
) -> Result<UploadId, StorefrontError> {
    stage(sf, token, &pdf(), UploadPurpose::Original, file_name).await
}

/// A payload claiming a freshly staged PDF of the session shopper (Scala default `pageCount = Some(2)`).
pub async fn pdf_payload(
    sf: &dyn StorefrontFacade,
    token: &SessionToken,
    file_name: &str,
    page_count: Option<i32>,
) -> Result<ArtworkUploadPayload, StorefrontError> {
    let id = stage_pdf(sf, token, file_name).await?;
    Ok(ArtworkUploadPayload {
        page_count,
        ..ArtworkUploadPayload::new(FileUpload::new(id))
    })
}

/// Stages `bytes` as the calling staff member's upload.
pub async fn stage_staff(
    bo: &dyn BackofficeFacade,
    token: &SessionToken,
    bytes: &[u8],
    purpose: UploadPurpose,
    file_name: &str,
) -> Result<UploadId, BackofficeError> {
    let ticket = bo
        .begin_upload(token, purpose, nes(file_name), size_of(bytes))
        .await?;
    let received = send_parts(&ticket, bytes, async |part, body| {
        bo.receive_upload(token, &ticket.id, part, body).await
    })
    .await?;
    Ok(received.id)
}

// ── DomainBridges (the parts not in StorefrontTranslators) ────────────────────

/// `DomainBridges.toPreflightRequirement`: an automated requirement for a printable component.
pub fn to_preflight_requirement(
    product: &ConfiguredProduct,
    component_key: &ComponentKey,
) -> Option<PreflightRequirement> {
    let comp = product
        .components
        .iter()
        .find(|c| &c.key == component_key)?;
    let ps = comp.print.as_ref()?;
    let is_large_format = ps.printing_method.process_type.is_large_format_inkjet();
    let bleed = product
        .specs
        .bleed
        .unwrap_or_else(|| mp_storefront::translators::default_bleed(product));
    let min_dpi = if is_large_format { 150 } else { 300 };
    let sides = if ps.ink.is_double_sided() { 2 } else { 1 };
    let expected_pages = match &product.specs.binding {
        Some(b) if *component_key == ComponentKey::body() => {
            let cover_pages = if b.self_cover { 0 } else { 4 };
            Some(std::cmp::max(1, b.total_pages - cover_pages))
        }
        _ => Some(sides),
    };
    let allowed = if !ps.ink.all_special_inks().is_empty() {
        [
            ColorSpace::CMYK,
            ColorSpace::CMYKWithSpot,
            ColorSpace::SpotPantone,
        ]
    } else {
        [
            ColorSpace::CMYK,
            ColorSpace::Grayscale,
            ColorSpace::CMYKWithSpot,
        ]
    };
    Some(PreflightRequirement {
        expected_trim_size: comp.geometry.finished_size,
        dimension_tolerance_mm: NonNegativeMm::unchecked_int(1),
        required_bleed: bleed,
        min_resolution_dpi: min_dpi,
        expected_page_count: expected_pages,
        allowed_color_spaces: allowed.into_iter().collect(),
        require_embedded_fonts: true,
    })
}

/// `DomainBridges.toFinishingOperation`.
pub fn to_finishing_operation(finish_type: FinishType) -> Option<FinishingOperation> {
    mp_storefront::translators::to_finishing_operation(finish_type)
}

/// `DomainBridges.toProductionSpec`: a configured product + order reference as a manufacturing `ProductionSpec`.
pub fn to_production_spec(
    order_id: OrderId,
    order_line_index: i32,
    product: &ConfiguredProduct,
    speed: ManufacturingSpeed,
) -> ProductionSpec {
    let lang = Language::En;
    let components = product.components.clone().map(|comp| {
        let print_job = comp.print.as_ref().map(|ps| {
            use PrintingProcessType as P;
            let station_kind = match ps.printing_method.process_type {
                P::Digital => PrintStationKind::Digital,
                P::Offset => PrintStationKind::Offset,
                P::Letterpress => PrintStationKind::Letterpress,
                P::ScreenPrint => PrintStationKind::ScreenPrint,
                P::DTG => PrintStationKind::DTG,
                P::Sublimation => PrintStationKind::Sublimation,
                P::HeatTransfer => PrintStationKind::DTG,
                P::UVCurableInkjet | P::LatexInkjet | P::SolventInkjet => {
                    PrintStationKind::LargeFormatInkjet
                }
            };
            let (sheets_to_print, needs_cut) = match &comp.geometry.imposition {
                ImpositionResult::SheetImposition {
                    pieces_per_sheet,
                    sheets_needed,
                    ..
                } => (*sheets_needed, *pieces_per_sheet > 1),
                ImpositionResult::RollImposition { .. } => (comp.geometry.total_flat_units, false),
                ImpositionResult::DiscreteUnit { total_units } => (*total_units, false),
            };
            ComponentPrintJob {
                station_kind,
                ink_notation: ps.ink.notation(),
                sheets_to_print,
                requires_guillotine_cut: needs_cut,
            }
        });
        let mut ops: Vec<FinishingOperation> = Vec::new();
        for op in comp
            .finishes
            .iter()
            .filter_map(|sf| to_finishing_operation(sf.finish_type()))
        {
            if !ops.contains(&op) {
                ops.push(op);
            }
        }
        ProductionComponentSpec {
            key: comp.key.clone(),
            material_name: comp.material.name.get(lang).to_string(),
            print_job,
            finishing_operations: ops,
        }
    });
    ProductionSpec {
        order_id,
        order_line_index,
        category_id: product.category_id.clone(),
        product_label: product.category_name.get(lang).to_string(),
        quantity: product.specs.quantity,
        speed,
        components,
        has_folding: product.specs.dimensions.fold_type_opt().is_some(),
        binding_label: product
            .specs
            .binding
            .as_ref()
            .map(|b| format!("{} ({}pp)", b.method.name(), b.total_pages)),
        customer_instructions: None,
    }
}

/// A `ConfigureProductCmd` built from the preset of `category_id` named `preset_id` (or the first one).
pub fn preset_cmd(
    catalog: &mp_catalog::ProductCatalog,
    category_id: &mp_shared::CategoryId,
    preset_id: Option<&str>,
    config_id: &str,
) -> ConfigureProductCmd {
    let cat = &catalog.categories[category_id];
    let preset = match preset_id {
        Some(id) => cat
            .presets
            .iter()
            .find(|p| p.id.value() == id)
            .unwrap_or_else(|| panic!("preset {id}")),
        None => cat.presets.first().expect("presets"),
    };
    mp_storefront::translators::preset_to_configure_cmd(
        mp_catalog::ConfigurationId::unchecked(config_id),
        cat.id.clone(),
        preset,
        None,
    )
}

/// `NonEmptyVec::from_vec(...).unwrap()`.
pub fn nev<T>(v: Vec<T>) -> NonEmptyVec<T> {
    NonEmptyVec::from_vec(v).expect("non-empty")
}
