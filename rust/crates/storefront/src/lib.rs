#![allow(clippy::result_large_err)]
//! `mp-storefront` — Rust port of the Storefront BFF (`modules/storefront/{01-c-api, 01-c-core, 01-i-http-api,
//! 02-i-http}`): the [`StorefrontFacade`] port and its models, the [`StorefrontFacadeLive`] orchestration over the
//! context services, the translators and currency conversion, and the axum routes (`http::routes`) that serve
//! `/api/v1/storefront` byte-compatibly with the Scala zio-http server. See `README.md`.

pub mod currency;
pub mod facade;
pub mod http;
pub mod live;
pub mod models;
pub mod translators;

pub use currency::{CurrencyConversionService, ExchangeRateProvider, HardcodedExchangeRates};
pub use facade::StorefrontFacade;
pub use live::StorefrontFacadeLive;
pub use models::*;
