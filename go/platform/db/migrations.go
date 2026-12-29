package db

import (
	"context"
	"embed"
	"fmt"
	"io/fs"
	"log/slog"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"unicode/utf16"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"mpbuilder/shared"
)

// MigrationSet is the versioned schema of one bounded context: every context has its own PostgreSQL schema and
// history table. The history format is the Scala runner's, so either server accepts a database migrated by the other.
type MigrationSet struct {
	Schema  string
	Scripts fs.FS // *.sql at its root, named V<n>__<description>.sql
}

// Migrations is the set of the *.sql files embedded from dir.
func Migrations(schema string, files embed.FS, dir string) MigrationSet {
	sub, err := fs.Sub(files, dir)
	if err != nil {
		panic(err)
	}
	return MigrationSet{schema, sub}
}

//go:embed migrations/*.sql
var platformFiles embed.FS

var platformMigrations = Migrations("platform", platformFiles, "migrations")

type script struct {
	version             int
	name, sql, checksum string
}

var (
	schemaName = regexp.MustCompile(`^[a-z_][a-z0-9_]*$`)
	scriptName = regexp.MustCompile(`^V(\d+)__.+\.sql$`)
)

func (s MigrationSet) load() ([]script, error) {
	if !schemaName.MatchString(s.Schema) {
		return nil, fmt.Errorf("illegal schema name '%s'", s.Schema)
	}
	names, err := fs.Glob(s.Scripts, "*.sql")
	if err != nil {
		return nil, err
	}
	var scripts []script
	for _, name := range names {
		m := scriptName.FindStringSubmatch(name)
		if m == nil {
			return nil, fmt.Errorf("[%s] '%s' is not named V<n>__<description>.sql", s.Schema, name)
		}
		version, err := strconv.Atoi(m[1])
		if err != nil {
			return nil, err
		}
		sql, err := fs.ReadFile(s.Scripts, name)
		if err != nil {
			return nil, err
		}
		scripts = append(scripts, script{version, name, string(sql), string(shared.Sha256Of(sql))})
	}
	slices.SortFunc(scripts, func(a, b script) int { return a.version - b.version })
	return scripts, nil
}

// lockKey is the advisory lock the Scala runner takes for the schema (it uses Java's String.hashCode).
func lockKey(schema string) int64 {
	var h int32
	for _, c := range utf16.Encode([]rune(schema)) {
		h = 31*h + int32(c)
	}
	return 0x5052_4e54_0000_0000 | int64(uint32(h))
}

func migrate(ctx context.Context, pool *pgxpool.Pool, sets []MigrationSet) error {
	for _, set := range sets {
		n, err := set.apply(ctx, pool)
		if err != nil {
			return fmt.Errorf("Database migration failed: %w", err)
		}
		slog.Info("migrations applied", "schema", set.Schema, "scripts", n)
	}
	return nil
}

func (s MigrationSet) apply(ctx context.Context, pool *pgxpool.Pool) (applied int, err error) {
	scripts, err := s.load()
	if err != nil {
		return 0, err
	}
	conn, err := pool.Acquire(ctx)
	if err != nil {
		return 0, err
	}
	defer conn.Release()
	if _, err := conn.Exec(ctx, "SELECT pg_advisory_lock($1)", lockKey(s.Schema)); err != nil {
		return 0, err
	}
	defer func() {
		if _, e := conn.Exec(context.WithoutCancel(ctx), "SELECT pg_advisory_unlock($1)", lockKey(s.Schema)); err == nil {
			err = e
		}
	}()
	history := s.Schema + ".schema_migrations"
	if _, err := conn.Exec(ctx, strings.NewReplacer("$schema", s.Schema, "$history", history).Replace(
		`CREATE SCHEMA IF NOT EXISTS $schema;
		 CREATE TABLE IF NOT EXISTS $history (
		   version    INTEGER     PRIMARY KEY,
		   script     TEXT        NOT NULL,
		   checksum   TEXT        NOT NULL,
		   applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
		 )`)); err != nil {
		return 0, err
	}
	rows, err := conn.Query(ctx, "SELECT version, checksum FROM "+history)
	if err != nil {
		return 0, err
	}
	done := map[int]string{}
	var version int
	var checksum string
	if _, err := pgx.ForEachRow(rows, []any{&version, &checksum}, func() error { done[version] = checksum; return nil }); err != nil {
		return 0, err
	}
	for _, sc := range scripts {
		if sum, ok := done[sc.version]; ok && sum != sc.checksum {
			return 0, fmt.Errorf("[%s] applied migration %s was modified after it ran", s.Schema, sc.name)
		}
	}
	for _, sc := range scripts {
		if _, ok := done[sc.version]; ok {
			continue
		}
		if err := pgx.BeginFunc(ctx, conn, func(tx pgx.Tx) error {
			if _, err := tx.Exec(ctx, sc.sql); err != nil {
				return err
			}
			_, err := tx.Exec(ctx, "INSERT INTO "+history+" (version, script, checksum) VALUES ($1, $2, $3)",
				sc.version, sc.name, sc.checksum)
			return err
		}); err != nil {
			return applied, fmt.Errorf("[%s] %s: %w", s.Schema, sc.name, err)
		}
		applied++
	}
	return applied, nil
}
