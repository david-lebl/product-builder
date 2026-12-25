import { CompatibilityRuleset } from '@mpb/catalog-core'
import rulesetJson from './data/ruleset.json' with { type: 'json' }

export const SampleRules = { ruleset: CompatibilityRuleset.parse(rulesetJson) }
