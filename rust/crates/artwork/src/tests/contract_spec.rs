//! Port of `modules/artwork/02-o-db/src/test/scala/mpbuilder/artwork/db/ArtworkRepositoryContractSpec.scala`: the
//! same scenarios against the in-memory and the PostgreSQL adapters.

use std::sync::Arc;

use pretty_assertions::assert_eq;

use mp_shared::time::Instant;
use mp_shared::{
    ArtworkId, ByteSize, CustomerId, EmployeeId, FileFormat, GuestId, NonEmptyString,
    NonNegativeMm, OrderId, Sha256, Shopper, VerifiedContent,
};

use crate::core::staged::{
    InMemoryStagedUploads, StagedUpload, StagedUploadRepository, StagedUploadState, UploadTransfer,
};
use crate::core::submission::{ArtworkRepository, ArtworkSubmission};
use crate::memory::InMemoryArtworkRepository;
use crate::*;

/// `SampleArtworks.submissions`, as exported to the demo data.
fn seeds() -> Vec<ArtworkSubmission> {
    let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../demo-data/data/artwork-submissions.json");
    serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap()
}

fn t0() -> Instant {
    "2026-04-01T08:00:00Z".parse().unwrap()
}

fn secs(n: i64) -> chrono::Duration {
    chrono::Duration::seconds(n)
}

async fn postgres() -> mp_platform_db::Database {
    mp_platform_db::testing::fresh_database([crate::db::migrations()]).await
}

// ── Submissions ───────────────────────────────────────────────────────────────────

async fn sample_submissions_round_trip(repo: Arc<dyn ArtworkRepository>) {
    let seeds = seeds();
    for s in &seeds {
        repo.save(s).await;
    }
    for s in &seeds {
        assert_eq!(repo.find_by_id(&s.id).await.as_ref(), Some(s));
    }
}

async fn changes_revisions_and_preflight_round_trip(repo: Arc<dyn ArtworkRepository>) {
    let base = seeds().remove(0);
    let req = PreflightRequirement::new(
        base.latest().extracted_specs.trim_size,
        NonNegativeMm::unchecked_int(3),
    );
    let changes = base
        .request_changes(NonEmptyString::unchecked("Bleed missing"))
        .unwrap();
    let revised = changes
        .add_revision(
            base.latest().file.clone(),
            base.latest().extracted_specs.clone(),
            None,
            t0(),
            None,
        )
        .unwrap()
        .with_preflight(&req, t0() + secs(5));
    let approved = revised
        .approve(EmployeeId::unchecked("emp-3"), true, t0() + secs(10))
        .unwrap();
    let rejected = ArtworkSubmission {
        id: ArtworkId::unchecked("art-rej"),
        ..base.clone()
    }
    .reject(NonEmptyString::unchecked("Wrong product"))
    .unwrap();

    repo.save(&changes).await;
    assert_eq!(repo.find_by_id(&base.id).await, Some(changes));
    repo.save(&revised).await;
    assert_eq!(repo.find_by_id(&base.id).await, Some(revised));
    repo.save(&approved).await;
    assert_eq!(repo.find_by_id(&base.id).await, Some(approved));
    repo.save(&rejected).await;
    assert_eq!(repo.find_by_id(&rejected.id).await, Some(rejected));
}

async fn find_by_owner_distinguishes_guests_customers_and_order_lines(
    repo: Arc<dyn ArtworkRepository>,
) {
    let base = seeds().remove(0);
    let guest = ArtworkOwner::draft(Shopper::guest(GuestId::unchecked("guest-42")));
    let customer = ArtworkOwner::draft(Shopper::customer(CustomerId::unchecked("guest-42")));
    let with = |id: &str, owner: ArtworkOwner| ArtworkSubmission {
        id: ArtworkId::unchecked(id),
        owner,
        ..base.clone()
    };
    let line = |i| ArtworkOwner::order_line(OrderId::unchecked("ord-x"), i);
    let draft = with("art-draft-x", guest.clone());
    let cust = with("art-draft-c", customer.clone());
    let line0 = with("art-l0", line(0));
    let line1 = with("art-l1", line(1));
    for s in [&draft, &cust, &line0, &line1] {
        repo.save(s).await;
    }
    let ids = |v: Vec<ArtworkSubmission>| v.into_iter().map(|s| s.id).collect::<Vec<_>>();
    assert_eq!(
        ids(repo.find_by_owner(&guest).await),
        vec![draft.id.clone()]
    );
    assert_eq!(
        ids(repo.find_by_owner(&customer).await),
        vec![cust.id.clone()]
    );
    assert_eq!(
        ids(repo.find_by_owner(&line(1)).await),
        vec![line1.id.clone()]
    );
    repo.delete(&draft.id).await;
    assert!(repo.find_by_owner(&guest).await.is_empty());
}

