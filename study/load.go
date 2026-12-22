package main

import (
    "context"
    "fmt"
    "sort"
    "strconv"
    "sync"
    "sync/atomic"
    "time"

    "github.com/balus13/CacheOnCue/go/v2"
)

func main() {
    for _, n := range []int{1,8,32,64} {
        var calls atomic.Int64
        cfg := cacheoncue.Config{Capacity:1024,Concurrency:16,Pending:1024,Timeout:30*time.Second,MaxAge:time.Minute}
        c, err := cacheoncue.New(cfg, func(ctx context.Context,key string)(string,error) {
            calls.Add(1)
            time.Sleep(2*time.Millisecond)
            return key,nil
        })
        if err != nil { panic(err) }
        times := make([]int64,n*500)
        var wg sync.WaitGroup
        start := time.Now()
        for id:=0; id<n; id++ {
            wg.Add(1)
            go func(id int){
                defer wg.Done()
                key:=strconv.Itoa(id)
                for i:=0;i<500;i++ {
                    t:=time.Now()
                    if i%10==0 { c.Invalidate(key) }
                    s,err:=c.Read(context.Background(),key)
                    if err!=nil || s.Value!=key { panic("read") }
                    times[id*500+i]=time.Since(t).Nanoseconds()
                }
            }(id)
        }
        wg.Wait()
        elapsed:=time.Since(start).Nanoseconds()
        sort.Slice(times,func(i,j int) bool{return times[i]<times[j]})
        if calls.Load()!=int64(n*50) {panic("calls")}
        fmt.Println("LOAD Go",n,calls.Load(),elapsed,times[n*250-1],times[n*475-1],times[n*495-1])
        c.Close()
    }
}
