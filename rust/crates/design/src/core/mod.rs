//! Scala `core/DesignCore.scala`: outbound persistence ports, the service implementations and the background
//! production-PDF dispatcher.

mod dispatcher;
mod production_service;
mod repositories;
mod service;

pub use dispatcher::ProductionPdfDispatcher;
pub use production_service::DesignProductionServiceLive;
pub(crate) use repositories::{
    DesignAssetRepository, DesignRepository, DesignSnapshotRepository, ProductionOutputRepository,
};
pub use service::DesignServiceLive;
