package core

import (
	"fmt"
	"mpbuilder/shared"
	"slices"

	"mpbuilder/modules/catalog"
)

// resolveSide returns the side a finish is applied to, or a description of what is wrong with the requested one.
func resolveSide(policy catalog.FinishSidePolicy, requested *catalog.FinishSide) (side *catalog.FinishSide, problem string) {
	switch p := policy.V.(type) {
	case catalog.SideNotApplicable:
		if requested != nil {
			return nil, fmt.Sprintf("Finish does not accept a side (%s)", *requested)
		}
		return nil, ""
	case catalog.SideFixed:
		if requested != nil && *requested != p.Side {
			return nil, fmt.Sprintf("Side is fixed to %s, got %s", p.Side, *requested)
		}
		return &p.Side, ""
	case catalog.SideSelectable:
		chosen := p.Default
		if requested != nil {
			chosen = *requested
		}
		if !slices.Contains(p.Allowed, chosen) {
			return nil, fmt.Sprintf("Side %s not in allowed set %s", chosen, shared.ShowSet(p.Allowed))
		}
		return &chosen, ""
	default:
		panic(fmt.Sprintf("unknown side policy %T", p))
	}
}

// checkParams describes everything that is wrong with the parameters of a finish.
func checkParams(schema catalog.FinishParamSchema, params *catalog.FinishParams) (problems []string) {
	if _, none := schema.V.(catalog.NoParams); none {
		if params != nil {
			problems = append(problems, "Finish accepts no parameters, got "+shared.ShowCase(*params))
		}
		return problems
	}
	if params == nil {
		return []string{"Missing required parameters for schema " + shared.ShowCase(schema)}
	}
	require := func(ok bool, format string, args ...any) {
		if !ok {
			problems = append(problems, fmt.Sprintf(format, args...))
		}
	}
	matched := false
	switch s := schema.V.(type) {
	case catalog.RoundCornersSchema:
		var p catalog.RoundCorners
		if p, matched = params.V.(catalog.RoundCorners); matched {
			require(slices.Contains(s.AllowedCornerCounts, p.CornerCount),
				"cornerCount %d not in %s", p.CornerCount, shared.ShowSet(s.AllowedCornerCounts))
			require(p.RadiusMm >= s.MinRadiusMm && p.RadiusMm <= s.MaxRadiusMm,
				"radiusMm %d not in [%d, %d]", p.RadiusMm, s.MinRadiusMm, s.MaxRadiusMm)
		}
	case catalog.FoilColorSchema:
		var p catalog.FoilStamping
		if p, matched = params.V.(catalog.FoilStamping); matched {
			require(slices.Contains(s.AllowedColors, p.Color), "Foil color %s not in %s", p.Color, shared.ShowSet(s.AllowedColors))
		}
	case catalog.GrommetSpacingSchema:
		var p catalog.Grommets
		if p, matched = params.V.(catalog.Grommets); matched {
			require(slices.Contains(s.AllowedSpacingsMm, p.SpacingMm),
				"Grommet spacing %dmm not in %s", p.SpacingMm, shared.ShowSet(s.AllowedSpacingsMm))
		}
	case catalog.PerforationSchema:
		var p catalog.Perforation
		if p, matched = params.V.(catalog.Perforation); matched {
			require(p.PitchMm >= s.MinPitchMm && p.PitchMm <= s.MaxPitchMm,
				"Perforation pitch %dmm not in [%d, %d]", p.PitchMm, s.MinPitchMm, s.MaxPitchMm)
		}
	case catalog.LinearLengthSchema:
		var p catalog.LinearLength
		if p, matched = params.V.(catalog.LinearLength); matched {
			require(p.LengthMeters.GreaterOrEqual(s.MinMeters) && p.LengthMeters.LessOrEqual(s.MaxMeters),
				"Length %sm not in [%s, %s]", p.LengthMeters, s.MinMeters, s.MaxMeters)
		}
	case catalog.CreaseCountSchema:
		var p catalog.Scoring
		if p, matched = params.V.(catalog.Scoring); matched {
			require(p.CreaseCount >= s.MinCreases && p.CreaseCount <= s.MaxCreases,
				"Crease count %d not in [%d, %d]", p.CreaseCount, s.MinCreases, s.MaxCreases)
		}
	default:
		panic(fmt.Sprintf("unknown parameter schema %T", s))
	}
	require(matched, "Parameter %s does not match schema %s", shared.ShowCase(*params), shared.ShowCase(schema))
	return problems
}
