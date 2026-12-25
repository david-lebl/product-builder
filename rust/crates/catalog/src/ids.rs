//! Context-local ids (Scala `CatalogModels.scala`, top).

mp_shared::string_id! {
    /// Compatibility rule id (trimmed, non-empty).
    pub RuleId
}

mp_shared::string_id! {
    /// Category preset id (trimmed, non-empty).
    pub PresetId
}

mp_shared::string_id! {
    /// Product configuration id (trimmed, non-empty).
    pub ConfigurationId
}
