package core_test

import (
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestCatalogEditsPublishANewVersion(t *testing.T) {
	ctx, original := t.Context(), sampleCatalog()
	service := memory.New(original, sampleRuleset())

	paper := material("new", catalog.Grammage{Weight: 90}, sra3Sheet)
	next, err := service.UpsertMaterial(ctx, paper)
	if err != nil {
		t.Fatal(err)
	}
	if next.Version != "2026.2" || len(next.Materials) != 6 {
		t.Error(next.Version, len(next.Materials))
	}
	testkit.Equal(t, sampleCatalog(), original) // readers may still hold the previous version
	active, _ := service.GetCatalog(ctx)
	testkit.Equal(t, next, active)
	if found, err := service.GetMaterial(ctx, "new"); err != nil || found.Id != "new" {
		t.Error(found, err)
	}
	if next, err = service.DeleteMaterial(ctx, "new"); err != nil || next.Version != "2026.3" || len(next.Materials) != 5 {
		t.Error(next, err)
	}
	if _, err := service.GetMaterial(ctx, "new"); err != error(catalog.MaterialNotFound{MaterialId: "new"}) {
		t.Error(err)
	}
}

func TestDeletingACategoryDropsItsShowcase(t *testing.T) {
	ctx, service := t.Context(), memory.New(sampleCatalog(), sampleRuleset())
	listing := catalog.ShowcaseListing{
		CategoryId: brochures, Group: catalog.GroupSheet, Tagline: text("t"), DetailedDescription: text("d"), Enabled: true,
	}
	next, err := service.UpsertShowcaseListing(ctx, listing)
	if err != nil || len(next.Showcases) != 1 {
		t.Fatal(next, err)
	}
	next, err = service.DeleteCategory(ctx, brochures)
	if err != nil || len(next.Showcases) != 0 || len(next.Categories) != 3 {
		t.Error(next, err)
	}
	if _, err := service.UpsertShowcaseListing(ctx, listing); err != error(catalog.CategoryNotFound{CategoryId: brochures}) {
		t.Error(err)
	}
	if _, err := service.DeleteShowcaseListing(ctx, brochures); err != nil {
		t.Errorf("deleting an absent listing: %v", err)
	}
}

func TestDeletesCheckExistenceAndUse(t *testing.T) {
	ctx, service := t.Context(), memory.New(sampleCatalog(), sampleRuleset())
	_, category := service.DeleteCategory(ctx, "nope")
	_, material := service.DeleteMaterial(ctx, "nope")
	_, finish := service.DeleteFinish(ctx, "nope")
	_, method := service.DeletePrintingMethod(ctx, "nope")
	_, rule := service.DeleteRule(ctx, "nope")
	_, usedMaterial := service.DeleteMaterial(ctx, aluStand)
	_, usedFinish := service.DeleteFinish(ctx, scoring)
	_, usedMethod := service.DeletePrintingMethod(ctx, uvInkjet)
	for _, c := range []struct {
		err  error
		want string
	}{
		{category, "Category 'nope' not found"},
		{material, "Material 'nope' not found"},
		{finish, "Finish 'nope' not found"},
		{method, "Printing method 'nope' not found"},
		{rule, "Rule 'nope' not found"},
		{usedMaterial, "Cannot delete Material 'alu-stand-85': still referenced by rollups"},
		{usedFinish, "Cannot delete Finish 'scoring': still referenced by brochures"},
	} {
		if c.err == nil || c.err.Error() != c.want {
			t.Errorf("want %s, got %v", c.want, c.err)
		}
	}
	if usedMethod != nil {
		t.Errorf("printing methods can be deleted while in use: %v", usedMethod)
	}
}

func TestRuleEdits(t *testing.T) {
	ctx, original := t.Context(), sampleRuleset()
	service := memory.New(sampleCatalog(), original)
	ids := func(r *catalog.CompatibilityRuleset) (ids []catalog.RuleId) {
		for _, rule := range r.Rules {
			ids = append(ids, rule.Id)
		}
		return ids
	}
	changed := original.Rules[1]
	changed.Enabled = false
	next, err := service.UpsertRule(ctx, changed)
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, ids(original), ids(next)) // replaced in place
	if next.Version != "2026.2" || next.Rules[1].Enabled {
		t.Error(next.Version, next.Rules[1].Enabled)
	}
	changed.Id = "added"
	if next, err = service.UpsertRule(ctx, changed); err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, append(ids(original), "added"), ids(next))
	if next, err = service.DeleteRule(ctx, original.Rules[0].Id); err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, append(ids(original)[1:], "added"), ids(next))
	testkit.Equal(t, sampleRuleset(), original)
}

func TestLookups(t *testing.T) {
	ctx, service := t.Context(), memory.New(sampleCatalog(), sampleRuleset())
	if c, err := service.GetCategory(ctx, booklets); err != nil || c.TemplateFor(shared.ComponentBody) == nil || c.TemplateFor(shared.ComponentMain) != nil {
		t.Error(c, err)
	}
	if f, err := service.GetFinish(ctx, scoring); err != nil || f.Id != scoring {
		t.Error(f, err)
	}
	if m, err := service.GetPrintingMethod(ctx, digital); err != nil || m.Id != digital {
		t.Error(m, err)
	}
	_, category := service.GetCategory(ctx, "nope")
	_, finish := service.GetFinish(ctx, "nope")
	_, method := service.GetPrintingMethod(ctx, "nope")
	if category != error(catalog.CategoryNotFound{CategoryId: "nope"}) || finish != error(catalog.FinishNotFound{FinishId: "nope"}) ||
		method != error(catalog.PrintingMethodNotFound{MethodId: "nope"}) {
		t.Error(category, finish, method)
	}
}
