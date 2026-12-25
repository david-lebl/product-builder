//! Scala `02-o-ares`: [`AresCompanyRegistry`] — the [`CompanyRegistry`] port over ARES, the Czech public register
//! of economic subjects (`GET {base}/ekonomicke-subjekty/{ico}`), its HTTP transport ([`AresHttp`], `reqwest` by
//! default) and the JSON mapping ([`mapping`], Scala `AresMapping`).

use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;

use crate::company_registry::{CompanyLookupError, CompanyRegistry, Ico, RegisteredCompany};

/// A plain HTTP GET. Non-2xx answers are returned, not raised; a transport failure is an `Err` with its
/// description (the Scala defect), which the registry maps to `RegistryUnavailable`.
#[async_trait]
pub trait AresHttp: Send + Sync {
    async fn get(&self, url: &str) -> Result<AresResponse, String>;
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AresResponse {
    pub status: u16,
    pub body: String,
}

/// The default transport: one process-wide `reqwest` client, `Accept: application/json`.
pub struct ReqwestAresHttp {
    client: reqwest::Client,
}

impl ReqwestAresHttp {
    pub fn new() -> Self {
        ReqwestAresHttp {
            client: reqwest::Client::new(),
        }
    }
}

impl Default for ReqwestAresHttp {
    fn default() -> Self {
        Self::new()
    }
}

#[async_trait]
impl AresHttp for ReqwestAresHttp {
    async fn get(&self, url: &str) -> Result<AresResponse, String> {
        let response = self
            .client
            .get(url)
            .header("Accept", "application/json")
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let status = response.status().as_u16();
        let body = response.text().await.map_err(|e| e.to_string())?;
        Ok(AresResponse { status, body })
    }
}

/// [`CompanyRegistry`] backed by ARES.
pub struct AresCompanyRegistry {
    http: Arc<dyn AresHttp>,
    root: String,
    timeout: Duration,
}

impl AresCompanyRegistry {
    pub const DEFAULT_BASE_URL: &'static str = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest";
    pub const DEFAULT_TIMEOUT: Duration = Duration::from_secs(5);

    /// Scala `AresCompanyRegistry(http, baseUrl, timeout)`.
    pub fn new(http: Arc<dyn AresHttp>, base_url: &str, timeout: Duration) -> Self {
        AresCompanyRegistry {
            http,
            root: base_url.strip_suffix('/').unwrap_or(base_url).to_string(),
            timeout,
        }
    }

    /// Scala `AresCompanyRegistry(http)`: default base URL and 5 s timeout.
    pub fn with_http(http: Arc<dyn AresHttp>) -> Self {
        Self::new(http, Self::DEFAULT_BASE_URL, Self::DEFAULT_TIMEOUT)
    }

    fn interpret(ico: &Ico, resp: AresResponse) -> Result<RegisteredCompany, CompanyLookupError> {
        match resp.status {
            200 => mapping::decode(&resp.body).map_err(|reason| {
                CompanyLookupError::RegistryUnavailable {
                    detail: format!("unexpected ARES response: {reason}"),
                }
            }),
            404 => Err(CompanyLookupError::NotFound {
                registration_number: ico.value().to_string(),
            }),
            400 => Err(CompanyLookupError::InvalidIdentifier {
                input: ico.value().to_string(),
                reason: "rejected by ARES".to_string(),
            }),
            other => Err(CompanyLookupError::RegistryUnavailable {
                detail: format!("ARES answered HTTP {other}"),
            }),
        }
    }
}

/// Scala `AresCompanyRegistry()`: the real ARES over `reqwest`, 5 s timeout.
impl Default for AresCompanyRegistry {
    fn default() -> Self {
        Self::with_http(Arc::new(ReqwestAresHttp::new()))
    }
}

#[async_trait]
impl CompanyRegistry for AresCompanyRegistry {
    async fn lookup(&self, ico: &Ico) -> Result<RegisteredCompany, CompanyLookupError> {
        let url = format!("{}/ekonomicke-subjekty/{}", self.root, ico.value());
        match tokio::time::timeout(self.timeout, self.http.get(&url)).await {
            Ok(Ok(resp)) => Self::interpret(ico, resp),
            Err(_) => Err(CompanyLookupError::RegistryUnavailable {
                detail: "ARES did not answer in time".to_string(),
            }),
            Ok(Err(detail)) => Err(CompanyLookupError::RegistryUnavailable { detail }),
        }
    }
}

/// Maps ARES JSON onto [`RegisteredCompany`] (Scala `AresMapping`).
pub mod mapping {
    use mp_shared::{Address, NonEmptyString};
    use serde::Deserialize;