/// Not in the Scala spec: `NUMERIC` round trips keep the scale of zero (`mp_platform_db::Numeric`), so a zero bleed
/// reads back as `"0.00"` (the in-memory adapter's wire JSON), not `"0"`.
async fn a_zero_bleed_keeps_its_scale(repo: Arc<dyn ArtworkRepository>) {
    let mut json = serde_json::to_value(seeds().remove(0)).unwrap();
    for r in json["revisions"].as_array_mut().unwrap() {
        r["extractedSpecs"]["bleed"] = serde_json::json!("0.00");
    }
    let zero_bleed: ArtworkSubmission = serde_json::from_value(json).unwrap();
    repo.save(&zero_bleed).await;
    let back = repo
        .find_by_id(&zero_bleed.id)
        .await
        .expect("saved artwork");
    let back_json = serde_json::to_value(&back).unwrap();
    for r in back_json["revisions"].as_array().unwrap() {
        assert_eq!(r["extractedSpecs"]["bleed"], serde_json::json!("0.00"));
    }
    assert_eq!(back, zero_bleed);
}

fn memory_repo() -> Arc<dyn ArtworkRepository> {
    Arc::new(InMemoryArtworkRepository::new(Vec::new()))
}

async fn postgres_repo() -> Arc<dyn ArtworkRepository> {
    crate::db::repository(postgres().await)
}

#[tokio::test]
async fn in_memory_sample_submissions_round_trip() {
    sample_submissions_round_trip(memory_repo()).await;
}
#[tokio::test]
async fn postgres_sample_submissions_round_trip() {
    sample_submissions_round_trip(postgres_repo().await).await;
}
#[tokio::test]
async fn in_memory_status_changes_new_revisions_and_reevaluated_preflight_round_trip() {
    changes_revisions_and_preflight_round_trip(memory_repo()).await;
}
#[tokio::test]
async fn postgres_status_changes_new_revisions_and_reevaluated_preflight_round_trip() {
    changes_revisions_and_preflight_round_trip(postgres_repo().await).await;
}
#[tokio::test]
async fn in_memory_a_zero_bleed_keeps_its_scale() {
    a_zero_bleed_keeps_its_scale(memory_repo()).await;
}
#[tokio::test]
async fn postgres_a_zero_bleed_keeps_its_scale() {
    a_zero_bleed_keeps_its_scale(postgres_repo().await).await;
}
#[tokio::test]
async fn in_memory_find_by_owner_distinguishes_guest_drafts_customer_drafts_and_order_lines() {
    find_by_owner_distinguishes_guests_customers_and_order_lines(memory_repo()).await;
}
#[tokio::test]
async fn postgres_find_by_owner_distinguishes_guest_drafts_customer_drafts_and_order_lines() {
    find_by_owner_distinguishes_guests_customers_and_order_lines(postgres_repo().await).await;
}

#[tokio::test]
async fn postgres_seed_if_empty_seeds_once() {
    let db = postgres().await;
    assert!(crate::db::seed_if_empty(&db, &seeds()).await);
    assert!(!crate::db::seed_if_empty(&db, &seeds()).await);
    let repo = crate::db::repository(db);
    for s in seeds() {
        assert_eq!(repo.find_by_id(&s.id).await, Some(s));
    }
}

// ── Staged uploads ────────────────────────────────────────────────────────────────

