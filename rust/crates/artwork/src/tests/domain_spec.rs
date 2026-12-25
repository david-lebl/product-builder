//! Port of `modules/artwork/01-c-core/src/test/scala/mpbuilder/artwork/ArtworkDomainSpec.scala`.

use std::collections::BTreeMap;
use std::panic::AssertUnwindSafe;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use chrono::DateTime;
use futures::FutureExt;
use futures::future::BoxFuture;
use pretty_assertions::assert_eq;

use mp_shared::blob::{collect, stream_of};
use mp_shared::time::{self, Instant};
use mp_shared::{
    ArtworkId, BlobContent, BlobError, BlobInfo, BlobKey, BlobStorage, ByteSize, ByteStream,
    ComponentKey, ContentRejection, CustomerId, Dimension2D, DirectUploads, EmployeeId, EventBus,
    FileFormat, GuestId, InMemoryBlobStorage, MediaType, NonEmptyString, NonNegativeMm, OrderId,
    PresignedRequest, Sha256, Shopper, TransferMethod, VerifiedContent,
};

use crate::core::live::ArtworkServiceLive;
use crate::core::preflight;
use crate::core::staged::{InMemoryStagedUploads, StagedUploadRepository, StagedUploadState};
use crate::core::submission::{ArtworkRepository, ArtworkSubmission};
use crate::*;

fn now0() -> Instant {
    "2026-03-10T10:00:00Z".parse().unwrap()
}

fn a5_req() -> PreflightRequirement {
    PreflightRequirement {
        expected_page_count: Some(2),
        ..PreflightRequirement::new(Dimension2D::a5(), NonNegativeMm::unchecked_int(3))
    }
}

fn bad_specs() -> ExtractedFileSpecs {
    ExtractedFileSpecs {
        resolution_dpi: 120,          // FAIL (< 200)
        trim_size: Dimension2D::a4(), // FAIL (expected A5)
        bleed: NonNegativeMm::ZERO,   // FAIL (< 3mm)
        color_space: ColorSpace::RGB, // WARNING
        page_count: 1,                // FAIL (expected 2)
        fonts_embedded: false,        // FAIL
        has_unflattened_transparency: false,
    }
}

fn good_specs() -> ExtractedFileSpecs {
    ExtractedFileSpecs {
        resolution_dpi: 300,
        trim_size: Dimension2D::a5().rotated(), // rotated A5 still matches!
        bleed: NonNegativeMm::unchecked_int(3),
        color_space: ColorSpace::CMYK,
        page_count: 2,
        fonts_embedded: true,
        has_unflattened_transparency: false,
    }
}

// ── Files ────────────────────────────────────────────────────────────────────

fn size_of(bytes: &[u8]) -> ByteSize {
    ByteSize::from_bytes(bytes.len() as i64)
}
fn key(raw: &str) -> BlobKey {
    BlobKey::unchecked(raw)
}
fn staging_key(id: &UploadId) -> BlobKey {
    key(&format!("staging/{id}"))
}
fn part_key(id: &UploadId, n: i32) -> BlobKey {
    key(&format!("staging/{id}.part{n}"))
}
fn part(n: i32) -> PartNumber {
    PartNumber::new(n).unwrap()
}
fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}
fn art(s: &str) -> ArtworkId {
    ArtworkId::unchecked(s)
}