    use crate::company_registry::{RegisteredCompany, is_java_ws, java_trim};

    /// The subset of an ARES `EkonomickySubjekt` the storefront uses (unknown fields are ignored).
    #[derive(Debug, Clone, Deserialize)]
    #[serde(rename_all = "camelCase")]
    pub(crate) struct AresSubject {
        ico: String,
        obchodni_jmeno: String,
        dic: Option<String>,
        sidlo: Option<AresSeat>,
        datum_zaniku: Option<String>,
    }

    /// An ARES `AdresaEkonomickehoSubjektu` (registered seat).
    #[derive(Debug, Clone, Default, Deserialize)]
    #[serde(rename_all = "camelCase")]
    pub(crate) struct AresSeat {
        kod_statu: Option<String>,
        nazev_obce: Option<String>,
        nazev_mestskeho_obvodu: Option<String>,
        nazev_casti_obce: Option<String>,
        nazev_ulice: Option<String>,
        cislo_domovni: Option<i32>,
        cislo_orientacni: Option<i32>,
        cislo_orientacni_pismeno: Option<String>,
        psc: Option<i32>,
    }

    pub fn decode(json: &str) -> Result<RegisteredCompany, String> {
        let subject: AresSubject = serde_json::from_str(json).map_err(|e| e.to_string())?;
        to_company(subject)
    }

    /// Java `replaceAll("\\s+", " ")`.
    fn collapse_ws(s: &str) -> String {
        let mut out = String::with_capacity(s.len());
        let mut in_ws = false;
        for c in s.chars() {
            if is_java_ws(c) {
                if !in_ws {
                    out.push(' ');
                }
                in_ws = true;
            } else {
                out.push(c);
                in_ws = false;
            }
        }
        out
    }

    pub(crate) fn to_company(s: AresSubject) -> Result<RegisteredCompany, String> {
        let ico = NonEmptyString::new(&s.ico)?;
        let name = NonEmptyString::new(collapse_ws(&s.obchodni_jmeno))?;
        Ok(RegisteredCompany {
            registration_number: ico,
            legal_name: name,
            vat_id: s.dic.as_deref().and_then(|d| NonEmptyString::new(d).ok()),
            address: s.sidlo.as_ref().and_then(to_address),
            active: s
                .datum_zaniku
                .as_deref()
                .is_none_or(|d| java_trim(d).is_empty()),
        })
    }

    fn text(o: &Option<String>) -> Option<String> {
        o.as_deref()
            .map(java_trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
    }

    /// Street = street (or village part) + `č.p./č.o.`; Prague districts keep their number (`Praha 4`).
    pub(crate) fn to_address(seat: &AresSeat) -> Option<Address> {
        let number = seat.cislo_domovni.map(|cp| match seat.cislo_orientacni {
            None => cp.to_string(),
            Some(co) => format!(
                "{cp}/{co}{}",
                text(&seat.cislo_orientacni_pismeno).unwrap_or_default()
            ),
        });
        let city = text(&seat.nazev_obce).map(|obec| {
            text(&seat.nazev_mestskeho_obvodu)
                .filter(|d| d.starts_with(&format!("{obec} ")))
                .unwrap_or(obec)
        });
        let street_base = text(&seat.nazev_ulice)
            .or_else(|| text(&seat.nazev_casti_obce))
            .or_else(|| city.clone())?;
        let street_text = match number {
            Some(n) => format!("{street_base} {n}"),
            None => street_base,
        };
        let street = NonEmptyString::new(street_text).ok()?;
        let c = NonEmptyString::new(city?).ok()?;
        let psc = seat.psc.filter(|p| *p > 0 && *p <= 99999)?;
        let country = text(&seat.kod_statu)
            .unwrap_or_else(|| "CZ".to_string())
            .to_uppercase();
        Some(Address {
            street,
            city: c,
            postal_code: NonEmptyString::unchecked(format!("{psc:05}")),
            country_code: NonEmptyString::unchecked(country),
        })
    }
}
