package httpreplay

import "regexp"

// Everything that differs between runs. The last alternative also matches SHA-256 digests, which are never learned.
var random = regexp.MustCompile(`(upl_)[0-9a-f]{32}|(sess-token-)\d+|(art-staff-)\d+-\d+|[0-9a-f]{64}`)

// aliases maps random values one to one between the recording and the live server.
type aliases struct{ toLive, toRecorded map[string]string }

func (a *aliases) learn(recorded, live string) {
	if a.toLive == nil {
		a.toLive, a.toRecorded = map[string]string{}, map[string]string{}
	}
	// A second counterpart for a known value is a real difference: leave it to the comparison.
	if a.toLive[recorded] == "" && a.toRecorded[live] == "" {
		a.toLive[recorded], a.toRecorded[live] = live, recorded
	}
}

// learnFrom pairs the values at the same places of two JSON documents; name is the member v is under.
func (a *aliases) learnFrom(recorded, live any, name string) {
	switch r := recorded.(type) {
	case map[string]any:
		if l, ok := live.(map[string]any); ok {
			for member, v := range r {
				a.learnFrom(v, l[member], member)
			}
		}
	case []any:
		if l, ok := live.([]any); ok && len(l) == len(r) {
			for i, v := range r {
				a.learnFrom(v, l[i], name)
			}
		}
	case string:
		l, ok := live.(string)
		if !ok {
			return
		}
		if name == "accessKey" {
			a.learn(r, l)
			return
		}
		rs, ls := random.FindAllStringSubmatch(r, -1), random.FindAllStringSubmatch(l, -1)
		for i := range min(len(rs), len(ls)) {
			kind := rs[i][1] + rs[i][2] + rs[i][3]
			if kind != "" && kind == ls[i][1]+ls[i][2]+ls[i][3] {
				a.learn(rs[i][0], ls[i][0])
			}
		}
	}
}

func (a *aliases) live(text string) string { return substitute(text, a.toLive) }

func (a *aliases) recorded(text string) string { return substitute(text, a.toRecorded) }

func substitute(text string, by map[string]string) string {
	if len(by) == 0 {
		return text
	}
	return random.ReplaceAllStringFunc(text, func(v string) string {
		if other := by[v]; other != "" {
			return other
		}
		return v
	})
}
