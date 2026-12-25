//! Scala `CompanyRegistry.scala`: Czech business identifiers (IČO / DIČ), the `CompanyRegistry` outbound port and
//! its combinators (`in_memory`, `or_else`, `cached`).

use std::collections::HashMap;
use std::fmt;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_shared::time::{self, Instant};
use mp_shared::{Address, NonEmptyString};
use serde::{Deserialize, Serialize};

use crate::model::{CompanyProfile, CustomerError};

/// Java's `\s` (ASCII whitespace: space, `\t`, `\n`, `\x0B`, `\f`, `\r`).
pub(crate) fn is_java_ws(c: char) -> bool {
    matches!(c, ' ' | '\t' | '\n' | '\u{0B}' | '\u{0C}' | '\r')
}

/// Java `String.trim` (strips chars `<= ' '`).
pub(crate) fn java_trim(s: &str) -> &str {
    s.trim_matches(|c: char| c <= ' ')
}

// ── Czech business identifiers ───────────────────────────────────────────────

/// A Czech company registration number (IČO): exactly 8 digits whose last digit is the mod-11 check digit of the
/// first seven (weights 8…2). Whitespace is ignored on input.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct Ico(String);

impl Ico {
    pub fn new(raw: &str) -> Result<Ico, String> {
        let s = CzechBusinessIds::compact(raw);
        if s.len() != 8 || !s.bytes().all(|b| b.is_ascii_digit()) {
            Err(format!("IČO must have exactly 8 digits, got '{raw}'"))
        } else if Ico::check_digit(&s[..7]) != u32::from(s.as_bytes()[7] - b'0') {
            Err(format!("IČO '{s}' has an invalid check digit"))
        } else {
            Ok(Ico(s))
        }
    }

    /// Scala `Ico.unsafe`: compacted, not validated.
    pub fn unchecked(raw: &str) -> Ico {
        Ico(CzechBusinessIds::compact(raw))
    }

    /// The mod-11 check digit of the first 7 IČO digits (remainder 0 → 1, remainder 1 → 0, otherwise 11 − remainder).
    pub fn check_digit(first7: &str) -> u32 {
        let sum: u32 = first7
            .chars()
            .zip((2..=8).rev())
            .map(|(c, w)| c.to_digit(10).unwrap_or(0) * w)
            .sum();
        (11 - sum % 11) % 10
    }

    pub fn value(&self) -> &str {
        &self.0
    }
}

impl fmt::Display for Ico {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

/// Normalisation & validation of Czech company identifiers (IČO, DIČ), shared by the write paths (registration,
/// profile edits, checkout). Rules only apply to Czech companies (billing country `CZ`): foreign registration and
/// VAT numbers are kept as typed (just compacted).
pub struct CzechBusinessIds;

impl CzechBusinessIds {
    /// Strips all whitespace and upper-cases (`"cz 2707 4358"` → `"CZ27074358"`).
    pub fn compact(raw: &str) -> String {
        raw.chars()
            .filter(|c| !is_java_ws(*c))
            .collect::<String>()
            .to_uppercase()
    }

    pub fn is_czech(country_code: &str) -> bool {
        java_trim(country_code).eq_ignore_ascii_case("CZ")
    }

    /// A Czech VAT id (DIČ): `CZ` + 8 digits (legal entities) or 9–10 digits (natural persons).
    pub fn validate_dic(raw: &str) -> Result<String, String> {
        let s = Self::compact(raw);
        let digits = s.strip_prefix("CZ");
        match digits {
            Some(d) if (8..=10).contains(&d.len()) && d.bytes().all(|b| b.is_ascii_digit()) => {
                Ok(s)
            }
            _ => Err(format!(
                "DIČ must be 'CZ' followed by 8–10 digits, got '{raw}'"
            )),
        }
    }

    /// The IČO a legal-entity DIČ (`CZ` + a valid IČO) resolves to; `None` for natural persons' DIČs.
    pub fn ico_of_dic(dic: &str) -> Option<Ico> {
        let s = Self::compact(dic);
        if s.chars().count() == 10 && s.starts_with("CZ") {
            Ico::new(&s[2..]).ok()
        } else {
            None
        }
    }

