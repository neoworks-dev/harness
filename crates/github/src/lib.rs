//! GitHub for neo's apps (the terminal's and the desktop's): what to ask the `gh` CLI for
//! ([`gh`], which reads freely and writes only what an allowlist names), what it answers
//! ([`model`]) and the text block that hands an issue or pull request to the model
//! ([`format`]). [`fetch`] runs the usual asks end to end, and [`commands`] answers them as
//! JSON for the desktop app and for the `neo-github` binary the daemon runs.

pub mod commands;
pub mod fetch;
pub mod format;
pub mod gh;
pub mod model;
mod text;

#[cfg(any(test, feature = "fixtures"))]
pub mod fixtures;

pub use text::strip_comments;

#[cfg(test)]
mod tests;
