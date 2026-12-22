import { AsyncCache } from '../typescript/dist/index.js'
import { setTimeout as delay } from 'node:timers/promises'

for (const n of [1,8,32,64]) {
  let calls=0
  const cache=new AsyncCache(async key=>{calls++; await delay(2); return key},
    {capacity:1024, concurrency:16, pending:1024, timeoutMs:30000, maxAgeMs:60000})
  const times=[]
  const now=()=>Number(process.hrtime.bigint())
  async function worker(key) {
    for (let i=0;i<500;i++) {
      const t=now()
      if (i%10===0) cache.invalidate(key)
      if ((await cache.read(key)).value!==key) throw Error('value')
      times.push(now()-t)
    }
  }
  const start=now()
  await Promise.all(Array.from({length:n},(_,i)=>worker(String(i))))
  const elapsed=now()-start
  times.sort((a,b)=>a-b)
  if(calls!==n*50) throw Error('calls')
  console.log('LOAD TypeScript',n,calls,elapsed,...[50,95,99].map(p=>times[times.length*p/100-1]))
  await cache.close()
}
