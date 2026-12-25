//! Scala `CommonTypes.scala`: languages, localized text, validated strings, shared enums and `Address`.

use std::collections::BTreeMap;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use crate::{named_enum, string_id};

named_enum! {
    /// UI / content language. JSON: `"En"` / `"Cs"` (also as map keys).
    pub enum Language { En, Cs }
}

impl Language {
    /// `"en"` / `"cs"`.
    pub fn code(self) -> &'static str {
        match self {
            Language::En => "en",
            Language::Cs => "cs",
        }
    }

    /// Case-insensitive, trimmed; error `"Unsupported language code: '<normalized>'"`.
    pub fn from_code(code: &str) -> Result<Language, String> {
        match code.trim().to_lowercase().as_str() {
            "en" => Ok(Language::En),
            "cs" => Ok(Language::Cs),
            other => Err(format!("Unsupported language code: '{other}'")),
        }
    }
}

/// Translations by language. JSON: `{"En": "...", "Cs": "..."}`; decoding requires at least one non-blank
/// translation (Scala `LocalizedString.fromMap`).
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct LocalizedString(BTreeMap<Language, String>);

impl LocalizedString {
    /// English only (Scala `LocalizedString(en)`).
    pub fn en(en: impl Into<String>) -> Self {
        LocalizedString(BTreeMap::from([(Language::En, en.into())]))
    }

    /// English and Czech (Scala `LocalizedString(en, cs)`).
    pub fn new(en: impl Into<String>, cs: impl Into<String>) -> Self {
        LocalizedString(BTreeMap::from([
            (Language::En, en.into()),
            (Language::Cs, cs.into()),
        ]))
    }

    pub fn from_map(translations: BTreeMap<Language, String>) -> Result<Self, String> {
        if translations.values().any(|v| !v.trim().is_empty()) {
            Ok(LocalizedString(translations))
        } else {
            Err("LocalizedString must contain at least one non-empty translation".to_string())
        }
    }

    /// Unvalidated (fixtures / tests).
    pub fn unchecked(translations: BTreeMap<Language, String>) -> Self {
        LocalizedString(translations)
    }

    /// The `lang` translation, else English, else the first one, else `""` (Scala `ls(lang)`).
    pub fn get(&self, lang: Language) -> &str {
        self.0
            .get(&lang)
            .or_else(|| self.0.get(&Language::En))
            .or_else(|| self.0.values().next())
            .map(String::as_str)
            .unwrap_or("")
    }

    pub fn to_map(&self) -> &BTreeMap<Language, String> {
        &self.0
    }

    pub fn into_map(self) -> BTreeMap<Language, String> {
        self.0
    }
}

impl Serialize for LocalizedString {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        self.0.serialize(s)
    }
}

impl<'de> Deserialize<'de> for LocalizedString {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        let map = BTreeMap::<Language, String>::deserialize(d)?;
        LocalizedString::from_map(map)
            .map_err(|e| serde::de::Error::custom(format!("Invalid LocalizedString: {e}")))
    }
}

string_id! {
    /// A trimmed, non-blank string.
    pub NonEmptyString, validate = |raw: &str| {
        let t = raw.trim();
        if t.is_empty() { Err("String must not be empty".to_string()) } else { Ok(t.to_string()) }
    }
}

static EMAIL_REGEX: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^[^@\s]+@[^@\s]+\.[^@\s]+$").unwrap());

string_id! {
    /// An e-mail address, trimmed and lowercased (also by `unchecked`, like Scala `unsafe`).
    pub EmailAddress,
    validate = |raw: &str| {
        let normalized = raw.trim().to_lowercase();
        if EMAIL_REGEX.is_match(&normalized) { Ok(normalized) } else { Err(format!("Invalid email address: '{raw}'")) }
    },
    unchecked = |raw: String| raw.trim().to_lowercase()
}

string_id! {
    /// A non-blank version label.
    pub Version, validate = |raw: &str| {
        let t = raw.trim();
        if t.is_empty() { Err("Version must not be empty".to_string()) } else { Ok(t.to_string()) }
    }
}

/// Customer-facing production turnaround speed tier (used by ordering, pricing, manufacturing).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub enum ManufacturingSpeed {
    Express,
    Standard,
    Economy,
}

impl ManufacturingSpeed {
    pub const ALL: [ManufacturingSpeed; 3] = [
        ManufacturingSpeed::Express,
        ManufacturingSpeed::Standard,
        ManufacturingSpeed::Economy,
    ];
}

/// Commercial customer tier (owned by customers, referenced by pricing agreements).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub enum CustomerTier {
    Standard,
    Silver,
    Gold,
    Platinum,
}

impl CustomerTier {
    pub const ALL: [CustomerTier; 4] = [
        CustomerTier::Standard,
        CustomerTier::Silver,
        CustomerTier::Gold,
        CustomerTier::Platinum,
    ];
}

/// Customer legal/commercial segment.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub enum CustomerSegment {
    Individual,
    Business,
    Agency,
}

impl CustomerSegment {
    pub const ALL: [CustomerSegment; 3] = [
        CustomerSegment::Individual,
        CustomerSegment::Business,
        CustomerSegment::Agency,
    ];

    /// Companies (business customers and agencies), as opposed to individuals.
    pub fn is_b2b(self) -> bool {
        self != CustomerSegment::Individual
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Address {
    pub street: NonEmptyString,
    pub city: NonEmptyString,
    pub postal_code: NonEmptyString,
    pub country_code: NonEmptyString,
}
