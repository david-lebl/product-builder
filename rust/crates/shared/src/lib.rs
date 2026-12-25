//! mp-shared — Rust port of `modules/shared` (+ the shared codecs of `modules/json/SharedCodecs.scala` and the
//! generic helpers of `JsonSupport.scala`). See `README.md` for the cheat sheet on modelling Scala types.

pub mod blob;
pub mod byte_size;
pub mod cached_value;
pub mod common;
pub mod content_ingest;
pub mod decimal;
pub mod event_bus;
pub mod file_format;
pub mod id_sequence;
pub mod ids;
pub mod measurement;
pub mod money;
pub mod named_enum;
pub mod non_empty;
pub mod sha256;
pub mod shopper;
pub mod testing;
pub mod time;
pub mod validation;

pub use blob::{
    BlobContent, BlobError, BlobInfo, BlobKey, BlobStorage, ByteStream, ContentRejection,
    DirectUploads, InMemoryBlobStorage, MediaType, PresignedRequest, TransferMethod,
};
pub use byte_size::ByteSize;
pub use cached_value::CachedValue;
pub use common::{
    Address, CustomerSegment, CustomerTier, EmailAddress, Language, LocalizedString,
    ManufacturingSpeed, NonEmptyString, Version,
};
pub use content_ingest::{ContentIngest, ContentRules, VerifiedContent};
pub use event_bus::{
    AsAny, DomainEvent, EventBus, EventHandler, HandlerAlreadyRegistered, HandlerOutcome,
    Subscription, event_type,
};
pub use file_format::FileFormat;
pub use id_sequence::{IdSequence, InMemoryIdSequence};
pub use ids::{
    ArtworkId, CategoryId, ComponentKey, CustomerId, DesignId, DesignSnapshotId, DiscountCodeId,
    EmployeeId, FinishId, GuestId, JobId, MachineId, MaterialId, OrderId, PricelistId,
    PrintingMethodId, QuoteId, StockFormatId,
};
pub use measurement::{
    Dimension2D, Dimension3D, Grams, NonNegativeMm, PaperWeight, PositiveMm, Quantity,
    SquareMeters, VersionCount,
};
pub use money::{Currency, Money, Percentage, Price, TaxRate};
pub use non_empty::NonEmptyVec;
pub use sha256::{Sha256, Sha256Digest, Sha256State};
pub use shopper::Shopper;
pub use time::{Instant, ManualClock};

#[doc(hidden)]
pub mod __private {
    pub use rust_decimal::Decimal;
    pub use serde;
}
