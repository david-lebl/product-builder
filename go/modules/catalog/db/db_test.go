package db

import (
	"encoding/json/v2"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/internal/core"
	"mpbuilder/modules/catalog/memory"
	"mpbuilder/platform/db"
	"mpbuilder/testkit"
)

func seed[Doc any](t *testing.T, name string) *Doc {
	t.Helper()
	b, err := os.ReadFile(filepath.Join(testkit.FixtureDir(), "../seed/data", name))
	if err != nil {
		t.Fatal(err)
	}
	var doc Doc
	if err := json.Unmarshal(b, &doc); err != nil {
		t.Fatal(err)
	}
	return &doc
}

func seedDocs(t *testing.T) (*catalog.ProductCatalog, *catalog.CompatibilityRuleset) {
	return seed[catalog.ProductCatalog](t, "catalog.json"), seed[catalog.CompatibilityRuleset](t, "ruleset.json")
}

func seededDatabase(t *testing.T) *db.Database {
	t.Helper()
	d := testkit.Database(t, Migrations)
	c, r := seedDocs(t)
	if ok, err := SeedIfEmpty(t.Context(), d, c, r); !ok || err != nil {
		t.Fatal(ok, err)
	}
	return d
}

func TestRepositoryContract(t *testing.T) {
	for name, fresh := range map[string]func(*testing.T) core.Repository{
		"memory":          func(t *testing.T) core.Repository { return memory.NewRepository(seedDocs(t)) },
		"postgres":        func(t *testing.T) core.Repository { return repository{seededDatabase(t)} },
		"postgres cached": func(t *testing.T) core.Repository { return core.Cached(repository{seededDatabase(t)}) },
	} {
		t.Run(name, func(t *testing.T) {
			ctx, repo := t.Context(), fresh(t)
			wantCatalog, wantRuleset := seedDocs(t)
			c, err := repo.LoadCatalog(ctx)
			if err != nil {
				t.Fatal(err)
			}
			r, err := repo.LoadRuleset(ctx)
			if err != nil {
				t.Fatal(err)
			}
			// Compared as JSON: a decimal's scale must survive too, and nil and empty lists are the same.
			testkit.EqualJSON(t, "catalog", testkit.Encode(t, wantCatalog), testkit.Encode(t, c))
			testkit.EqualJSON(t, "ruleset", testkit.Encode(t, wantRuleset), testkit.Encode(t, r))

			next := *c
			next.Version, next.Showcases = "contract-2", nil
			if err := repo.SaveCatalog(ctx, &next); err != nil {
				t.Fatal(err)
			}
			if c, err = repo.LoadCatalog(ctx); err != nil {
				t.Fatal(err)
			}
			testkit.EqualJSON(t, "saved catalog", testkit.Encode(t, &next), testkit.Encode(t, c))
			if err := repo.SaveRuleset(ctx, &catalog.CompatibilityRuleset{Version: r.Version, Rules: r.Rules[:1]}); err != nil {
				t.Fatal(err)
			}
			if r, err = repo.LoadRuleset(ctx); err != nil || len(r.Rules) != 1 {
				t.Error(r, err)
			}
		})
	}
}

func TestServiceReadsTheDatabaseOnlyAfterAWrite(t *testing.T) {
	ctx, d := t.Context(), seededDatabase(t)
	service := New(d)
	first, err := service.GetCatalog(ctx)
	if err != nil {
		t.Fatal(err)
	}
	before := d.Blocks()
	for range 5 {
		if again, err := service.GetCatalog(ctx); err != nil || again != first {
			t.Error("not the shared document", err)
		}
	}
	if n := d.Blocks() - before; n != 0 {
		t.Errorf("%d queries", n)
	}
	saved, err := service.DeleteShowcaseListing(ctx, "cat-flyers")
	if err != nil {
		t.Fatal(err)
	}
	current, err := service.GetCatalog(ctx)
	if err != nil || current.Version != saved.Version || len(current.Showcases) != len(first.Showcases)-1 {
		t.Error(current.Version, len(current.Showcases), err)
	}
}

func TestHistoryKeepsEveryVersion(t *testing.T) {
	ctx, d := t.Context(), seededDatabase(t)
	c, r := seedDocs(t)
	if again, err := SeedIfEmpty(ctx, d, c, r); again || err != nil {
		t.Error("seeded twice", err)
	}
	next := *c
	next.Version = "v-next"
	if err := (repository{d}).SaveCatalog(ctx, &next); err != nil {
		t.Fatal(err)
	}
	type row struct{ Version string }
	history, err := db.Rows[row](ctx, d, "SELECT version FROM catalog.document_history WHERE name = 'catalog' ORDER BY id")
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, []row{{string(c.Version)}, {"v-next"}}, history)
}

func TestUnseededDatabaseSaysWhatToDo(t *testing.T) {
	_, err := New(testkit.Database(t, Migrations)).GetCatalog(t.Context())
	if err == nil || !strings.Contains(err.Error(), "run the DB seeder (--seed) first") {
		t.Error(err)
	}
}