fn staged(
    n: u32,
    owner: UploadOwner,
    expires_at: Instant,
    transfer: UploadTransfer,
) -> StagedUpload {
    StagedUpload {
        id: UploadId::unchecked(format!("upl_{n:032x}")),
        owner,
        purpose: if n.is_multiple_of(2) {
            UploadPurpose::Original
        } else {
            UploadPurpose::Preview
        },
        file_name: NonEmptyString::unchecked(format!("file-{n}.pdf")),
        declared_size: ByteSize::from_bytes(1000 + n as i64),
        transfer,
        state: StagedUploadState::receiving(PartNumber::FIRST),
        created_at: t0(),
        expires_at,
    }
}

fn through_api() -> UploadTransfer {
    UploadTransfer::ThroughApi {
        part_size: ByteSize::bytes(512),
    }
}

struct Fixture {
    guest: StagedUpload,
    customer: StagedUpload,
    staff: StagedUpload,
    content: VerifiedContent,
    other: VerifiedContent,
}

fn fixture() -> Fixture {
    let guest_owner = UploadOwner::shopper(Shopper::guest(GuestId::unchecked("guest-1")));
    Fixture {
        guest: staged(1, guest_owner, t0() + secs(60), through_api()),
        customer: staged(
            2,
            UploadOwner::shopper(Shopper::customer(CustomerId::unchecked("cust-1"))),
            t0() + secs(120),
            through_api(),
        ),
        staff: staged(
            3,
            UploadOwner::staff(EmployeeId::unchecked("emp-1")),
            t0() + secs(180),
            UploadTransfer::Direct,
        ),
        content: VerifiedContent {
            format: FileFormat::Pdf,
            size: ByteSize::from_bytes(1002),
            sha256: Sha256::digest(b"x"),
        },
        other: VerifiedContent {
            format: FileFormat::Png,
            size: ByteSize::from_bytes(1002),
            sha256: Sha256::digest(b"y"),
        },
    }
}

fn receiving(n: i32) -> StagedUploadState {
    StagedUploadState::receiving(PartNumber::new(n).unwrap())
}

async fn uploads_round_trip(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    let all = [&f.guest, &f.customer, &f.staff];
    for u in all {
        repo.insert(u).await;
    }
    for u in all {
        assert_eq!(repo.find(&u.id).await.as_ref(), Some(u));
    }
    let received = StagedUploadState::Received {
        content: f.content.clone(),
    };
    let claiming = StagedUploadState::Claiming {
        content: f.content.clone(),
    };
    repo.transition(&f.guest.id, &receiving(0), &receiving(2))
        .await;
    repo.transition(&f.customer.id, &receiving(0), &received)
        .await;
    repo.transition(&f.staff.id, &receiving(0), &claiming).await;
    let mut states = Vec::new();
    for u in all {
        states.push(repo.find(&u.id).await.map(|u| u.state));
    }
    assert_eq!(
        states,
        vec![Some(receiving(2)), Some(received), Some(claiming)]
    );
    let none = repo
        .find(&UploadId::unchecked(format!("upl_{}", "f".repeat(32))))
        .await;
    assert!(none.is_none());
}

async fn transition_is_a_compare_and_set(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    let id = &f.guest.id;
    let received = |c: &VerifiedContent| StagedUploadState::Received { content: c.clone() };
    let claiming = |c: &VerifiedContent| StagedUploadState::Claiming { content: c.clone() };
    repo.insert(&f.guest).await;
    let advanced = repo.transition(id, &receiving(0), &receiving(1)).await;
    let stale = repo.transition(id, &receiving(0), &receiving(5)).await;
    let same = repo.transition(id, &receiving(1), &receiving(1)).await;
    let rec = repo
        .transition(id, &receiving(1), &received(&f.content))
        .await;
    let wrong_c = repo
        .transition(id, &received(&f.other), &claiming(&f.other))
        .await;
    let claim = repo
        .transition(id, &received(&f.content), &claiming(&f.content))
        .await;
    let twice = repo
        .transition(id, &received(&f.content), &claiming(&f.content))
        .await;
    let released = repo
        .transition(id, &claiming(&f.content), &received(&f.content))
        .await;
    let restart = repo
        .transition(id, &received(&f.content), &receiving(0))
        .await;
    assert!(
        advanced && !stale && same && rec && !wrong_c && claim && !twice && released && restart
    );
    assert_eq!(repo.find(id).await, Some(f.guest));
}

