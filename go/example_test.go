package cacheoncue_test

import (
	"context"
	"fmt"
	"time"

	"github.com/balus13/CacheOnCue/go/v2"
)

func ExampleNew() {
	cfg := cacheoncue.Config{
		Capacity: 64, Concurrency: 4, Pending: 16,
		MaxAge: time.Minute, Timeout: time.Second,
	}
	cache, err := cacheoncue.New(cfg, func(ctx context.Context, key string) (int, error) {
		fmt.Println("loading", key)
		return 17, nil
	})
	if err != nil {
		panic(err)
	}
	defer cache.Close()
	for i := 0; i < 2; i++ {
		s, err := cache.Read(context.Background(), "sku1")
		if err != nil {
			panic(err)
		}
		fmt.Println(s.Value)
	}
	// Output:
	// loading sku1
	// 17
	// 17
}
