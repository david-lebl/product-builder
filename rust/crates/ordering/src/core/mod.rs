//! Implementation (Scala `mpbuilder.ordering.core`): the cart & order aggregates, totals, the `OrderSearch`
//! reference semantics, the repository ports and the live services.

pub(crate) mod cart;
pub(crate) mod live;
pub mod order;
pub(crate) mod repos;
pub(crate) mod search;
pub(crate) mod totals;

pub use order::Order;
