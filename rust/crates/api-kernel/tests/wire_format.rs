//! Round trips of every fixture in `rust/fixtures/api-kernel/` (exported from the Scala `ApiKernelCodecs`) and of
//! the BFF error envelopes, plus the upload-wire mappings.

use mp_api_kernel::*;
use mp_artwork::{PartNumber, UploadId, UploadProgress, UploadTarget, UploadTicket};
use mp_shared::testing::*;
use mp_shared::{ByteSize, PresignedRequest, TransferMethod};
use pretty_assertions::assert_eq;
use serde_json::{Value, json};

#[test]
fn every_api_kernel_fixture_file_is_covered() {
    let covered = [
        "BeginUploadRequest.json",
        "HealthStatus.json",
        "UploadInstruction.json",
        "UploadReceipt.json",
    ];
    let dir = fixtures_dir().join("api-kernel");
    for entry in std::fs::read_dir(&dir).unwrap() {
        let name = entry.unwrap().file_name().to_string_lossy().into_owned();
        assert!(
            covered.contains(&name.as_str()),
            "fixture api-kernel/{name} has no round-trip test"
        );
    }
}

#[test]
fn begin_upload_request() {
    assert_json_roundtrip_all::<BeginUploadRequest>("api-kernel/BeginUploadRequest.json");
}

#[test]
fn health_status() {
    assert_json_roundtrip_all::<HealthStatus>("api-kernel/HealthStatus.json");
}

#[test]
fn upload_instruction() {
    assert_json_roundtrip_all::<UploadInstruction>("api-kernel/UploadInstruction.json");
}

#[test]
fn upload_receipt() {
    assert_json_roundtrip_all::<UploadReceipt>("api-kernel/UploadReceipt.json");
}

/// The `kind` discriminator is the first field, as jsoniter writes it.
#[test]
fn kind_is_written_first() {
    let receipt = UploadReceipt::PartStored {
        upload_id: UploadId::unchecked("upl_0123456789abcdef0123456789abcdef"),
        next_part: PartNumber::unchecked(1),
    };
    assert_eq!(
        serde_json::to_string(&receipt).unwrap(),
        r#"{"kind":"partStored","uploadId":"upl_0123456789abcdef0123456789abcdef","nextPart":1}"#
    );
}

#[test]
fn bff_error_envelopes_round_trip() {
    for file in [
        "storefront/ApiError-StorefrontError.json",
        "backoffice/ApiError-BackofficeError.json",
    ] {
        assert_json_roundtrip_all::<ApiError<Value>>(file);
        // message first, like the Scala codec
        for v in read_fixture(file).as_array().unwrap() {
            let env: ApiError<Value> = serde_json::from_value(v.clone()).unwrap();
            assert!(
                serde_json::to_string(&env)
                    .unwrap()
                    .starts_with("{\"message\":")
            );
        }
    }
}

fn instant(s: &str) -> mp_shared::Instant {
    s.parse().unwrap()
}

#[test]
fn upload_instruction_of_ticket() {
    let id = UploadId::unchecked("upl_cb35d86db74c453796e0e057794f022f");
    let through_api = UploadTicket {
        id: id.clone(),
        target: UploadTarget::ThroughApi {
            part_size: ByteSize::kib(4),
        },
        size: ByteSize::bytes(9015),
        expires_at: instant("2025-06-16T12:01:13Z"),
    };
    let parts = UploadInstruction::of(&through_api, |id| {
        format!(
            "/api/v1/storefront/uploads/{}/parts/",
            conventions::segment(id.value())
        )
    });
    // the first sample of the Scala fixture
    let expected = read_fixture("api-kernel/UploadInstruction.json")[0].clone();
    assert_eq!(serde_json::to_value(&parts).unwrap(), expected);
    assert_eq!(parts.upload_id(), &id);

    let direct = UploadTicket {
        target: UploadTarget::Direct {
            request: PresignedRequest {
                method: TransferMethod::Put,
                url: "https://store.example/obj".into(),
                headers: [("x-goog-meta".to_string(), "1".to_string())].into(),
                expires_at: instant("2025-06-16T13:00:00Z"),
            },
        },
        ..through_api
    };
    assert_eq!(
        serde_json::to_value(UploadInstruction::of(&direct, |_| unreachable!())).unwrap(),
        json!({"kind": "single", "uploadId": id.value(), "method": "PUT", "url": "https://store.example/obj",
               "headers": {"x-goog-meta": "1"}, "expiresAt": "2025-06-16T13:00:00Z"})
    );
}

#[test]
fn upload_receipt_progress_round_trip() {
    for v in read_fixture("api-kernel/UploadReceipt.json")
        .as_array()
        .unwrap()
    {
        let receipt: UploadReceipt = serde_json::from_value(v.clone()).unwrap();
        let progress: UploadProgress = receipt.progress();
        assert_eq!(UploadReceipt::of(&progress), receipt);
    }
}
