import { SpeedAvailabilityPolicy } from '@mpb/manufacturing-core'
import policiesJson from './data/speed-policies.json' with { type: 'json' }

export const SampleSpeedPolicies = { all: policiesJson.map(p => SpeedAvailabilityPolicy.parse(p)) }