    /// Normalises a company profile's identifiers for its billing country; Czech ones must be valid.
    pub fn normalize_profile(
        company: &CompanyProfile,
        country_code: &str,
    ) -> Result<CompanyProfile, CustomerError> {
        if !Self::is_czech(country_code) {
            Ok(CompanyProfile {
                registration_number: NonEmptyString::unchecked(Self::compact(
                    company.registration_number.value(),
                )),
                vat_id: company
                    .vat_id
                    .as_ref()
                    .map(|v| NonEmptyString::unchecked(Self::compact(v.value()))),
                ..company.clone()
            })
        } else {
            let invalid = |detail: String| CustomerError::InvalidCompanyIdentifier { detail };
            let ico = Ico::new(company.registration_number.value()).map_err(invalid)?;
            let dic = match &company.vat_id {
                None => None,
                Some(v) => Some(Self::validate_dic(v.value()).map_err(invalid)?),
            };
            Ok(CompanyProfile {
                registration_number: NonEmptyString::unchecked(ico.0),
                vat_id: dic.map(NonEmptyString::unchecked),
                ..company.clone()
            })
        }
    }
}

// ── Public company registry (ARES) ───────────────────────────────────────────

/// A company as recorded in a public business registry (in the Czech Republic: ARES). Advisory data used to
/// pre-fill forms, never a gate.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisteredCompany {
    pub registration_number: NonEmptyString,
    pub legal_name: NonEmptyString,
    /// Present only when the company is a registered VAT payer.
    pub vat_id: Option<NonEmptyString>,
    /// The registered seat; `None` when the registry holds no structured address.
    pub address: Option<Address>,
    /// `false` when the company has been dissolved (it is still returned so the form can warn).
    pub active: bool,
}

/// Registry lookup failures. JSON: wrapped (`{"NotFound":{"registrationNumber":"…"}}`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum CompanyLookupError {
    InvalidIdentifier {
        input: String,
        reason: String,
    },
    /// A natural person's DIČ (birth-number based) — the registry can only be searched by IČO.
    NotResolvable {
        input: String,
    },
    NotFound {
        registration_number: String,
    },
    RegistryUnavailable {
        detail: String,
    },
}

impl CompanyLookupError {
    pub fn message(&self) -> String {
        match self {
            CompanyLookupError::InvalidIdentifier { input, reason } => {
                format!("'{input}' is not a valid IČO or DIČ: {reason}")
            }
            CompanyLookupError::NotResolvable { input } => {
                format!("DIČ '{input}' belongs to a natural person; search by IČO instead")
            }
            CompanyLookupError::NotFound {
                registration_number,
            } => format!("No company with IČO '{registration_number}' is registered"),
            CompanyLookupError::RegistryUnavailable { detail } => {
                format!("The company registry is unavailable: {detail}")
            }
        }
    }
}

/// Outbound port: a public business registry, looked up by IČO.
#[async_trait]
pub trait CompanyRegistry: Send + Sync {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError>;
}

/// Parses user input — an IČO (`27074358`) or a legal-entity DIČ (`CZ27074358`) — into the IČO to look up.
pub fn parse_query(input: &str) -> Result<Ico, CompanyLookupError> {
    let s = CzechBusinessIds::compact(input);
    let invalid = |reason: String| CompanyLookupError::InvalidIdentifier {
        input: input.to_string(),
        reason,
    };
    if s.starts_with("CZ") {
        match CzechBusinessIds::validate_dic(&s) {
            Err(reason) => Err(invalid(reason)),
            Ok(dic) if dic.len() > 10 => Err(CompanyLookupError::NotResolvable { input: dic }),
            Ok(dic) => Ico::new(&dic[2..]).map_err(invalid),
        }
    } else {
        Ico::new(&s).map_err(invalid)
    }
}

/// Looks up a company by IČO or DIČ typed by a user.
pub async fn lookup_query(
    registry: &dyn CompanyRegistry,
    input: &str,
) -> Result<RegisteredCompany, CompanyLookupError> {
    let ico = parse_query(input)?;
    registry.lookup(&ico).await
}