fn pdf() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "x".repeat(5000)).into_bytes()
}
fn png() -> Vec<u8> {
    let mut v = vec![0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
    v.extend(std::iter::repeat_n(1u8, 200));
    v
}
fn html() -> Vec<u8> {
    b"<html><script>alert(1)</script></html>".to_vec()
}

const PART_SIZE: usize = FileFormat::SNIFF_BYTES;

/// A PDF of three parts (two full ones and a 1000-byte rest).
fn pdf3() -> Vec<u8> {
    format!("%PDF-1.7\n{}\n%%EOF", "y".repeat(2 * PART_SIZE + 1000 - 15)).into_bytes()
}

/// Parts of 4 KiB (the least that still holds a whole format sniff).
fn small_parts() -> ArtworkStoragePolicy {
    ArtworkStoragePolicy {
        upload_part_size: ByteSize::bytes(PART_SIZE as i64),
        ..ArtworkStoragePolicy::default()
    }
}

fn guest() -> UploadOwner {
    UploadOwner::shopper(Shopper::guest(GuestId::unchecked("guest-1")))
}
fn other() -> UploadOwner {
    UploadOwner::shopper(Shopper::guest(GuestId::unchecked("guest-2")))
}

// ── Test adapters ────────────────────────────────────────────────────────────

struct TestRepo {
    fail_saves: bool,
    subs: Mutex<BTreeMap<ArtworkId, ArtworkSubmission>>,
}

#[async_trait]
impl ArtworkRepository for TestRepo {
    async fn find_by_id(&self, id: &ArtworkId) -> Option<ArtworkSubmission> {
        self.subs.lock().unwrap().get(id).cloned()
    }
    async fn find_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmission> {
        let subs = self.subs.lock().unwrap();
        subs.values()
            .filter(|s| s.owner == *owner)
            .cloned()
            .collect()
    }
    async fn save(&self, submission: &ArtworkSubmission) {
        if self.fail_saves {
            panic!("database down");
        }
        self.subs
            .lock()
            .unwrap()
            .insert(submission.id.clone(), submission.clone());
    }
    async fn delete(&self, id: &ArtworkId) {
        self.subs.lock().unwrap().remove(id);
    }
}

type Hook = Arc<dyn Fn(BlobKey) -> BoxFuture<'static, ()> + Send + Sync>;
type HookFactory = fn(Arc<InMemoryStagedUploads>, Arc<InMemoryBlobStorage>) -> Hook;

fn no_hook(_: Arc<InMemoryStagedUploads>, _: Arc<InMemoryBlobStorage>) -> Hook {
    Arc::new(|_| Box::pin(async {}))
}

/// A store that runs `before_put` before every `put` and `after_open` after every `open` (to interleave a
/// "concurrent" request or a client at exactly that point), and counts the opens.
struct HookedBlobs {
    underlying: Arc<InMemoryBlobStorage>,
    opens: Arc<AtomicUsize>,
    before_put: Hook,
    after_open: Hook,
}

#[async_trait]
impl BlobStorage for HookedBlobs {
    async fn put(
        &self,
        key: &BlobKey,
        content_type: &MediaType,
        body: ByteStream,
    ) -> Result<BlobInfo, BlobError> {
        (self.before_put)(key.clone()).await;
        self.underlying.put(key, content_type, body).await
    }
    async fn stat(&self, key: &BlobKey) -> Result<Option<BlobInfo>, BlobError> {
        self.underlying.stat(key).await
    }
    async fn open(&self, key: &BlobKey) -> Result<Option<BlobContent>, BlobError> {
        self.opens.fetch_add(1, Ordering::SeqCst);
        let opened = self.underlying.open(key).await;
        (self.after_open)(key.clone()).await;
        opened
    }
    async fn copy(&self, from: &BlobKey, to: &BlobKey) -> Result<BlobInfo, BlobError> {
        self.underlying.copy(from, to).await
    }
    async fn move_to(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: &MediaType,
    ) -> Result<BlobInfo, BlobError> {
        self.underlying.move_to(from, to, content_type).await
    }
    async fn delete(&self, key: &BlobKey) -> Result<(), BlobError> {
        self.underlying.delete(key).await
    }
}

/// Presigns fake URLs; the test then plays the client by writing the bytes straight into the store.
struct FakeDirectUploads;

#[async_trait]
impl DirectUploads for FakeDirectUploads {
    async fn presign_upload(
        &self,
        key: &BlobKey,
        size: ByteSize,
        expires_at: Instant,
    ) -> Result<PresignedRequest, BlobError> {
        Ok(PresignedRequest {
            method: TransferMethod::Put,
            url: format!("https://store.example/{key}"),
            headers: [("x-size".to_string(), size.to_bytes().to_string())].into(),
            expires_at,
        })
    }
}

struct Env {
    svc: ArtworkServiceLive,
    bus: EventBus,
    blobs: Arc<InMemoryBlobStorage>,
    uploads: Arc<InMemoryStagedUploads>,
    /// How often the service opened a stored object.
    opens: Arc<AtomicUsize>,
}

struct EnvConfig {
    policy: ArtworkStoragePolicy,
    direct: bool,
    fail_saves: bool,
    before_put: HookFactory,
    after_open: HookFactory,
}

impl Default for EnvConfig {
    fn default() -> Self {
        EnvConfig {
            policy: ArtworkStoragePolicy::default(),
            direct: false,
            fail_saves: false,
            before_put: no_hook,
            after_open: no_hook,
        }
    }
}

fn env_with(cfg: EnvConfig) -> Env {
    let bus = EventBus::new();
    let repo = Arc::new(TestRepo {
        fail_saves: cfg.fail_saves,
        subs: Mutex::default(),
    });
    let uploads = Arc::new(InMemoryStagedUploads::new());
    let store = Arc::new(InMemoryBlobStorage::new());
    let opens = Arc::new(AtomicUsize::new(0));
    let blobs = Arc::new(HookedBlobs {
        underlying: store.clone(),
        opens: opens.clone(),
        before_put: (cfg.before_put)(uploads.clone(), store.clone()),
        after_open: (cfg.after_open)(uploads.clone(), store.clone()),
    });
    let direct: Option<Arc<dyn DirectUploads>> = if cfg.direct {
        Some(Arc::new(FakeDirectUploads))
    } else {
        None
    };
    let svc = ArtworkServiceLive::new(
        repo,
        uploads.clone(),
        bus.clone(),
        blobs,
        cfg.policy,
        direct,
    );
    Env {
        svc,
        bus,
        blobs: store,
        uploads,
        opens,
    }
}

fn env() -> Env {
    env_with(EnvConfig::default())
}

fn env_policy(policy: ArtworkStoragePolicy) -> Env {
    env_with(EnvConfig {
        policy,
        ..EnvConfig::default()
    })
}

impl Env {
    async fn begin_as(
        &self,
        bytes: &[u8],
        owner: UploadOwner,
        purpose: UploadPurpose,
    ) -> Result<UploadTicket, ArtworkError> {
        self.svc
            .begin_upload(BeginUploadCmd {
                owner,
                purpose,
                file_name: nes("flyer.pdf"),
                size: size_of(bytes),
                uploader: Uploader::Standard,
            })
            .await
    }

    async fn begin(&self, bytes: &[u8]) -> Result<UploadTicket, ArtworkError> {
        self.begin_as(bytes, guest(), UploadPurpose::Original).await
    }

    async fn send_part_as(
        &self,
        ticket: &UploadTicket,
        bytes: &[u8],
        n: i32,
        owner: &UploadOwner,
    ) -> Result<UploadProgress, ArtworkError> {
        let body = part_bytes(ticket, bytes, n);
        self.svc
            .receive_upload(&ticket.id, owner, part(n), stream_of(body))
            .await
    }

    async fn send_part(
        &self,
        ticket: &UploadTicket,
        bytes: &[u8],
        n: i32,
    ) -> Result<UploadProgress, ArtworkError> {
        self.send_part_as(ticket, bytes, n, &guest()).await
    }

    /// Sends every part of `bytes` through the API, in order.
    async fn send_all(
        &self,
        ticket: &UploadTicket,
        bytes: &[u8],
        owner: &UploadOwner,
    ) -> Result<ReceivedUpload, ArtworkError> {
        let mut last = None;
        for p in parts_of(ticket).all() {
            last = Some(self.send_part_as(ticket, bytes, p.value(), owner).await?);
        }
        match last {
            Some(UploadProgress::Complete { upload }) => Ok(upload),
            other => panic!("incomplete upload: {other:?}"),
        }
    }

    /// Begins an upload and sends its bytes through the API.
    async fn stage_as(
        &self,
        bytes: &[u8],
        owner: UploadOwner,
        purpose: UploadPurpose,
    ) -> Result<UploadId, ArtworkError> {
        let t = self.begin_as(bytes, owner.clone(), purpose).await?;
        self.send_all(&t, bytes, &owner).await?;
        Ok(t.id)
    }

    async fn stage(&self) -> UploadId {
        self.stage_as(&pdf(), guest(), UploadPurpose::Original)
            .await
            .unwrap()
    }

    async fn stage_preview(&self) -> UploadId {
        self.stage_as(&png(), guest(), UploadPurpose::Preview)
            .await
            .unwrap()
    }

    /// Stages a PDF and uploads it as a new artwork.
    async fn upload_pdf(
        &self,
        id: &ArtworkId,
        owner: ArtworkOwner,
        specs: ExtractedFileSpecs,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let u = self.stage().await;
        self.svc
            .upload(upload_cmd(id, owner, FileUpload::new(u), specs))
            .await
    }

    async fn revise_pdf(
        &self,
        id: &ArtworkId,
        uploader: Uploader,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let u = self.stage().await;
        self.svc
            .upload_revision(revision_cmd(id, FileUpload::new(u), uploader))
            .await
    }

    async fn stat(&self, k: &BlobKey) -> Option<BlobInfo> {
        self.blobs.stat(k).await.unwrap()
    }

    async fn read(&self, k: &BlobKey) -> Vec<u8> {
        let c = self.blobs.open(k).await.unwrap().expect("stored");
        collect(c.body).await.unwrap()
    }

    async fn state_of(&self, id: &UploadId) -> Option<StagedUploadState> {
        self.uploads.find(id).await.map(|u| u.state)
    }
}

/// The parts `ticket`'s bytes are sent through the API in.
fn parts_of(ticket: &UploadTicket) -> UploadParts {
    match &ticket.target {
        UploadTarget::ThroughApi { part_size } => UploadParts::new(ticket.size, *part_size),
        UploadTarget::Direct { .. } => panic!("not a through-API upload"),
    }
}

/// Part `n` of `bytes` as `ticket`'s parts slice it.
fn part_bytes(ticket: &UploadTicket, bytes: &[u8], n: i32) -> Vec<u8> {
    let parts = parts_of(ticket);
    let offset = (parts.offset_of(part(n)) as usize).min(bytes.len());
    let end = (offset + parts.part_size.to_bytes() as usize).min(bytes.len());
    bytes[offset..end].to_vec()
}

fn upload_cmd(
    id: &ArtworkId,
    owner: ArtworkOwner,
    file: FileUpload,
    specs: ExtractedFileSpecs,
) -> UploadArtworkCmd {
    UploadArtworkCmd {
        artwork_id: id.clone(),
        owner,
        component_key: ComponentKey::main(),
        file,
        extracted_specs: specs,
        requirement: Some(a5_req()),
        uploader: Uploader::Standard,
        uploaded_by: guest(),
        version_index: 1,
        source: ArtworkSource::default(),
    }
}

fn revision_cmd(id: &ArtworkId, file: FileUpload, uploader: Uploader) -> UploadRevisionCmd {
    UploadRevisionCmd {
        artwork_id: id.clone(),
        file,
        extracted_specs: good_specs(),
        requirement: Some(a5_req()),
        uploader,
        uploaded_by: guest(),
    }
}

fn order_line() -> ArtworkOwner {
    ArtworkOwner::order_line(OrderId::unchecked("ord-1"), 0)
}
fn draft() -> ArtworkOwner {
    ArtworkOwner::draft(Shopper::guest(GuestId::unchecked("guest-1")))
}

fn is_unsupported_format(r: &Result<impl std::fmt::Debug, ArtworkError>) -> bool {
    matches!(
        r,
        Err(ArtworkError::FileRejected {
            reason: ContentRejection::UnsupportedFormat { .. }
        })
    )
}

fn received_content(state: &StagedUploadState) -> VerifiedContent {
    match state {
        StagedUploadState::Received { content } => content.clone(),
        other => panic!("not received: {other:?}"),
    }
}

// ── Specs ────────────────────────────────────────────────────────────────────

#[test]
fn preflight_evaluator_catches_low_dpi_missing_bleed_wrong_trim_pages_fonts_and_passes_rotated_match()
 {
    let bad = preflight::evaluate(&bad_specs(), &a5_req(), now0());
    let good = preflight::evaluate(&good_specs(), &a5_req(), now0());
    assert!(bad.has_failures());
    assert_eq!(
        bad.checks.iter().filter(|c| c.outcome.is_failed()).count(),
        5
    );
    assert!(good.is_clean_pass());
    assert!(!good.has_failures());
    let texts: Vec<String> = bad
        .checks
        .iter()
        .filter_map(|c| match &c.outcome {
            CheckOutcome::Failed { detail } | CheckOutcome::Warning { detail } => {
                Some(detail.clone())
            }
            CheckOutcome::Passed {} => None,
        })
        .collect();
    assert_eq!(
        texts,
        vec![
            "Resolution 120 DPI is below minimum 300 DPI",
            "Bleed 0mm is less than required 3mm",
            "Trim size 210×297mm does not match expected 148×210mm (±1mm)",
            "RGB artwork will be auto-converted to CMYK; minor color shift possible",
            "Fonts are not embedded or converted to outlines",
            "Expected 2 page(s), found 1",
        ]
    );
    let spot = ExtractedFileSpecs {
        color_space: ColorSpace::SpotPantone,
        ..good_specs()
    };
    let r = preflight::evaluate(&spot, &a5_req(), now0());
    assert_eq!(
        r.checks[3].outcome,
        CheckOutcome::Failed {
            detail: "Color space SpotPantone not allowed (expected one of CMYK, Grayscale, CMYKWithSpot)"
                .to_string()
        }
    );
}

#[tokio::test]
async fn approval_blocked_on_failed_preflight_unless_overridden_and_revisions_keep_history() {
    let art_id = art("art-1");
    let op = EmployeeId::unchecked("emp-prepress");
    let e = env();
    let queue = e.bus.subscribe();
    let v1 = e
        .upload_pdf(&art_id, order_line(), bad_specs())
        .await
        .unwrap();
    let block = e.svc.approve(&art_id, &op, false).await;
    let chg = e
        .svc
        .request_changes(&art_id, nes("Please add 3mm bleed and embed fonts"))
        .await
        .unwrap();
    let v2 = e.revise_pdf(&art_id, Uploader::Standard).await.unwrap();
    let approved = e.svc.approve(&art_id, &op, false).await.unwrap();
    let no_more = e.revise_pdf(&art_id, Uploader::Standard).await;
    let events = queue.drain();

    assert_eq!(v1.status, ArtworkStatus::PreflightFailed {});
    assert_eq!(
        block,
        Err(ArtworkError::CannotApproveFailedPreflight { id: art_id.clone() })
    );
    assert!(matches!(chg.status, ArtworkStatus::ChangesRequested { .. }));
    assert_eq!(v2.status, ArtworkStatus::PreflightPassed {});
    assert_eq!(v2.revision_count, 2);
    let numbers: Vec<i32> = v2
        .all_revisions()
        .iter()
        .map(|r| r.revision_number)
        .collect();
    assert_eq!(numbers, vec![1, 2]);
    assert_eq!(v2.created_at, v1.latest_revision.uploaded_at);
    assert!(matches!(
        approved.status,
        ArtworkStatus::OperatorApproved { .. }
    ));
    assert!(matches!(
        no_more,
        Err(ArtworkError::AlreadyFinalized { .. })
    ));
    assert!(events[0].is::<ArtworkUploaded>());
    assert!(events[1].is::<ArtworkChangesRequested>());
    assert!(events[2].is::<ArtworkUploaded>());
    assert!(events[3].is::<ArtworkApproved>());
}

#[tokio::test]
async fn request_changes_and_reject_announce_distinct_events_carrying_the_component() {
    let op = EmployeeId::unchecked("emp-prepress");
    let (a1, a2) = (art("art-review-1"), art("art-review-2"));
    let e = env();
    let queue = e.bus.subscribe();
    e.upload_pdf(&a1, order_line(), good_specs()).await.unwrap();
    e.upload_pdf(&a2, order_line(), good_specs()).await.unwrap();
    e.svc.request_changes(&a1, nes("Add bleed")).await.unwrap();
    e.svc.reject(&a2, &op, nes("Wrong product")).await.unwrap();
    let events = queue.drain();
    let changes: Vec<_> = events
        .iter()
        .filter_map(|e| e.downcast_ref::<ArtworkChangesRequested>())
        .map(|e| {
            (
                e.artwork_id.clone(),
                e.component_key.clone(),
                e.notes.value().to_string(),
            )
        })
        .collect();
    assert_eq!(
        changes,
        vec![(a1, ComponentKey::main(), "Add bleed".to_string())]
    );
    let rejects: Vec<_> = events
        .iter()
        .filter_map(|e| e.downcast_ref::<ArtworkRejected>())
        .map(|e| {
            (
                e.artwork_id.clone(),
                e.rejected_by.clone(),
                e.reason.value().to_string(),
            )
        })
        .collect();
    assert_eq!(rejects, vec![(a2, op, "Wrong product".to_string())]);
}

#[tokio::test]
async fn begin_receive_upload_moves_the_verified_file_from_staging_to_an_unguessable_artwork_key() {
    let id = art("art-happy");
    let e = env();
    let pdf = pdf();
    let ticket = e.begin(&pdf).await.unwrap();
    let received = e.send_all(&ticket, &pdf, &guest()).await.unwrap();
    let staged = e.stat(&staging_key(&ticket.id)).await;
    let view = e
        .svc
        .upload(upload_cmd(
            &id,
            draft(),
            FileUpload::new(ticket.id.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    let stored = view.latest_revision.file.original.clone();
    let final_info = e.stat(&stored.key).await.unwrap();
    let final_bytes = e.read(&stored.key).await;
    let staged_gone = e.stat(&staging_key(&ticket.id)).await;
    let record = e.uploads.find(&ticket.id).await;
    let again = e
        .svc
        .upload(upload_cmd(
            &art("art-again"),
            draft(),
            FileUpload::new(ticket.id.clone()),
            good_specs(),
        ))
        .await;

    assert_eq!(
        ticket.target,
        UploadTarget::ThroughApi {
            part_size: ArtworkStoragePolicy::default().upload_part_size
        }
    );
    assert_eq!(ticket.size, size_of(&pdf));
    assert!(UploadId::new(ticket.id.value()).is_ok() && ticket.id.value().len() == 36);
    assert!(ticket.expires_at > time::now() + chrono::Duration::hours(23));
    assert_eq!(
        received.content,
        VerifiedContent {
            format: FileFormat::Pdf,
            size: size_of(&pdf),
            sha256: Sha256::digest(&pdf)
        }
    );
    assert_eq!(staged.unwrap().content_type, MediaType::octet_stream());
    assert_eq!(view.latest_revision.file.file_name.value(), "flyer.pdf");
    assert!(view.latest_revision.file.preview.is_none());
    assert_eq!(
        stored,
        StoredFile {
            key: key(&format!("artwork/art-happy/r1-{}", ticket.id)),
            format: FileFormat::Pdf,
            size: size_of(&pdf),
            sha256: Sha256::digest(&pdf),
        }
    );
    assert_eq!(view.latest_revision.file.preview_or_original(), &stored);
    assert_eq!(final_info.content_type, FileFormat::Pdf.media_type());
    assert_eq!(final_bytes, pdf);
    assert!(staged_gone.is_none() && record.is_none());
    assert_eq!(again, Err(ArtworkError::UploadNotFound { id: ticket.id }));
}

#[tokio::test]
async fn a_preview_is_claimed_alongside_the_original_and_purposes_cannot_be_swapped() {
    let e = env();
    let original = e.stage().await;
    let preview = e.stage_preview().await;
    let swapped = e
        .svc
        .upload(upload_cmd(
            &art("art-swap"),
            draft(),
            FileUpload::with_preview(preview.clone(), original.clone()),
            good_specs(),
        ))
        .await;
    let swapped2 = e
        .svc
        .upload(upload_cmd(
            &art("art-swap"),
            draft(),
            FileUpload::with_preview(original.clone(), original.clone()),
            good_specs(),
        ))
        .await;
    let view = e
        .svc
        .upload(upload_cmd(
            &art("art-prev"),
            draft(),
            FileUpload::with_preview(original.clone(), preview.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    let files = &view.latest_revision.file;
    assert_eq!(
        swapped,
        Err(ArtworkError::UploadPurposeMismatch {
            id: preview.clone(),
            expected: UploadPurpose::Original
        })
    );
    assert_eq!(
        swapped2,
        Err(ArtworkError::UploadPurposeMismatch {
            id: original.clone(),
            expected: UploadPurpose::Preview
        })
    );
    assert_eq!(
        files.preview.as_ref().map(|p| p.format),
        Some(FileFormat::Png)
    );
    assert_eq!(
        files.preview_or_original().key,
        key(&format!("artwork/art-prev/r1-{preview}"))
    );
    for f in files.stored_files() {
        assert!(e.stat(&f.key).await.is_some());
    }
}

#[tokio::test]
async fn begin_upload_refuses_empty_files_and_sizes_over_the_uploaders_limit() {
    let p = ArtworkStoragePolicy::default();
    let e = env();
    let cmd = |size: ByteSize, purpose: UploadPurpose, uploader: Uploader| BeginUploadCmd {
        owner: guest(),
        purpose,
        file_name: nes("f.pdf"),
        size,
        uploader,
    };
    let empty = e
        .svc
        .begin_upload(cmd(
            ByteSize::ZERO,
            UploadPurpose::Original,
            Uploader::Standard,
        ))
        .await;
    let too_big = e
        .svc
        .begin_upload(cmd(
            ByteSize::mib(51),
            UploadPurpose::Original,
            Uploader::Standard,
        ))
        .await;
    let b2b_ok = e
        .svc
        .begin_upload(cmd(
            ByteSize::mib(51),
            UploadPurpose::Original,
            Uploader::B2b,
        ))
        .await;
    let preview = e
        .svc
        .begin_upload(cmd(
            ByteSize::mib(3),
            UploadPurpose::Preview,
            Uploader::Staff,
        ))
        .await;
    assert_eq!(
        empty,
        Err(ArtworkError::FileRejected {
            reason: ContentRejection::Empty {}
        })
    );
    assert_eq!(
        too_big,
        Err(ArtworkError::FileTooLarge {
            size: ByteSize::mib(51),
            max: p.standard.max_file_bytes
        })
    );
    assert!(b2b_ok.is_ok());
    assert_eq!(
        preview,
        Err(ArtworkError::FileTooLarge {
            size: ByteSize::mib(3),
            max: p.max_preview_bytes
        })
    );
}

#[tokio::test]
async fn receive_upload_refuses_other_owners_wrong_formats_and_size_mismatches_keeping_nothing() {
    let first = PartNumber::FIRST;
    let e = env();
    let (pdf, html) = (pdf(), html());
    let t = e.begin(&pdf).await.unwrap();
    let stranger = e
        .svc
        .receive_upload(&t.id, &other(), first, stream_of(pdf.clone()))
        .await;
    let unknown = e
        .svc
        .receive_upload(
            &UploadId::unchecked(format!("upl_{}", "0".repeat(32))),
            &guest(),
            first,
            stream_of(pdf.clone()),
        )
        .await;
    let short_body = e
        .svc
        .receive_upload(&t.id, &guest(), first, stream_of(pdf[..100].to_vec()))
        .await;
    let html_ticket = e.begin(&html).await.unwrap();
    let html_body = e
        .svc
        .receive_upload(&html_ticket.id, &guest(), first, stream_of(html.clone()))
        .await;
    let no_html = [
        e.stat(&staging_key(&html_ticket.id)).await,
        e.stat(&part_key(&html_ticket.id, 0)).await,
    ];
    let no_short = [
        e.stat(&staging_key(&t.id)).await,
        e.stat(&part_key(&t.id, 0)).await,
    ];
    let ok = e
        .svc
        .receive_upload(&t.id, &guest(), first, stream_of(pdf.clone()))
        .await;
    let stranger_again = e
        .svc
        .receive_upload(&t.id, &other(), first, stream_of(pdf.clone()))
        .await;
    let t2 = e.begin(&pdf).await.unwrap();
    let not_yet = e
        .svc
        .upload(upload_cmd(
            &art("art-early"),
            draft(),
            FileUpload::new(t2.id.clone()),
            good_specs(),
        ))
        .await;

    assert_eq!(
        stranger,
        Err(ArtworkError::UploadNotFound { id: t.id.clone() })
    );
    assert!(matches!(unknown, Err(ArtworkError::UploadNotFound { .. })));
    assert_eq!(
        short_body,
        Err(ArtworkError::FileRejected {
            reason: ContentRejection::SizeMismatch {
                declared: size_of(&pdf),
                received: ByteSize::from_bytes(100)
            }
        })
    );
    assert!(is_unsupported_format(&html_body));
    assert!(no_html.iter().chain(&no_short).all(Option::is_none));
    assert!(matches!(ok, Ok(UploadProgress::Complete { ref upload }) if upload.id == t.id));
    assert_eq!(
        stranger_again,
        Err(ArtworkError::UploadNotFound { id: t.id.clone() })
    );
    assert_eq!(not_yet, Err(ArtworkError::UploadNotReceived { id: t2.id }));
}

#[tokio::test]
async fn expired_uploads_can_be_neither_received_nor_claimed_and_are_purged_with_their_bytes() {
    let expiring = ArtworkStoragePolicy {
        upload_ttl: chrono::Duration::zero(),
        ..ArtworkStoragePolicy::default()
    };
    let e = env_with(EnvConfig {
        policy: expiring,
        direct: true,
        ..EnvConfig::default()
    });
    let pdf = pdf();
    let t = e.begin(&pdf).await.unwrap();
    let receive = e
        .svc
        .receive_upload(&t.id, &guest(), PartNumber::FIRST, stream_of(pdf.clone()))
        .await;
    e.blobs
        .put(
            &staging_key(&t.id),
            &MediaType::octet_stream(),
            stream_of(pdf.clone()),
        )
        .await
        .unwrap();
    let claim = e
        .svc
        .upload(upload_cmd(
            &art("art-late"),
            draft(),
            FileUpload::new(t.id.clone()),
            good_specs(),
        ))
        .await;
    let fresh = env();
    let live_id = fresh.stage().await;
    let live_purged = fresh.svc.purge_expired_uploads().await;
    let purged = e.svc.purge_expired_uploads().await;
    let bytes = e.stat(&staging_key(&t.id)).await;
    let record = e.uploads.find(&t.id).await;
    let live_kept = fresh.uploads.find(&live_id).await;

    assert_eq!(
        receive,
        Err(ArtworkError::UploadExpired { id: t.id.clone() })
    );
    assert_eq!(claim, Err(ArtworkError::UploadExpired { id: t.id.clone() }));
    assert!(purged == 1 && bytes.is_none() && record.is_none());
    assert!(live_purged == 0 && live_kept.is_some());
}

#[tokio::test]
async fn only_the_owner_may_claim_and_a_claim_refused_by_the_aggregate_leaves_the_upload_claimable()
{
    let e = env();
    let u = e.stage().await;
    let id = art("art-x");
    let stolen = e
        .svc
        .upload(UploadArtworkCmd {
            uploaded_by: other(),
            ..upload_cmd(&id, draft(), FileUpload::new(u.clone()), good_specs())
        })
        .await;
    let bad_index = e
        .svc
        .upload(UploadArtworkCmd {
            version_index: 0,
            ..upload_cmd(&id, draft(), FileUpload::new(u.clone()), good_specs())
        })
        .await;
    let staged = e.stat(&staging_key(&u)).await;
    let no_final = e.stat(&key(&format!("artwork/art-x/r1-{u}"))).await;
    let claimed = e
        .svc
        .upload(upload_cmd(
            &id,
            draft(),
            FileUpload::new(u.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    assert_eq!(stolen, Err(ArtworkError::UploadNotFound { id: u.clone() }));
    assert_eq!(
        bad_index,
        Err(ArtworkError::InvalidVersionIndex { version_index: 0 })
    );
    assert!(staged.is_some() && no_final.is_none());
    assert_eq!(
        claimed.latest_revision.file.original.key,
        key(&format!("artwork/art-x/r1-{u}"))
    );
}

#[tokio::test]
async fn upload_revision_caps_revisions_per_tier_staff_uncapped_and_a_capped_revision_claims_nothing()
 {
    let id = art("art-capped");
    let mut policy = ArtworkStoragePolicy::default();
    policy.standard.max_revisions_per_artwork = 2;
    let e = env_policy(policy);
    e.upload_pdf(&id, order_line(), good_specs()).await.unwrap();
    let second = e.revise_pdf(&id, Uploader::Standard).await.unwrap();
    let u3 = e.stage().await;
    let third = e
        .svc
        .upload_revision(revision_cmd(
            &id,
            FileUpload::new(u3.clone()),
            Uploader::Standard,
        ))
        .await;
    let kept = e.stat(&staging_key(&u3)).await;
    let record = e.uploads.find(&u3).await;
    let staff = e
        .svc
        .upload_revision(revision_cmd(
            &id,
            FileUpload::new(u3.clone()),
            Uploader::Staff,
        ))
        .await
        .unwrap();
    assert_eq!(second.revision_count, 2);
    assert_eq!(
        third,
        Err(ArtworkError::TooManyRevisions {
            id: id.clone(),
            max: 2
        })
    );
    assert!(kept.is_some() && record.is_some());
    assert_eq!(staff.revision_count, 3);
    assert_eq!(
        staff.latest_revision.file.original.key,
        key(&format!("artwork/art-capped/r3-{u3}"))
    );
}

#[tokio::test]
async fn when_recording_the_submission_fails_the_bytes_are_moved_back_and_the_upload_stays_claimable()
 {
    let e = env_with(EnvConfig {
        fail_saves: true,
        ..EnvConfig::default()
    });
    let u = e.stage().await;
    let result = AssertUnwindSafe(e.svc.upload(upload_cmd(
        &art("art-fail"),
        draft(),
        FileUpload::new(u.clone()),
        good_specs(),
    )))
    .catch_unwind()
    .await;
    let moved = e.stat(&key(&format!("artwork/art-fail/r1-{u}"))).await;
    let back = e.stat(&staging_key(&u)).await;
    let record = e.state_of(&u).await;
    assert!(result.is_err(), "the failed save is a defect (panic)");
    assert!(moved.is_none() && back.is_some());
    assert!(matches!(record, Some(StagedUploadState::Received { .. })));
}

#[tokio::test]
async fn reassign_owner_and_the_delete_draft_guard_deleting_a_draft_removes_its_files() {
    let (d1, d2) = (art("art-draft-1"), art("art-draft-2"));
    let e = env();
    e.upload_pdf(&d1, draft(), good_specs()).await.unwrap();
    let original = e.stage().await;
    let preview = e.stage_preview().await;
    let u2 = e
        .svc
        .upload(upload_cmd(
            &d2,
            draft(),
            FileUpload::with_preview(original, preview),
            good_specs(),
        ))
        .await
        .unwrap();
    e.svc.delete_draft(&d2).await.unwrap();
    let after_del = e.svc.get_by_id(&d2).await;
    let mut files_gone = Vec::new();
    for f in u2.latest_revision.file.stored_files() {
        files_gone.push(e.stat(&f.key).await);
    }
    let reassigned = e.svc.reassign_owner(&d1, order_line()).await.unwrap();
    let del_blocked = e.svc.delete_draft(&d1).await;
    let stolen = e
        .svc
        .reassign_owner(
            &d1,
            ArtworkOwner::order_line(OrderId::unchecked("ord-evil"), 0),
        )
        .await;
    assert_eq!(
        stolen,
        Err(ArtworkError::NotADraft {
            id: d1.clone(),
            owner: order_line()
        })
    );
    assert_eq!(after_del, Err(ArtworkError::NotFound { id: d2 }));
    assert!(files_gone.len() == 2 && files_gone.iter().all(Option::is_none));
    assert_eq!(reassigned.owner, order_line());
    assert_eq!(
        del_blocked,
        Err(ArtworkError::CannotDeleteNonDraft {
            id: d1,
            owner: order_line()
        })
    );
}

#[tokio::test]
async fn transfer_drafts_moves_only_the_guests_drafts_to_the_customer() {
    let guest_shopper = Shopper::guest(GuestId::unchecked("guest-1"));
    let other_shopper = Shopper::guest(GuestId::unchecked("guest-2"));
    let customer = Shopper::customer(CustomerId::unchecked("cust-1"));
    let e = env();
    for (id, owner) in [
        ("art-g1", ArtworkOwner::draft(guest_shopper.clone())),
        ("art-g2", ArtworkOwner::draft(guest_shopper.clone())),
        ("art-o1", ArtworkOwner::draft(other_shopper.clone())),
        ("art-ord", order_line()),
    ] {
        e.upload_pdf(&art(id), owner, good_specs()).await.unwrap();
    }
    let moved = e.svc.transfer_drafts(&guest_shopper, &customer).await;
    let ids = |v: Vec<ArtworkSubmissionView>| -> Vec<String> {
        v.into_iter().map(|s| s.id.value().to_string()).collect()
    };
    let mine = ids(e.svc.list_by_owner(&ArtworkOwner::draft(customer)).await);
    let left = ids(e
        .svc
        .list_by_owner(&ArtworkOwner::draft(guest_shopper))
        .await);
    let others = ids(e
        .svc
        .list_by_owner(&ArtworkOwner::draft(other_shopper))
        .await);
    assert_eq!(moved, 2);
    assert_eq!(mine, vec!["art-g1", "art-g2"]);
    assert!(left.is_empty());
    assert_eq!(others, vec!["art-o1"]);
}

#[tokio::test]
async fn copy_draft_copies_the_latest_revisions_files_server_side_into_an_independent_draft() {
    let e = env();
    let original = e.stage().await;
    let preview = e.stage_preview().await;
    let source = e
        .svc
        .upload(upload_cmd(
            &art("art-src"),
            draft(),
            FileUpload::with_preview(original.clone(), preview.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    let copy = e
        .svc
        .copy_draft(&source.id, &art("art-copy"))
        .await
        .unwrap();
    e.svc.delete_draft(&source.id).await.unwrap();
    let mut source_gone = Vec::new();
    for f in source.latest_revision.file.stored_files() {
        source_gone.push(e.stat(&f.key).await);
    }
    let mut copy_kept = Vec::new();
    for f in copy.latest_revision.file.stored_files() {
        copy_kept.push(e.stat(&f.key).await);
    }
    e.svc.reassign_owner(&copy.id, order_line()).await.unwrap();
    let claimed = e.svc.copy_draft(&copy.id, &art("art-late")).await;

    let (src, cp) = (&source.latest_revision.file, &copy.latest_revision.file);
    assert!(copy.owner == draft() && copy.component_key == source.component_key);
    assert!(copy.status == source.status && copy.revision_count == 1);
    assert_eq!(
        copy.latest_revision.preflight,
        source.latest_revision.preflight
    );
    assert_eq!(
        cp.original,
        StoredFile {
            key: key(&format!("artwork/art-copy/r1-{original}")),
            ..src.original.clone()
        }
    );
    assert_eq!(
        cp.preview,
        src.preview.clone().map(|p| StoredFile {
            key: key(&format!("artwork/art-copy/r1-{preview}")),
            ..p
        })
    );
    assert!(source_gone.iter().all(Option::is_none));
    assert!(copy_kept.len() == 2 && copy_kept.iter().all(Option::is_some));
    assert!(matches!(claimed, Err(ArtworkError::NotADraft { .. })));
}

#[tokio::test]
async fn direct_mode_bytes_go_straight_to_the_store_and_are_verified_when_claimed_parts_refused() {
    let e = env_with(EnvConfig {
        direct: true,
        ..EnvConfig::default()
    });
    let (pdf, html) = (pdf(), html());
    let octet = MediaType::octet_stream();
    let ticket = e.begin(&pdf).await.unwrap();
    let via_api = e
        .svc
        .receive_upload(
            &ticket.id,
            &guest(),
            PartNumber::FIRST,
            stream_of(pdf.clone()),
        )
        .await;
    let claim = |id: &str, u: &UploadId| {
        upload_cmd(&art(id), draft(), FileUpload::new(u.clone()), good_specs())
    };
    let missing = e.svc.upload(claim("art-direct", &ticket.id)).await;
    // The client PUTs the bytes to the presigned URL:
    e.blobs
        .put(&staging_key(&ticket.id), &octet, stream_of(pdf.clone()))
        .await
        .unwrap();
    let view = e.svc.upload(claim("art-direct", &ticket.id)).await.unwrap();
    let bad_t = e.begin(&pdf).await.unwrap();
    let mut evil = html.clone();
    evil.extend(std::iter::repeat_n(32u8, pdf.len() - html.len()));
    e.blobs
        .put(&staging_key(&bad_t.id), &octet, stream_of(evil))
        .await
        .unwrap();
    let bad = e.svc.upload(claim("art-bad", &bad_t.id)).await;
    let bad_final = e
        .stat(&key(&format!("artwork/art-bad/r1-{}", bad_t.id)))
        .await;
    let bad_left = [
        e.stat(&staging_key(&bad_t.id)).await,
        e.stat(&key(&format!("staging/{}.claimed", bad_t.id))).await,
    ];
    // The client may upload a corrected file to its URL and claim again.
    e.blobs
        .put(&staging_key(&bad_t.id), &octet, stream_of(pdf.clone()))
        .await
        .unwrap();
    let fixed = e.svc.upload(claim("art-bad", &bad_t.id)).await.unwrap();

    match &ticket.target {
        UploadTarget::Direct { request } => {
            assert_eq!(
                request.url,
                format!("https://store.example/staging/{}", ticket.id)
            );
            assert_eq!(request.expires_at, ticket.expires_at);
        }
        UploadTarget::ThroughApi { .. } => panic!("expected a direct upload target"),
    }
    assert_eq!(
        via_api,
        Err(ArtworkError::UploadTransferMismatch {
            id: ticket.id.clone()
        })
    );
    assert_eq!(
        missing,
        Err(ArtworkError::UploadNotReceived {
            id: ticket.id.clone()
        })
    );
    assert_eq!(
        view.latest_revision.file.original,
        StoredFile {
            key: key(&format!("artwork/art-direct/r1-{}", ticket.id)),
            format: FileFormat::Pdf,
            size: size_of(&pdf),
            sha256: Sha256::digest(&pdf),
        }
    );
    assert!(is_unsupported_format(&bad));
    assert!(bad_final.is_none() && bad_left.iter().all(Option::is_none));
    assert_eq!(
        fixed.latest_revision.file.original.sha256,
        Sha256::digest(&pdf)
    );
}

fn swap_after_verification(_: Arc<InMemoryStagedUploads>, store: Arc<InMemoryBlobStorage>) -> Hook {
    Arc::new(move |opened: BlobKey| {
        let store = store.clone();
        Box::pin(async move {
            // The client re-uploads to its (now empty) URL right after the server read the quarantined copy.
            if let Some(stripped) = opened.value().strip_suffix(".claimed") {
                let mut evil = html();
                evil.extend(std::iter::repeat_n(32u8, pdf().len() - html().len()));
                let _ = store
                    .put(&key(stripped), &MediaType::octet_stream(), stream_of(evil))
                    .await;
            }
        })
    })
}

#[tokio::test]
async fn direct_mode_bytes_swapped_at_the_upload_url_after_verification_are_never_promoted() {
    let e = env_with(EnvConfig {
        direct: true,
        after_open: swap_after_verification,
        ..EnvConfig::default()
    });
    let pdf = pdf();
    let ticket = e.begin(&pdf).await.unwrap();
    e.blobs
        .put(
            &staging_key(&ticket.id),
            &MediaType::octet_stream(),
            stream_of(pdf.clone()),
        )
        .await
        .unwrap();
    let view = e
        .svc
        .upload(upload_cmd(
            &art("art-swap"),
            draft(),
            FileUpload::new(ticket.id.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    let final_bytes = e.read(&view.latest_revision.file.original.key).await;
    let swapped = e.stat(&staging_key(&ticket.id)).await;
    assert_eq!(final_bytes, pdf);
    assert_eq!(
        view.latest_revision.file.original.sha256,
        Sha256::digest(&pdf)
    );
    // The swapped object was never used, and is deleted with the claimed upload's leftovers.
    assert!(swapped.is_none());
}

#[test]
fn parts_sizes_offsets_and_counts_follow_the_declared_size_and_the_part_size() {
    let parts = UploadParts::new(ByteSize::from_bytes(10), ByteSize::from_bytes(4));
    let exact = UploadParts::new(ByteSize::from_bytes(8), ByteSize::from_bytes(4));
    assert_eq!(parts.count(), 3);
    assert_eq!(
        parts.all().iter().map(|p| p.value()).collect::<Vec<_>>(),
        vec![0, 1, 2]
    );
    assert_eq!(
        parts
            .all()
            .into_iter()
            .map(|p| parts.size_of(p))
            .collect::<Vec<_>>(),
        [4, 4, 2].map(|n| Some(ByteSize::from_bytes(n))).to_vec()
    );
    assert!(parts.size_of(part(3)).is_none() && parts.is_last(part(2)) && !parts.is_last(part(1)));
    assert_eq!(parts.offset_of(part(2)), 8);
    assert!(exact.count() == 2 && exact.size_of(part(1)) == Some(ByteSize::from_bytes(4)));
    assert_eq!(
        UploadParts::new(ByteSize::from_bytes(1), ByteSize::mib(8)).count(),
        1
    );
    assert_eq!(PartNumber::parse("12").map(|p| p.value()), Ok(12));
    assert!(PartNumber::parse("-1").is_err() && PartNumber::parse("+1").is_err());
    assert!(PartNumber::parse("x").is_err() && PartNumber::parse("").is_err());
}

#[tokio::test]
async fn multi_part_parts_are_stored_one_by_one_and_the_last_assembles_and_verifies_the_whole_file()
{
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    let p0 = e.send_part(&ticket, &pdf3, 0).await.unwrap();
    let p1 = e.send_part(&ticket, &pdf3, 1).await.unwrap();
    let stored = [
        e.stat(&part_key(&ticket.id, 0)).await.map(|i| i.size),
        e.stat(&part_key(&ticket.id, 1)).await.map(|i| i.size),
    ];
    let p2 = e.send_part(&ticket, &pdf3, 2).await.unwrap();
    let mut parts_gone = Vec::new();
    for n in 0..3 {
        parts_gone.push(e.stat(&part_key(&ticket.id, n)).await);
    }
    let whole = e.read(&staging_key(&ticket.id)).await;
    let view = e
        .svc
        .upload(upload_cmd(
            &art("art-parts"),
            draft(),
            FileUpload::new(ticket.id.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    assert_eq!(parts_of(&ticket).count(), 3);
    assert_eq!(
        p0,
        UploadProgress::PartStored {
            id: ticket.id.clone(),
            next: part(1)
        }
    );
    assert_eq!(
        p1,
        UploadProgress::PartStored {
            id: ticket.id.clone(),
            next: part(2)
        }
    );
    let ps = Some(ByteSize::bytes(PART_SIZE as i64));
    assert_eq!(stored, [ps, ps]);
    assert_eq!(
        p2,
        UploadProgress::Complete {
            upload: ReceivedUpload {
                id: ticket.id.clone(),
                file_name: nes("flyer.pdf"),
                content: VerifiedContent {
                    format: FileFormat::Pdf,
                    size: size_of(&pdf3),
                    sha256: Sha256::digest(&pdf3)
                }
            }
        }
    );
    assert!(parts_gone.iter().all(Option::is_none));
    assert_eq!(whole, pdf3);
    assert_eq!(
        view.latest_revision.file.original.sha256,
        Sha256::digest(&pdf3)
    );
}

#[tokio::test]
async fn multi_part_parts_arrive_in_order_and_the_previous_part_may_be_sent_again() {
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    let early = e.send_part(&ticket, &pdf3, 1).await;
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    let skipped = e.send_part(&ticket, &pdf3, 2).await;
    let retried = e.send_part(&ticket, &pdf3, 0).await;
    e.send_part(&ticket, &pdf3, 1).await.unwrap();
    let retried1 = e.send_part(&ticket, &pdf3, 1).await;
    let beyond = e
        .svc
        .receive_upload(
            &ticket.id,
            &guest(),
            part(3),
            stream_of(pdf3[..10].to_vec()),
        )
        .await;
    let done = e.send_part(&ticket, &pdf3, 2).await;
    let again = e.send_part(&ticket, &pdf3, 1).await;
    let id = ticket.id.clone();
    let unexpected = |p, x| {
        Err(ArtworkError::UnexpectedPart {
            id: id.clone(),
            part: part(p),
            expected: part(x),
        })
    };
    assert_eq!(early, unexpected(1, 0));
    assert_eq!(skipped, unexpected(2, 1));
    assert_eq!(
        retried,
        Ok(UploadProgress::PartStored {
            id: id.clone(),
            next: part(1)
        })
    );
    assert_eq!(
        retried1,
        Ok(UploadProgress::PartStored {
            id: id.clone(),
            next: part(2)
        })
    );
    assert_eq!(beyond, unexpected(3, 2));
    assert!(matches!(done, Ok(UploadProgress::Complete { .. })));
    assert_eq!(again, Err(ArtworkError::UploadAlreadyReceived { id }));
}

#[tokio::test]
async fn multi_part_a_part_of_the_wrong_size_is_refused_and_not_kept() {
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    let g = guest();
    let recv = |n: i32, bytes: Vec<u8>| {
        e.svc
            .receive_upload(&ticket.id, &g, part(n), stream_of(bytes))
    };
    let short0 = recv(0, pdf3[..PART_SIZE - 1].to_vec()).await;
    let no0 = e.stat(&part_key(&ticket.id, 0)).await;
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    let long1 = recv(1, pdf3[PART_SIZE..2 * PART_SIZE + 1].to_vec()).await;
    let no1 = e.stat(&part_key(&ticket.id, 1)).await;
    let p1 = e.send_part(&ticket, &pdf3, 1).await;
    let short2 = recv(2, pdf3[2 * PART_SIZE + 1..].to_vec()).await;
    let record = e.state_of(&ticket.id).await;
    let mismatch = |expected: usize, got: usize| -> Result<UploadProgress, ArtworkError> {
        Err(ArtworkError::FileRejected {
            reason: ContentRejection::SizeMismatch {
                declared: ByteSize::bytes(expected as i64),
                received: ByteSize::bytes(got as i64),
            },
        })
    };
    assert!(short0 == mismatch(PART_SIZE, PART_SIZE - 1) && no0.is_none());
    assert!(long1 == mismatch(PART_SIZE, PART_SIZE + 1) && no1.is_none());
    assert_eq!(
        p1,
        Ok(UploadProgress::PartStored {
            id: ticket.id.clone(),
            next: part(2)
        })
    );
    assert_eq!(short2, mismatch(1000, 999));
    assert_eq!(record, Some(StagedUploadState::receiving(part(2))));
}

#[tokio::test]
async fn multi_part_a_wrong_file_type_is_refused_with_the_first_part() {
    let mut fake = html();
    fake.extend(std::iter::repeat_n(b' ', 2 * PART_SIZE));
    let e = env_policy(small_parts());
    let ticket = e.begin(&fake).await.unwrap();
    let first = e.send_part(&ticket, &fake, 0).await;
    let kept = e.stat(&part_key(&ticket.id, 0)).await;
    let next = e.send_part(&ticket, &fake, 1).await;
    assert!(is_unsupported_format(&first));
    assert!(kept.is_none());
    assert_eq!(
        next,
        Err(ArtworkError::UnexpectedPart {
            id: ticket.id,
            part: part(1),
            expected: part(0)
        })
    );
}

#[tokio::test]
async fn multi_part_a_file_refused_once_assembled_discards_its_parts_and_starts_over() {
    let svg = format!(
        "<svg xmlns=\"http://www.w3.org/2000/svg\">{}<script>alert(1)</script></svg>",
        " ".repeat(2 * PART_SIZE)
    )
    .into_bytes();
    let e = env_policy(small_parts());
    let ticket = e.begin(&svg).await.unwrap();
    e.send_part(&ticket, &svg, 0).await.unwrap();
    e.send_part(&ticket, &svg, 1).await.unwrap();
    let last = e.send_part(&ticket, &svg, 2).await;
    let leftover = [
        e.stat(&staging_key(&ticket.id)).await,
        e.stat(&part_key(&ticket.id, 0)).await,
        e.stat(&part_key(&ticket.id, 1)).await,
        e.stat(&part_key(&ticket.id, 2)).await,
    ];
    let record = e.state_of(&ticket.id).await;
    let restart = e.send_part(&ticket, &svg, 0).await;
    assert!(matches!(
        last,
        Err(ArtworkError::FileRejected {
            reason: ContentRejection::UnsafeContent { .. }
        })
    ));
    assert!(leftover.iter().all(Option::is_none));
    assert_eq!(
        record,
        Some(StagedUploadState::receiving(PartNumber::FIRST))
    );
    assert_eq!(
        restart,
        Ok(UploadProgress::PartStored {
            id: ticket.id,
            next: part(1)
        })
    );
}

#[tokio::test]
async fn purging_an_expired_upload_deletes_the_parts_it_received() {
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    e.send_part(&ticket, &pdf3, 1).await.unwrap();
    let staged = e.uploads.find(&ticket.id).await.unwrap();
    e.uploads.remove(&ticket.id).await;
    e.uploads
        .insert(&crate::core::staged::StagedUpload {
            expires_at: DateTime::UNIX_EPOCH,
            ..staged
        })
        .await;
    // A part that landed without being recorded (e.g. its request lost a race) is deleted too.
    e.blobs
        .put(
            &part_key(&ticket.id, 2),
            &MediaType::octet_stream(),
            stream_of(pdf3[..10].to_vec()),
        )
        .await
        .unwrap();
    let purged = e.svc.purge_expired_uploads().await;
    assert_eq!(purged, 1);
    for n in 0..3 {
        assert!(e.stat(&part_key(&ticket.id, n)).await.is_none());
    }
}

#[tokio::test]
async fn signing_in_hands_the_guests_unclaimed_uploads_to_the_customer() {
    let guest_shopper = Shopper::guest(GuestId::unchecked("guest-1"));
    let cust = Shopper::customer(CustomerId::unchecked("cust-1"));
    let customer = UploadOwner::shopper(cust.clone());
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let received = e.stage().await;
    let ticket = e.begin(&pdf3).await.unwrap();
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    e.svc.transfer_drafts(&guest_shopper, &cust).await;
    let as_guest = e.send_part(&ticket, &pdf3, 1).await;
    e.send_part_as(&ticket, &pdf3, 1, &customer).await.unwrap();
    e.send_part_as(&ticket, &pdf3, 2, &customer).await.unwrap();
    let claimed = e
        .svc
        .upload(UploadArtworkCmd {
            uploaded_by: customer.clone(),
            ..upload_cmd(
                &art("art-signed-in"),
                ArtworkOwner::draft(cust.clone()),
                FileUpload::new(ticket.id.clone()),
                good_specs(),
            )
        })
        .await
        .unwrap();
    let stolen = e
        .svc
        .upload(upload_cmd(
            &art("art-guest"),
            draft(),
            FileUpload::new(received.clone()),
            good_specs(),
        ))
        .await;
    assert_eq!(
        as_guest,
        Err(ArtworkError::UploadNotFound { id: ticket.id })
    );
    assert_eq!(
        claimed.latest_revision.file.original.sha256,
        Sha256::digest(&pdf3)
    );
    assert_eq!(stolen, Err(ArtworkError::UploadNotFound { id: received }));
}

#[tokio::test]
async fn the_last_part_sent_again_after_completion_answers_complete_again_storing_nothing() {
    let one = env();
    let pdf = pdf();
    let single = one.begin(&pdf).await.unwrap();
    let first = one.send_part(&single, &pdf, 0).await.unwrap();
    let replay = one
        .svc
        .receive_upload(
            &single.id,
            &guest(),
            PartNumber::FIRST,
            stream_of(pdf.clone()),
        )
        .await
        .unwrap();
    let stranger = one
        .svc
        .receive_upload(
            &single.id,
            &other(),
            PartNumber::FIRST,
            stream_of(pdf.clone()),
        )
        .await;
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let multi = e.begin(&pdf3).await.unwrap();
    e.send_part(&multi, &pdf3, 0).await.unwrap();
    e.send_part(&multi, &pdf3, 1).await.unwrap();
    let done = e.send_part(&multi, &pdf3, 2).await.unwrap();
    let opened = e.opens.load(Ordering::SeqCst);
    let replay2 = e.send_part(&multi, &pdf3, 2).await.unwrap();
    let reopened = e.opens.load(Ordering::SeqCst);
    let middle = e.send_part(&multi, &pdf3, 1).await;
    let mut leftover = Vec::new();
    for n in 0..3 {
        leftover.push(e.stat(&part_key(&multi.id, n)).await);
    }
    let claimed = e
        .svc
        .upload(upload_cmd(
            &art("art-replayed"),
            draft(),
            FileUpload::new(multi.id.clone()),
            good_specs(),
        ))
        .await
        .unwrap();
    assert!(matches!(first, UploadProgress::Complete { .. }) && replay == first);
    assert_eq!(
        stranger,
        Err(ArtworkError::UploadNotFound { id: single.id })
    );
    assert!(
        matches!(done, UploadProgress::Complete { .. }) && replay2 == done && reopened == opened
    );
    assert_eq!(
        middle,
        Err(ArtworkError::UploadAlreadyReceived { id: multi.id })
    );
    assert!(leftover.iter().all(Option::is_none));
    assert_eq!(
        claimed.latest_revision.file.original.sha256,
        Sha256::digest(&pdf3)
    );
}

#[tokio::test]
async fn a_one_part_upload_is_promoted_by_moving_its_verified_part_without_reading_it_back() {
    let e = env();
    let pdf = pdf();
    let ticket = e.begin(&pdf).await.unwrap();
    let done = e.send_part(&ticket, &pdf, 0).await.unwrap();
    let opened = e.opens.load(Ordering::SeqCst);
    let part0 = e.stat(&part_key(&ticket.id, 0)).await;
    let whole = e.read(&staging_key(&ticket.id)).await;
    assert!(parts_of(&ticket).count() == 1 && opened == 0);
    assert_eq!(
        done,
        UploadProgress::Complete {
            upload: ReceivedUpload {
                id: ticket.id.clone(),
                file_name: nes("flyer.pdf"),
                content: VerifiedContent {
                    format: FileFormat::Pdf,
                    size: size_of(&pdf),
                    sha256: Sha256::digest(&pdf)
                }
            }
        }
    );
    assert!(part0.is_none());
    assert_eq!(whole, pdf);
}

fn upload_of_part1(written: &BlobKey) -> Option<UploadId> {
    written
        .value()
        .strip_suffix(".part1")
        .and_then(|s| s.strip_prefix("staging/"))
        .map(UploadId::unchecked)
}

fn purge_mid_part(uploads: Arc<InMemoryStagedUploads>, _: Arc<InMemoryBlobStorage>) -> Hook {
    Arc::new(move |written: BlobKey| {
        let uploads = uploads.clone();
        Box::pin(async move {
            if let Some(id) = upload_of_part1(&written)
                && uploads.find(&id).await.is_some()
            {
                uploads.remove(&id).await;
            }
        })
    })
}

#[tokio::test]
async fn a_part_whose_upload_is_purged_while_its_bytes_are_stored_is_not_recorded_and_is_deleted() {
    let e = env_with(EnvConfig {
        policy: small_parts(),
        before_put: purge_mid_part,
        ..EnvConfig::default()
    });
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    let late = e.send_part(&ticket, &pdf3, 1).await;
    let record = e.uploads.find(&ticket.id).await;
    let bytes = e.stat(&part_key(&ticket.id, 1)).await;
    assert_eq!(late, Err(ArtworkError::UploadNotFound { id: ticket.id }));
    assert!(record.is_none() && bytes.is_none());
}

fn racing_to_next(uploads: Arc<InMemoryStagedUploads>, _: Arc<InMemoryBlobStorage>) -> Hook {
    racing(uploads, |p| StagedUploadState::receiving(p.next()))
}

fn racing_to_restart(uploads: Arc<InMemoryStagedUploads>, _: Arc<InMemoryBlobStorage>) -> Hook {
    racing(uploads, |_| StagedUploadState::receiving(PartNumber::FIRST))
}

fn racing(uploads: Arc<InMemoryStagedUploads>, to: fn(PartNumber) -> StagedUploadState) -> Hook {
    Arc::new(move |written: BlobKey| {
        let uploads = uploads.clone();
        Box::pin(async move {
            if let Some(id) = upload_of_part1(&written) {
                uploads
                    .transition(&id, &StagedUploadState::receiving(part(1)), &to(part(1)))
                    .await;
            }
        })
    })
}

#[tokio::test]
async fn a_part_losing_the_race_is_fine_when_it_got_the_upload_there_too_and_a_conflict_otherwise()
{
    let pdf3 = pdf3();
    let retried = env_with(EnvConfig {
        policy: small_parts(),
        before_put: racing_to_next,
        ..EnvConfig::default()
    });
    let t1 = retried.begin(&pdf3).await.unwrap();
    retried.send_part(&t1, &pdf3, 0).await.unwrap();
    let same_result = retried.send_part(&t1, &pdf3, 1).await;
    let restarted = env_with(EnvConfig {
        policy: small_parts(),
        before_put: racing_to_restart,
        ..EnvConfig::default()
    });
    let t2 = restarted.begin(&pdf3).await.unwrap();
    restarted.send_part(&t2, &pdf3, 0).await.unwrap();
    let conflict = restarted.send_part(&t2, &pdf3, 1).await;
    let state2 = restarted.state_of(&t2.id).await;
    assert_eq!(
        same_result,
        Ok(UploadProgress::PartStored {
            id: t1.id,
            next: part(2)
        })
    );
    assert_eq!(
        conflict,
        Err(ArtworkError::UnexpectedPart {
            id: t2.id,
            part: part(1),
            expected: PartNumber::FIRST
        })
    );
    assert_eq!(
        state2,
        Some(StagedUploadState::receiving(PartNumber::FIRST))
    );
}

#[tokio::test]
async fn an_upload_reserved_by_another_claim_cannot_be_claimed_and_the_other_uploads_are_released()
{
    let e = env();
    let original = e.stage().await;
    let preview = e.stage_preview().await;
    let busy = e.state_of(&preview).await.unwrap();
    let content = received_content(&busy);
    e.uploads
        .transition(&preview, &busy, &StagedUploadState::Claiming { content })
        .await;
    let lost = e
        .svc
        .upload(upload_cmd(
            &art("art-race"),
            draft(),
            FileUpload::with_preview(original.clone(), preview.clone()),
            good_specs(),
        ))
        .await;
    let orig_rec = e.state_of(&original).await;
    let alone = e
        .svc
        .upload(upload_cmd(
            &art("art-race"),
            draft(),
            FileUpload::new(original),
            good_specs(),
        ))
        .await
        .unwrap();
    assert_eq!(lost, Err(ArtworkError::UploadNotFound { id: preview }));
    assert!(matches!(orig_rec, Some(StagedUploadState::Received { .. })));
    assert!(alone.latest_revision.file.preview.is_none());
}

#[tokio::test]
async fn a_through_api_upload_that_never_completed_is_never_verified_from_the_store_at_claim_time()
{
    let e = env_policy(small_parts());
    let pdf3 = pdf3();
    let ticket = e.begin(&pdf3).await.unwrap();
    e.send_part(&ticket, &pdf3, 0).await.unwrap();
    // Bytes appear under the staging key without the parts having been received:
    e.blobs
        .put(
            &staging_key(&ticket.id),
            &MediaType::octet_stream(),
            stream_of(pdf3.clone()),
        )
        .await
        .unwrap();
    let claim = e
        .svc
        .upload(upload_cmd(
            &art("art-early"),
            draft(),
            FileUpload::new(ticket.id.clone()),
            good_specs(),
        ))
        .await;
    assert_eq!(
        claim,
        Err(ArtworkError::UploadNotReceived { id: ticket.id })
    );
}

#[tokio::test]
async fn an_owner_may_have_only_so_many_open_uploads_expired_and_other_owners_do_not_count() {
    let two = ArtworkStoragePolicy {
        max_open_uploads: 2,
        ..ArtworkStoragePolicy::default()
    };
    let pdf = pdf();
    let e = env_policy(two.clone());
    e.begin(&pdf).await.unwrap();
    e.begin(&pdf).await.unwrap();
    let third = e.begin(&pdf).await;
    let others = e.begin_as(&pdf, other(), UploadPurpose::Original).await;
    let lapsed = env_policy(ArtworkStoragePolicy {
        upload_ttl: chrono::Duration::zero(),
        ..two
    });
    lapsed.begin(&pdf).await.unwrap();
    lapsed.begin(&pdf).await.unwrap();
    let after_ttl = lapsed.begin(&pdf).await;
    assert_eq!(third, Err(ArtworkError::TooManyOpenUploads { max: 2 }));
    assert!(others.is_ok() && after_ttl.is_ok());
}

#[tokio::test]
async fn design_asset_uploads_are_claimed_into_their_content_addressed_key_and_deduplicated() {
    let e = env();
    let png = png();
    let dest = |sha: &mp_shared::Sha256Digest| BlobKey::new(format!("designs/assets/{sha}"));
    let u1 = e
        .stage_as(&png, guest(), UploadPurpose::DesignAsset)
        .await
        .unwrap();
    let (name, stored) = e
        .svc
        .claim_design_asset_upload(&u1, &guest(), &dest)
        .await
        .unwrap();
    let u2 = e
        .stage_as(&png, guest(), UploadPurpose::DesignAsset)
        .await
        .unwrap();
    let (_, again) = e
        .svc
        .claim_design_asset_upload(&u2, &guest(), &dest)
        .await
        .unwrap();
    let original = e.stage().await;
    let wrong = e
        .svc
        .claim_design_asset_upload(&original, &guest(), &dest)
        .await;
    assert_eq!(name.value(), "flyer.pdf");
    assert_eq!(
        stored.key,
        key(&format!("designs/assets/{}", Sha256::digest(&png)))
    );
    assert_eq!(stored, again);
    assert_eq!(e.read(&stored.key).await, png);
    assert!(e.uploads.find(&u1).await.is_none() && e.uploads.find(&u2).await.is_none());
    assert!(e.stat(&staging_key(&u2)).await.is_none());
    assert_eq!(
        wrong,
        Err(ArtworkError::UploadPurposeMismatch {
            id: original,
            expected: UploadPurpose::DesignAsset
        })
    );
}

#[tokio::test]
async fn attach_design_snapshot_only_touches_design_studio_artwork() {
    let e = env();
    let u = e.stage().await;
    let design = mp_shared::DesignId::unchecked("design-1");
    let view = e
        .svc
        .upload(UploadArtworkCmd {
            source: ArtworkSource::DesignStudio {
                design_id: design.clone(),
                snapshot_id: None,
            },
            ..upload_cmd(&art("art-ds"), draft(), FileUpload::new(u), good_specs())
        })
        .await
        .unwrap();
    let snap = mp_shared::DesignSnapshotId::unchecked("dsnap-1");
    let attached = e.svc.attach_design_snapshot(&view.id, &snap).await.unwrap();
    assert_eq!(
        attached.source,
        ArtworkSource::DesignStudio {
            design_id: design,
            snapshot_id: Some(snap.clone())
        }
    );
    e.upload_pdf(&art("art-cu"), draft(), good_specs())
        .await
        .unwrap();
    let untouched = e
        .svc
        .attach_design_snapshot(&art("art-cu"), &snap)
        .await
        .unwrap();
    assert_eq!(untouched.source, ArtworkSource::CustomerUpload {});
    let rerun = e
        .svc
        .run_preflight(&art("art-cu"), &a5_req())
        .await
        .unwrap();
    assert_eq!(rerun.status, ArtworkStatus::PreflightPassed {});
}

#[test]
fn the_staging_area_is_recognised_by_its_first_segment_whatever_its_case() {
    assert!(
        StagingArea::contains(&key("staging/upl_1"))
            && StagingArea::contains(&key("Staging/upl_1.part0"))
    );
    assert!(StagingArea::contains(&key("STAGING/x")) && StagingArea::contains(&key("staging")));
    assert!(
        !StagingArea::contains(&key("artwork/staging/x"))
            && !StagingArea::contains(&key("stagingx/y"))
    );
}

#[test]
fn storage_policy_defaults_are_sane_b2b_gets_more_content_rules_follow_purpose_and_declared_size() {
    let p = ArtworkStoragePolicy::default();
    assert!(!p.allowed_formats.is_empty() && p.standard.max_revisions_per_artwork >= 1);
    assert!(p.b2b.max_file_bytes > p.standard.max_file_bytes);
    assert!(p.b2b.max_revisions_per_artwork > p.standard.max_revisions_per_artwork);
    assert!(
        p.revision_cap(Uploader::B2b) == Some(p.b2b.max_revisions_per_artwork)
            && p.revision_cap(Uploader::Staff).is_none()
    );
    assert_eq!(
        p.max_file_bytes(UploadPurpose::Original, Uploader::Staff),
        p.b2b.max_file_bytes
    );
    assert_eq!(
        p.max_file_bytes(UploadPurpose::Preview, Uploader::Staff),
        p.max_preview_bytes
    );
    assert!(
        p.upload_part_size.to_bytes() >= FileFormat::SNIFF_BYTES as i64
            && p.upload_part_size < p.standard.max_file_bytes
    );
    assert_eq!(
        UploadParts::new(p.b2b.max_file_bytes, p.upload_part_size).count(),
        13
    );
    let rules = p.content_rules(UploadPurpose::Preview, ByteSize::mib(1));
    assert_eq!(
        rules.allowed_formats,
        p.preview_formats.iter().copied().collect()
    );
    assert!(rules.limit() == ByteSize::mib(1) && rules.max_svg_size == p.max_svg_bytes);
    assert_eq!(
        p.content_rules(UploadPurpose::Original, ByteSize::mib(1))
            .allowed_formats,
        p.allowed_formats.iter().copied().collect()
    );
}
