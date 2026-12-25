//! Implementation (Scala `mpbuilder.catalog.core`, `private[catalog]`): the service, the repository port and the
//! pure configuration / rule / geometry engines.

pub(crate) mod configuration_engine;
pub(crate) mod geometry_resolver;
pub(crate) mod repository;
pub(crate) mod rule_engine;
pub(crate) mod service_live;

pub(crate) use repository::CatalogRepository;
pub(crate) use service_live::CatalogServiceLive;

/// Scala `Validation[CatalogError, A]`: all errors, in order.
pub(crate) type Validated<A> = Result<A, Vec<crate::CatalogError>>;
