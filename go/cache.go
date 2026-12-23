// Package cacheoncue provides process-local snapshots and optional HTTP planning.
package cacheoncue

import (
	"container/list"
	"context"
	"errors"
	"sync"
	"time"
)

var (
	ErrBusy        = errors.New("cacheoncue: pending load limit reached")
	ErrClosed      = errors.New("cacheoncue: cache closed")
	ErrInvalidated = errors.New("cacheoncue: load invalidated")
)

// Config bounds memory, concurrent source calls and time spent waiting for a slot.
// Zero RefreshAfter disables automatic refresh. Now must be safe for concurrent use.
type Config struct {
	Capacity, Concurrency, Pending int
	MaxAge, RefreshAfter, Timeout  time.Duration
	Now                            func() time.Time
}

type Snapshot[V any] struct {
	Value      V
	VerifiedAt time.Time
}

type entry[V any] struct {
	key string
	Snapshot[V]
	attempt time.Time
}

type load[V any] struct {
	done chan struct{}
	snap Snapshot[V]
	err  error
}

// Cache must be used by pointer. Each instance belongs to one authorization scope.
type Cache[V any] struct {
	cfg    Config
	source func(context.Context, string) (V, error)
	root   context.Context
	cancel context.CancelFunc
	slots  chan struct{}

	mu       sync.Mutex
	lru      list.List
	entries  map[string]*list.Element
	loads    map[string]*load[V]
	pending  int
	failures uint64
	wg       sync.WaitGroup
}

// New creates an empty cache. The source must honor cancellation and return immutable values.
func New[V any](cfg Config, source func(context.Context, string) (V, error)) (*Cache[V], error) {
	if source == nil || cfg.Capacity < 1 || cfg.Concurrency < 1 || cfg.Pending < 1 ||
		cfg.MaxAge < 0 || cfg.RefreshAfter < 0 || cfg.Timeout <= 0 {
		return nil, errors.New("cacheoncue: invalid configuration")
	}
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	root, cancel := context.WithCancel(context.Background())
	return &Cache[V]{
		cfg: cfg, source: source, root: root, cancel: cancel,
		slots:   make(chan struct{}, cfg.Concurrency),
		entries: make(map[string]*list.Element),
		loads:   make(map[string]*load[V]),
	}, nil
}

// Read returns a usable snapshot immediately, even during a background refresh.
func (c *Cache[V]) Read(ctx context.Context, key string) (Snapshot[V], error) {
	return c.read(ctx, key, false)
}

// Refresh bypasses age checks and joins any current load for the key.
func (c *Cache[V]) Refresh(ctx context.Context, key string) (Snapshot[V], error) {
	return c.read(ctx, key, true)
}

func (c *Cache[V]) read(ctx context.Context, key string, force bool) (Snapshot[V], error) {
	var zero Snapshot[V]
	if err := ctx.Err(); err != nil {
		return zero, err
	}
	c.mu.Lock()
	if c.root.Err() != nil {
		c.mu.Unlock()
		return zero, ErrClosed
	}
	if !force {
		if el := c.entries[key]; el != nil {
			e := el.Value.(*entry[V])
			now := c.cfg.Now()
			age := now.Sub(e.VerifiedAt)
			if age >= 0 && age <= c.cfg.MaxAge {
				c.lru.MoveToFront(el)
				d := c.cfg.RefreshAfter
				if d > 0 && age >= d && (now.Before(e.attempt) || now.Sub(e.attempt) >= d) &&
					c.pending < c.cfg.Pending && c.loads[key] == nil {
					e.attempt = now
					c.start(key, true)
				}
				s := e.Snapshot
				c.mu.Unlock()
				return s, nil
			}
		}
	}
	f := c.loads[key]
	if f == nil {
		if c.pending >= c.cfg.Pending {
			c.mu.Unlock()
			return zero, ErrBusy
		}
		f = c.start(key, false)
	}
	c.mu.Unlock()
	select {
	case <-ctx.Done():
		return zero, ctx.Err()
	case <-f.done:
		return f.snap, f.err
	}
}

// start runs under mu. A single waiter's cancellation cannot cancel shared work.
func (c *Cache[V]) start(key string, background bool) *load[V] {
	f := &load[V]{done: make(chan struct{})}
	c.loads[key] = f
	c.pending++
	c.wg.Add(1)
	ctx, cancel := context.WithTimeout(c.root, c.cfg.Timeout)
	go func() {
		defer c.wg.Done()
		defer cancel()
		var v V
		var err error
		select {
		case c.slots <- struct{}{}:
			if ctx.Err() == nil {
				v, err = c.source(ctx, key)
			}
			<-c.slots
		case <-ctx.Done():
		}
		c.mu.Lock()
		defer c.mu.Unlock()
		c.pending--
		current := c.loads[key] == f
		if current {
			delete(c.loads, key)
		}
		switch {
		case c.root.Err() != nil:
			f.err = ErrClosed
		case !current:
			f.err = ErrInvalidated
		case ctx.Err() != nil:
			f.err = ctx.Err()
		case err != nil:
			f.err = err
		default:
			f.snap = Snapshot[V]{v, c.cfg.Now()}
			c.remove(key)
			c.entries[key] = c.lru.PushFront(&entry[V]{key, f.snap, f.snap.VerifiedAt})
			if c.lru.Len() > c.cfg.Capacity {
				c.remove(c.lru.Back().Value.(*entry[V]).key)
			}
		}
		if background && f.err != nil && current {
			c.failures++
		}
		close(f.done)
	}()
	return f
}

func (c *Cache[V]) remove(key string) {
	if el := c.entries[key]; el != nil {
		c.lru.Remove(el)
		delete(c.entries, key)
	}
}

// Invalidate detaches in-flight work so a late result cannot restore the entry.
func (c *Cache[V]) Invalidate(key string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.remove(key)
	delete(c.loads, key)
}

func (c *Cache[V]) BackgroundFailures() uint64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.failures
}

// Close cancels source calls and waits for them to exit. Do not call from a source.
func (c *Cache[V]) Close() {
	c.mu.Lock()
	c.cancel()
	clear(c.entries)
	clear(c.loads)
	c.lru.Init()
	c.mu.Unlock()
	c.wg.Wait()
}
