// Package layering guards the module graph (the Go counterpart of ./mill verifyDeps) and the files shared with Scala.
package layering

import (
	"bytes"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// allowed maps a package tree to the module packages it may import. The longest matching prefix wins. "." is the
// importing context itself. Go's internal/ rule already hides every context's internal/core from other contexts.
var allowed = map[string][]string{
	"wire":       {},
	"shared":     {"wire"},
	"platform":   {"shared", "wire", "platform"},
	"modules":    {"shared", "wire", "platform", "."},
	"apikernel":  {"shared", "wire", "platform"},
	"storefront": {"shared", "wire", "apikernel", "modules", "storefront"},
	"backoffice": {"shared", "wire", "apikernel", "modules", "backoffice"},

	// The anti-corruption layer from ordering and artwork events to notifications.
	"modules/notifications/events": {"shared", "wire", "modules/notifications", "modules/ordering", "modules/artwork"},

	"seed":     {"shared", "wire", "modules"},
	"demodata": {"shared", "wire", "modules"},
	"wiring":   {""},
	"server":   {""},
	"cmd":      {""},
}

// The BFFs talk to contexts through their public API, never to an adapter.
func isAdapter(pkg string) bool {
	parts := strings.Split(pkg, "/")
	return len(parts) == 3 && parts[0] == "modules" && parts[2] != "events"
}

func TestImports(t *testing.T) {
	cmd := exec.Command("go", "list", "-f", `{{.ImportPath}}{{range .Imports}} {{.}}{{end}}`, "./...")
	cmd.Dir = ".."
	out, err := cmd.Output()
	if err != nil {
		t.Fatal(err)
	}
	for line := range strings.Lines(string(out)) {
		fields := strings.Fields(line)
		pkg, ok := strings.CutPrefix(fields[0], "mpbuilder/")
		if !ok || within(pkg, "testkit") || pkg == "layering" {
			continue
		}
		rule, rules := "", []string(nil)
		for prefix, r := range allowed {
			if within(pkg, prefix) && len(prefix) > len(rule) {
				rule, rules = prefix, r
			}
		}
		if rule == "" {
			t.Errorf("%s has no layering rule", pkg)
			continue
		}
		for _, imported := range fields[1:] {
			dep, own := strings.CutPrefix(imported, "mpbuilder/")
			if !own {
				continue
			}
			if !permitted(pkg, dep, rules) {
				t.Errorf("%s must not import %s", pkg, dep)
			}
			if (rule == "storefront" || rule == "backoffice" || rule == "seed" || rule == "demodata") && isAdapter(dep) {
				t.Errorf("%s must not import the adapter %s", pkg, dep)
			}
		}
	}
}

func permitted(pkg, dep string, rules []string) bool {
	for _, r := range rules {
		if r == "." {
			parts := strings.SplitN(pkg, "/", 3)
			r = strings.Join(parts[:2], "/")
		}
		if within(dep, r) {
			return true
		}
	}
	return false
}

func within(pkg, prefix string) bool {
	return prefix == "" || pkg == prefix || strings.HasPrefix(pkg, prefix+"/")
}

// Both servers run on the same database, so the embedded scripts must be the Scala ones, byte for byte.
func TestMigrationsAreTheScalaOnes(t *testing.T) {
	scala := map[string][]byte{}
	for _, pattern := range []string{"../../modules/*/02-o-db", "../../platform/db"} {
		roots, _ := filepath.Glob(pattern + "/src/main/resources/db/migration")
		for _, root := range roots {
			if err := fs.WalkDir(os.DirFS(root), ".", func(p string, d fs.DirEntry, err error) error {
				if err == nil && !d.IsDir() {
					scala[filepath.Base(p)], err = os.ReadFile(filepath.Join(root, p))
				}
				return err
			}); err != nil {
				t.Fatal(err)
			}
		}
	}
	copies := 0
	for _, pattern := range []string{"../modules/*/db/migrations/*.sql", "../platform/db/migrations/*.sql"} {
		files, _ := filepath.Glob(pattern)
		for _, f := range files {
			b, err := os.ReadFile(f)
			if err != nil {
				t.Fatal(err)
			}
			copies++
			if !bytes.Equal(b, scala[filepath.Base(f)]) {
				t.Errorf("%s differs from the Scala migration", f)
			}
		}
	}
	if copies != len(scala) {
		t.Errorf("%d migrations embedded, Scala has %d", copies, len(scala))
	}
}