async fn a_removed_upload_is_never_resurrected(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    repo.insert(&f.guest).await;
    let removed = repo.remove(&f.guest.id).await;
    let moved = repo
        .transition(&f.guest.id, &receiving(0), &receiving(1))
        .await;
    let back = repo.find(&f.guest.id).await;
    let unknown = repo
        .transition(
            &UploadId::unchecked(format!("upl_{}", "e".repeat(32))),
            &receiving(0),
            &receiving(1),
        )
        .await;
    assert!(removed && !moved && back.is_none() && !unknown);
}

async fn count_open_counts_unexpired(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    let guest2 = staged(4, f.guest.owner.clone(), t0() + secs(30), through_api());
    for u in [&f.guest, &guest2, &f.customer, &f.staff] {
        repo.insert(u).await;
    }
    assert_eq!(repo.count_open(&f.guest.owner, t0()).await, 2);
    assert_eq!(repo.count_open(&f.guest.owner, t0() + secs(30)).await, 1);
    assert_eq!(repo.count_open(&f.guest.owner, t0() + secs(60)).await, 0);
    assert_eq!(repo.count_open(&f.staff.owner, t0()).await, 1);
    let nobody = UploadOwner::staff(EmployeeId::unchecked("emp-9"));
    assert_eq!(repo.count_open(&nobody, t0()).await, 0);
}

async fn transfer_owner_moves_only_the_owners_uploads(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    let guest2 = staged(4, f.guest.owner.clone(), t0() + secs(60), through_api());
    let other = staged(
        5,
        UploadOwner::shopper(Shopper::guest(GuestId::unchecked("guest-9"))),
        t0() + secs(60),
        through_api(),
    );
    let to = UploadOwner::shopper(Shopper::customer(CustomerId::unchecked("cust-7")));
    let all = [&f.guest, &guest2, &other, &f.staff];
    for u in all {
        repo.insert(u).await;
    }
    assert_eq!(repo.transfer_owner(&f.guest.owner, &to).await, 2);
    let mut owners = Vec::new();
    for u in all {
        owners.push(repo.find(&u.id).await.unwrap().owner);
    }
    assert_eq!(owners, vec![to.clone(), to, other.owner, f.staff.owner]);
}

async fn remove_once_and_expired(repo: Arc<dyn StagedUploadRepository>) {
    let f = fixture();
    for u in [&f.guest, &f.customer, &f.staff] {
        repo.insert(u).await;
    }
    let first = repo.remove(&f.guest.id).await;
    let second = repo.remove(&f.guest.id).await;
    let gone = repo.find(&f.guest.id).await;
    let expired: Vec<UploadId> = repo
        .expired(t0() + secs(120))
        .await
        .into_iter()
        .map(|u| u.id)
        .collect();
    assert!(first && !second && gone.is_none());
    assert_eq!(expired, vec![f.customer.id]);
}

fn memory_uploads() -> Arc<dyn StagedUploadRepository> {
    Arc::new(InMemoryStagedUploads::new())
}

async fn postgres_uploads() -> Arc<dyn StagedUploadRepository> {
    crate::db::staged_uploads(postgres().await)
}

macro_rules! both {
    ($scenario:ident, $mem:ident, $pg:ident) => {
        #[tokio::test]
        async fn $mem() {
            $scenario(memory_uploads()).await;
        }
        #[tokio::test]
        async fn $pg() {
            $scenario(postgres_uploads().await).await;
        }
    };
}