/// A fixed set of companies (tests, offline demo).
pub fn in_memory(companies: Vec<RegisteredCompany>) -> Arc<dyn CompanyRegistry> {
    Arc::new(InMemoryCompanyRegistry {
        by_ico: companies
            .into_iter()
            .map(|c| (c.registration_number.value().to_string(), c))
            .collect(),
    })
}

struct InMemoryCompanyRegistry {
    by_ico: HashMap<String, RegisteredCompany>,
}

#[async_trait]
impl CompanyRegistry for InMemoryCompanyRegistry {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError> {
        self.by_ico
            .get(ico.value())
            .cloned()
            .ok_or_else(|| CompanyLookupError::NotFound {
                registration_number: ico.value().to_string(),
            })
    }
}

/// Answers from `primary`, asking `secondary` for the companies `primary` does not know (`NotFound` only).
pub fn or_else(
    primary: Arc<dyn CompanyRegistry>,
    secondary: Arc<dyn CompanyRegistry>,
) -> Arc<dyn CompanyRegistry> {
    Arc::new(OrElseCompanyRegistry { primary, secondary })
}

struct OrElseCompanyRegistry {
    primary: Arc<dyn CompanyRegistry>,
    secondary: Arc<dyn CompanyRegistry>,
}

#[async_trait]
impl CompanyRegistry for OrElseCompanyRegistry {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError> {
        match self.primary.lookup(ico).await {
            Err(CompanyLookupError::NotFound { .. }) => self.secondary.lookup(ico).await,
            other => other,
        }
    }
}

/// Scala default `ttl` of [`cached`]: 6 hours.
pub fn default_cache_ttl() -> chrono::Duration {
    chrono::Duration::hours(6)
}

/// Scala default `maxEntries` of [`cached`].
pub const DEFAULT_CACHE_MAX_ENTRIES: usize = 1000;

/// Caches found / not-found answers for `ttl` (registry outages are never cached), keeping at most `max_entries`
/// (the oldest entries are evicted first). Scala defaults: [`default_cache_ttl`], [`DEFAULT_CACHE_MAX_ENTRIES`].
pub fn cached(
    underlying: Arc<dyn CompanyRegistry>,
    ttl: chrono::Duration,
    max_entries: usize,
) -> Arc<dyn CompanyRegistry> {
    Arc::new(CachedCompanyRegistry {
        underlying,
        ttl,
        max_entries,
        cache: Mutex::new(HashMap::new()),
    })
}

type Answer = Result<RegisteredCompany, CompanyLookupError>;

struct CachedCompanyRegistry {
    underlying: Arc<dyn CompanyRegistry>,
    ttl: chrono::Duration,
    max_entries: usize,
    cache: Mutex<HashMap<String, (Instant, Answer)>>,
}

impl CachedCompanyRegistry {
    fn store(&self, now: Instant, ico: &Ico, answer: Answer) {
        let mut cache = self.cache.lock().expect("registry cache");
        cache.retain(|_, (at, _)| now < *at + self.ttl);
        if cache.len() >= self.max_entries {
            let mut by_age: Vec<(Instant, String)> =
                cache.iter().map(|(k, (at, _))| (*at, k.clone())).collect();
            by_age.sort();
            let evict = cache.len() + 1 - self.max_entries;
            for (_, k) in by_age.into_iter().take(evict) {
                cache.remove(&k);
            }
        }
        cache.insert(ico.value().to_string(), (now, answer));
    }
}

#[async_trait]
impl CompanyRegistry for CachedCompanyRegistry {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError> {
        let now = time::now();
        let hit = {
            let cache = self.cache.lock().expect("registry cache");
            cache
                .get(ico.value())
                .filter(|(at, _)| now < *at + self.ttl)
                .map(|(_, answer)| answer.clone())
        };
        match hit {
            Some(answer) => answer,
            None => {
                let answer = self.underlying.lookup(ico).await;
                if !matches!(answer, Err(CompanyLookupError::RegistryUnavailable { .. })) {
                    self.store(now, ico, answer.clone());
                }
                answer
            }
        }
    }
}
