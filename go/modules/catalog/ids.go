package catalog

import "mpbuilder/wire"

type RuleId string

func NewRuleId(raw string) (RuleId, error) { return wire.NonBlank[RuleId]("RuleId", raw) }

func (x *RuleId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "RuleId", b, NewRuleId) }

type PresetId string

func NewPresetId(raw string) (PresetId, error) { return wire.NonBlank[PresetId]("PresetId", raw) }

func (x *PresetId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "PresetId", b, NewPresetId)
}

type ConfigurationId string

func NewConfigurationId(raw string) (ConfigurationId, error) {
	return wire.NonBlank[ConfigurationId]("ConfigurationId", raw)
}

func (x *ConfigurationId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ConfigurationId", b, NewConfigurationId)
}
