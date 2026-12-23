package main

import (
	"context"
	"fmt"
	"os"
	"runtime"
	"sort"
	"strconv"
	"sync"
	"sync/atomic"
	"time"

	"github.com/balus13/CacheOnCue/go/v2"
)

func main() {
	if os.Getenv("RETENTION") == "yes" {
		cfg := cacheoncue.Config{Capacity: 32, Concurrency: 16, Pending: 1024, Timeout: 30 * time.Second, MaxAge: time.Minute}
		c, err := cacheoncue.New(cfg, func(context.Context, string) ([]byte, error) { return make([]byte, 16384), nil })
		if err != nil {
			panic(err)
		}
		defer c.Close()
		for b := 0; b < 6; b++ {
			for i := 0; i < 1024; i++ {
				k := fmt.Sprintf("%d-%d", b, i)
				s, e := c.Read(context.Background(), k)
				if e != nil || len(s.Value) != 16384 {
					panic("value")
				}
				if i%4 == 0 {
					c.Invalidate(k)
				}
			}
			runtime.GC()
			var mem runtime.MemStats
			runtime.ReadMemStats(&mem)
			fmt.Println("HEAP Go", b, mem.HeapAlloc)
		}
		return
	}
	if os.Getenv("SHARED_TEST") == "yes" {
		var calls atomic.Int64
		cfg := cacheoncue.Config{Capacity: 1024, Concurrency: 16, Pending: 1024, Timeout: 30 * time.Second, MaxAge: time.Minute}
		c, err := cacheoncue.New(cfg, func(context.Context, string) (int64, error) {
			g := calls.Add(1)
			if g == 1 {
				return 0, fmt.Errorf("offline")
			}
			time.Sleep(5 * time.Millisecond)
			return g, nil
		})
		if err != nil {
			panic(err)
		}
		defer c.Close()
		if _, err = c.Read(context.Background(), "x"); err == nil {
			panic("missing failure")
		}
		for g := int64(2); g <= 21; g++ {
			if g > 2 {
				c.Invalidate("x")
			}
			var group sync.WaitGroup
			for j := 0; j < 128; j++ {
				group.Add(1)
				go func() {
					defer group.Done()
					s, e := c.Read(context.Background(), "x")
					if e != nil || s.Value != g {
						panic("generation")
					}
				}()
			}
			group.Wait()
			if calls.Load() != g {
				panic("calls")
			}
		}
		fmt.Println("SHARED Go 21")
		return
	}
	levels := []int{1, 8, 32, 64}
	if os.Getenv("WIDE") == "yes" {
		levels = []int{128, 256, 512, 1024}
	}
	for _, n := range levels {
		var calls atomic.Int64
		cfg := cacheoncue.Config{Capacity: 1024, Concurrency: 16, Pending: 1024, Timeout: 30 * time.Second, MaxAge: time.Minute}
		c, err := cacheoncue.New(cfg, func(ctx context.Context, key string) (string, error) {
			calls.Add(1)
			time.Sleep(2 * time.Millisecond)
			return key, nil
		})
		if err != nil {
			panic(err)
		}
		times := make([]int64, n*500)
		var wg sync.WaitGroup
		start := time.Now()
		for id := 0; id < n; id++ {
			wg.Add(1)
			go func(id int) {
				defer wg.Done()
				key := strconv.Itoa(id)
				for i := 0; i < 500; i++ {
					t := time.Now()
					if i%10 == 0 {
						c.Invalidate(key)
					}
					s, err := c.Read(context.Background(), key)
					if err != nil || s.Value != key {
						panic("read")
					}
					times[id*500+i] = time.Since(t).Nanoseconds()
				}
			}(id)
		}
		wg.Wait()
		elapsed := time.Since(start).Nanoseconds()
		sort.Slice(times, func(i, j int) bool { return times[i] < times[j] })
		if calls.Load() != int64(n*50) {
			panic("calls")
		}
		fmt.Println("LOAD Go", n, calls.Load(), elapsed, times[n*250-1], times[n*475-1], times[n*495-1])
		c.Close()
	}
}