both!(
    uploads_round_trip,
    staged_uploads_in_memory_round_trip_in_every_state_transfer_and_owner_kind,
    staged_uploads_postgres_round_trip_in_every_state_transfer_and_owner_kind
);
both!(
    transition_is_a_compare_and_set,
    staged_uploads_in_memory_transition_is_a_compare_and_set_that_rewrites_nothing_else,
    staged_uploads_postgres_transition_is_a_compare_and_set_that_rewrites_nothing_else
);
both!(
    a_removed_upload_is_never_resurrected,
    staged_uploads_in_memory_a_removed_upload_is_never_resurrected,
    staged_uploads_postgres_a_removed_upload_is_never_resurrected
);
both!(
    count_open_counts_unexpired,
    staged_uploads_in_memory_count_open_counts_an_owners_unexpired_uploads,
    staged_uploads_postgres_count_open_counts_an_owners_unexpired_uploads
);
both!(
    transfer_owner_moves_only_the_owners_uploads,
    staged_uploads_in_memory_transfer_owner_moves_only_the_given_owners_uploads,
    staged_uploads_postgres_transfer_owner_moves_only_the_given_owners_uploads
);
both!(
    remove_once_and_expired,
    staged_uploads_in_memory_remove_succeeds_once_and_expired_lists_due_uploads,
    staged_uploads_postgres_remove_succeeds_once_and_expired_lists_due_uploads
);

/// The whole service over PostgreSQL: begin → parts → claim → review, like the in-memory domain spec.
#[tokio::test]
async fn postgres_service_end_to_end() {
    let db = postgres().await;
    let blobs = Arc::new(mp_shared::InMemoryBlobStorage::new());
    let svc = crate::db::service(
        db,
        mp_shared::EventBus::new(),
        blobs,
        ArtworkStoragePolicy {
            upload_part_size: ByteSize::bytes(FileFormat::SNIFF_BYTES as i64),
            ..ArtworkStoragePolicy::default()
        },
        None,
    );
    let owner = UploadOwner::shopper(Shopper::guest(GuestId::unchecked("guest-1")));
    let pdf = format!("%PDF-1.7\n{}\n%%EOF", "z".repeat(9000)).into_bytes();
    let ticket = svc
        .begin_upload(BeginUploadCmd {
            owner: owner.clone(),
            purpose: UploadPurpose::Original,
            file_name: NonEmptyString::unchecked("flyer.pdf"),
            size: ByteSize::from_bytes(pdf.len() as i64),
            uploader: Uploader::Standard,
        })
        .await
        .unwrap();
    let parts = UploadParts::new(ticket.size, ByteSize::bytes(FileFormat::SNIFF_BYTES as i64));
    let mut last = None;
    for p in parts.all() {
        let off = parts.offset_of(p) as usize;
        let end = (off + FileFormat::SNIFF_BYTES).min(pdf.len());
        last = Some(
            svc.receive_upload(
                &ticket.id,
                &owner,
                p,
                mp_shared::blob::stream_of(pdf[off..end].to_vec()),
            )
            .await
            .unwrap(),
        );
    }
    assert!(matches!(last, Some(UploadProgress::Complete { .. })));
    let id = ArtworkId::unchecked("art-pg");
    let view = svc
        .upload(UploadArtworkCmd {
            artwork_id: id.clone(),
            owner: ArtworkOwner::draft(Shopper::guest(GuestId::unchecked("guest-1"))),
            component_key: mp_shared::ComponentKey::main(),
            file: FileUpload::new(ticket.id.clone()),
            extracted_specs: ExtractedFileSpecs {
                resolution_dpi: 300,
                trim_size: mp_shared::Dimension2D::a5(),
                bleed: NonNegativeMm::unchecked_int(3),
                color_space: ColorSpace::CMYK,
                page_count: 1,
                fonts_embedded: true,
                has_unflattened_transparency: false,
            },
            requirement: None,
            uploader: Uploader::Standard,
            uploaded_by: owner,
            version_index: 1,
            source: ArtworkSource::default(),
        })
        .await
        .unwrap();
    assert_eq!(
        view.latest_revision.file.original.sha256,
        Sha256::digest(&pdf)
    );
    let approved = svc
        .approve(&id, &EmployeeId::unchecked("emp-1"), false)
        .await
        .unwrap();
    assert_eq!(svc.get_by_id(&id).await.unwrap(), approved);
    assert_eq!(svc.purge_expired_uploads().await, 0);
}
