package cacheoncue

import (
	"context"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func exampleRequest(t *testing.T) []byte {
	b, err := os.ReadFile("../examples/engine/plan.json")
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func TestAdmission(t *testing.T) {
	body := exampleRequest(t)
	var in struct{ Scope Scope }
	if err := json.Unmarshal(body, &in); err != nil {
		t.Fatal(err)
	}
	token := strings.Repeat("x", 32)
	job := Job{"sku1", "HOT", "2024-05-15T00:00:00Z", "2024-05-15T00:05:00Z"}
	var claims, calls atomic.Int32
	var duplicate atomic.Bool
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "POST" || r.Header.Get("Authorization") != "Bearer "+token {
			w.WriteHeader(401)
			return
		}
		switch r.URL.Path {
		case "/v1/plan":
			jobs := []Job{job}
			if duplicate.Load() {
				jobs = append(jobs, job)
			}
			json.NewEncoder(w).Encode(Plan{in.Scope, "ECONOMY", "SELECTED", jobs})
		case "/v1/claim":
			j := job
			if claims.Add(1) == 2 {
				j.Key = "other"
			}
			json.NewEncoder(w).Encode(map[string]any{"admission": "ACCEPTED", "job": j})
		default:
			w.WriteHeader(404)
		}
	}))
	defer server.Close()
	now, end, _ := job.window()
	client, err := NewClient(server.Listener.Addr().(*net.TCPAddr).Port, token, time.Second, func() time.Time { return now })
	if err != nil {
		t.Fatal(err)
	}
	p, err := client.Plan(ctx, body)
	if err != nil {
		t.Fatal(err)
	}
	c := newCache(t, config(), func(context.Context, string) (int, error) { return int(calls.Add(1)), nil })
	allow := func(string) bool { return true }
	checks := 0
	revoked := func(string) bool { checks++; return checks == 1 }
	for _, authorize := range []func(string) bool{revoked, allow} {
		if ok, err := c.Prepare(ctx, client, p, job, authorize); err != nil || ok || calls.Load() != 0 {
			t.Fatal("unauthorized or mismatched job", err)
		}
	}
	if ok, err := c.Prepare(ctx, client, p, job, allow); !ok || err != nil || calls.Load() != 1 {
		t.Fatal(err)
	}
	now = end
	if ok, err := c.Prepare(ctx, client, p, job, allow); ok || err != nil || claims.Load() != 3 {
		t.Fatal("exclusive deadline violated")
	}
	duplicate.Store(true)
	if _, err := client.Plan(ctx, body); err != ErrProtocol {
		t.Fatal("duplicate job accepted", err)
	}
}

// TestJVM runs only inside the fixed-clock integration harness.
func TestJVM(t *testing.T) {
	if os.Getenv("CACHEONCUE_TEST_PORT") == "" {
		t.Skip("run :cacheoncue-engine:verifyGo")
	}
	port, err := strconv.Atoi(os.Getenv("CACHEONCUE_TEST_PORT"))
	if err != nil {
		t.Fatal(err)
	}
	client, err := NewClient(port, os.Getenv("CACHEONCUE_TOKEN"), 5*time.Second, func() time.Time {
		return time.Date(2024, 5, 15, 0, 0, 1, 0, time.UTC)
	})
	if err != nil {
		t.Fatal(err)
	}
	body := exampleRequest(t)
	p, err := client.Plan(ctx, body)
	if err != nil || p.Profile != "ECONOMY" || len(p.Jobs) != 1 {
		t.Fatal("unexpected plan", err)
	}
	var calls atomic.Int32
	c := newCache(t, config(), func(context.Context, string) (int, error) { calls.Add(1); return 17, nil })
	allow := func(k string) bool { return k == "sku1" }
	for _, expected := range []bool{true, false} {
		if ok, err := c.Prepare(ctx, client, p, p.Jobs[0], allow); err != nil || ok != expected {
			t.Fatal("claim mismatch", ok, err)
		}
	}
	if s, err := c.Read(ctx, "sku1"); err != nil || s.Value != 17 || calls.Load() != 1 {
		t.Fatal("expected local hit", err)
	}
	var request map[string]any
	if err := json.Unmarshal(body, &request); err != nil {
		t.Fatal(err)
	}
	request["offline"] = true
	request["scope"].(map[string]any)["revision"] = "2"
	body, err = json.Marshal(request)
	if err != nil {
		t.Fatal(err)
	}
	replacement, err := client.Plan(ctx, body)
	if err != nil || replacement.Profile != "DEMAND" || len(replacement.Jobs) != 0 {
		t.Fatal("revision replacement failed", err)
	}
	if ok, err := c.Prepare(ctx, client, p, p.Jobs[0], allow); ok || err != nil || calls.Load() != 1 {
		t.Fatal("obsolete revision executed")
	}
}
