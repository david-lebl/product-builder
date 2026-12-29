package testkit

import (
	"context"
	"fmt"
	"net/url"
	"os"
	"os/exec"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"mpbuilder/platform/db"
)

// Go runs every package's tests in its own process, so the processes share one named container and leave it running for
// the next run. Remove it with `docker rm -f mp-go-test-postgres`.
const container = "mp-go-test-postgres"

const testUser = "printcraft"

var (
	databases atomic.Int64
	server    = sync.OnceValues(findServer)
)

// Database is a new, migrated database, dropped when the test ends. The server is TEST_DATABASE_URL (a role with
// CREATEDB), else a shared postgres:17-alpine container.
func Database(t testing.TB, sets ...db.MigrationSet) *db.Database {
	t.Helper()
	d, err := db.Connect(context.Background(), DatabaseConfig(t), sets...)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(d.Close)
	return d
}

// DatabaseConfig is a new, empty database, dropped when the test ends.
func DatabaseConfig(t testing.TB) db.Config {
	t.Helper()
	base, err := server()
	if err != nil {
		t.Fatalf("no PostgreSQL test server: %v\nStart Docker (colima start) or set TEST_DATABASE_URL.", err)
	}
	name := fmt.Sprintf("printcraft_go_%d_%d", os.Getpid(), databases.Add(1))
	admin := func(sql string) error {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		conn, err := pgx.Connect(ctx, base.String())
		if err != nil {
			return err
		}
		defer conn.Close(ctx)
		_, err = conn.Exec(ctx, sql)
		return err
	}
	if err := admin("CREATE DATABASE " + name); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := admin("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)"); err != nil {
			t.Logf("cannot drop %s: %v", name, err)
		}
	})
	own := *base
	own.Path = "/" + name
	return db.Config{Url: own.String(), MaxPoolSize: 4}
}

func findServer() (*url.URL, error) {
	raw := os.Getenv("TEST_DATABASE_URL")
	if raw == "" {
		port, err := startContainer()
		if err != nil {
			return nil, err
		}
		raw = fmt.Sprintf("postgresql://%s:%s@%s/postgres", testUser, testUser, port)
	}
	u, err := url.Parse(raw)
	if err != nil {
		return nil, err
	}
	deadline := time.Now().Add(60 * time.Second)
	for {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		conn, err := pgx.Connect(ctx, raw)
		if err == nil {
			err = conn.Ping(ctx)
			conn.Close(ctx)
		}
		cancel()
		if err == nil {
			return u, nil
		}
		if time.Now().After(deadline) {
			return nil, err
		}
		time.Sleep(200 * time.Millisecond) // the server announces readiness only by accepting connections
	}
}

func startContainer() (hostPort string, err error) {
	docker := func(args ...string) (string, error) {
		out, err := exec.Command("docker", args...).CombinedOutput()
		if err != nil {
			err = fmt.Errorf("docker %s: %w: %s", args[0], err, out)
		}
		return strings.TrimSpace(string(out)), err
	}
	address := func() (string, error) {
		out, err := docker("port", container, "5432/tcp")
		first, _, _ := strings.Cut(out, "\n")
		return strings.Replace(first, "0.0.0.0", "127.0.0.1", 1), err
	}
	if a, err := address(); err == nil && a != "" {
		return a, nil
	}
	_, runErr := docker("run", "-d", "--rm", "--name", container, "-p", "127.0.0.1::5432",
		"-e", "POSTGRES_USER="+testUser, "-e", "POSTGRES_PASSWORD="+testUser, "-e", "POSTGRES_DB=postgres",
		"postgres:17-alpine", "-c", "max_connections=500", "-c", "fsync=off", "-c", "synchronous_commit=off",
		"-c", "full_page_writes=off")
	// Another test process may have won the race for the name.
	for range 50 {
		if a, err := address(); err == nil && a != "" {
			return a, nil
		}
		time.Sleep(100 * time.Millisecond)
	}
	return "", runErr
}
