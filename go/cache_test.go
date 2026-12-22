package cacheoncue

import (
	"context"
	"encoding/csv"
	"errors"
	"os"
	"strconv"
	"sync/atomic"
	"testing"
	"time"
)

var ctx = context.Background()

func config() Config {
	return Config{Capacity: 2, Concurrency: 2, Pending: 2, MaxAge: time.Minute, Timeout: 5 * time.Second}
}

func newCache(t *testing.T, cfg Config, source func(context.Context, string) (int, error)) *Cache[int] {
	t.Helper()
	c, err := New(cfg, source)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(c.Close)
	return c
}

func TestSharedTrace(t *testing.T) {
	file, err := os.Open("../conformance/cache.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	rows, err := csv.NewReader(file).ReadAll()
	if err != nil || len(rows) < 8 {
		t.Fatal("invalid fixture", err)
	}
	var now, calls atomic.Int64
	cfg := config()
	cfg.Now = func() time.Time { return time.Unix(now.Load(), 0) }
	c := newCache(t, cfg, func(context.Context, string) (int, error) { return int(calls.Add(1)), nil })
	for _, r := range rows[1:] {
		ts, err := strconv.ParseInt(r[1], 10, 64)
		if err != nil {
			t.Fatal(err)
		}
		now.Store(ts)
		read := c.Read
		switch r[2] {
		case "REFRESH":
			read = c.Refresh
		case "INVALIDATE_READ":
			c.Invalidate("k")
		case "READ":
		default:
			t.Fatal(r)
		}
		s, err := read(ctx, "k")
		if err != nil || strconv.Itoa(s.Value) != r[3] {
			t.Fatal(r, s, err)
		}
	}
}

func TestDetachedCompletion(t *testing.T) {
	var calls atomic.Int32
	started, release := make(chan struct{}), make(chan struct{})
	c := newCache(t, config(), func(ctx context.Context, key string) (int, error) {
		n := calls.Add(1)
		if n == 1 {
			close(started)
			select {
			case <-release:
			case <-ctx.Done():
			}
		}
		return int(n), nil
	})
	result := make(chan error, 1)
	go func() { _, err := c.Read(ctx, "k"); result <- err }()
	<-started
	c.Invalidate("k")
	s, err := c.Read(ctx, "k")
	close(release)
	if err != nil || s.Value != 2 || !errors.Is(<-result, ErrInvalidated) {
		t.Fatal("stale completion accepted", s, err)
	}
	if hit, err := c.Read(ctx, "k"); err != nil || hit != s {
		t.Fatal(hit, err)
	}
}

func TestSharedCancellationAndLimit(t *testing.T) {
	cfg := config()
	cfg.Pending, cfg.Concurrency = 1, 1
	var calls atomic.Int32
	started, release := make(chan struct{}), make(chan struct{})
	c := newCache(t, cfg, func(ctx context.Context, key string) (int, error) {
		if calls.Add(1) == 1 {
			close(started)
		}
		select {
		case <-release:
			return 17, nil
		case <-ctx.Done():
			return 0, ctx.Err()
		}
	})
	wait, cancel := context.WithCancel(ctx)
	defer cancel()
	result := make(chan error, 1)
	go func() { _, err := c.Read(wait, "k"); result <- err }()
	<-started
	cancel()
	if !errors.Is(<-result, context.Canceled) {
		t.Fatal("waiter did not cancel")
	}
	if _, err := c.Read(ctx, "other"); !errors.Is(err, ErrBusy) {
		t.Fatal(err)
	}
	results := make(chan bool, 32)
	for i := 0; i < cap(results); i++ {
		go func() {
			s, err := c.Read(ctx, "k")
			results <- err == nil && s.Value == 17
		}()
	}
	close(release)
	for i := 0; i < cap(results); i++ {
		if !<-results {
			t.Fatal("shared read failed")
		}
	}
	if calls.Load() != 1 {
		t.Fatal(calls.Load())
	}
	c.Close()
	if _, err := c.Read(ctx, "k"); !errors.Is(err, ErrClosed) {
		t.Fatal(err)
	}
}

func TestLRU(t *testing.T) {
	var calls atomic.Int32
	c := newCache(t, config(), func(context.Context, string) (int, error) { return int(calls.Add(1)), nil })
	for i, k := range []string{"a", "b", "a", "c", "b"} {
		s, err := c.Read(ctx, k)
		if err != nil || s.Value != []int{1, 2, 1, 3, 4}[i] {
			t.Fatal(i, s, err)
		}
	}
}

func TestBackgroundFailure(t *testing.T) {
	var now, calls atomic.Int64
	cfg := config()
	cfg.Now = func() time.Time { return time.Unix(now.Load(), 0) }
	cfg.RefreshAfter = 10 * time.Second
	c := newCache(t, cfg, func(context.Context, string) (int, error) {
		if calls.Add(1) == 2 {
			return 0, errors.New("offline")
		}
		return 1, nil
	})
	first, err := c.Read(ctx, "a")
	if err != nil {
		t.Fatal(err)
	}
	now.Store(10)
	s, err := c.Read(ctx, "a")
	c.wg.Wait()
	if err != nil || s != first || c.BackgroundFailures() != 1 {
		t.Fatal(s, err)
	}
	s, err = c.Read(ctx, "a")
	c.wg.Wait()
	if err != nil || s != first || calls.Load() != 2 {
		t.Fatal("retry was not throttled")
	}
	now.Store(20)
	_, _ = c.Read(ctx, "a")
	c.wg.Wait()
	s, err = c.Read(ctx, "a")
	if err != nil || s.VerifiedAt.Unix() != 20 || calls.Load() != 3 {
		t.Fatal(s, err)
	}
}

func TestTimeout(t *testing.T) {
	cfg := config()
	cfg.Timeout = 10 * time.Millisecond
	c := newCache(t, cfg, func(ctx context.Context, key string) (int, error) {
		<-ctx.Done()
		return 9, nil
	})
	if _, err := c.Read(ctx, "x"); !errors.Is(err, context.DeadlineExceeded) {
		t.Fatal(err)
	}
}
