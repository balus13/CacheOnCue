import "reflect-metadata";
import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";
import {
  BadRequestException,
  Controller,
  Delete,
  Get,
  HttpCode,
  Injectable,
  Module,
  Param,
  Query,
  ServiceUnavailableException,
  type OnModuleDestroy,
} from "@nestjs/common";
import { NestFactory } from "@nestjs/core";
import { AsyncCache, CacheBusy } from "cacheoncue";

@Injectable()
class Inventory implements OnModuleDestroy {
  calls = 0;
  readonly cache = new AsyncCache(
    async (key, signal) => {
      const generation = ++this.calls;
      await delay(15, undefined, { signal });
      return Object.freeze({ key, generation, quantity: 17 });
    },
    {
      capacity: 64,
      concurrency: 4,
      pending: 16,
      maxAgeMs: 60000,
      timeoutMs: 3000,
    },
  );

  async onModuleDestroy() {
    await this.cache.close();
  }
}

function validate(key: string) {
  if (!/^sku[1-9][0-9]{0,5}$/.test(key))
    throw new BadRequestException("Invalid SKU");
}

@Controller("inventory")
class InventoryController {
  private readonly inventory: Inventory;
  constructor(inventory: Inventory) {
    this.inventory = inventory;
  }

  @Get(":key")
  async read(@Param("key") key: string, @Query("refresh") refresh?: string) {
    validate(key);
    if (refresh !== undefined && refresh !== "true" && refresh !== "false") {
      throw new BadRequestException("Invalid refresh flag");
    }
    const cache = this.inventory.cache;
    try {
      const entry =
        refresh === "true" ? await cache.refresh(key) : await cache.read(key);
      return entry.value;
    } catch (error) {
      if (error instanceof CacheBusy) throw new ServiceUnavailableException();
      throw error;
    }
  }

  @Delete(":key")
  @HttpCode(204)
  invalidate(@Param("key") key: string) {
    validate(key);
    this.inventory.cache.invalidate(key);
  }
}

@Module({ controllers: [InventoryController], providers: [Inventory] })
class InventoryModule {}

const testing = process.argv.includes("--test");
const app = await NestFactory.create(InventoryModule, { logger: ["error"] });
app.enableShutdownHooks();
await app.listen(testing ? 0 : 3000, "127.0.0.1");
const url = (await app.getUrl()) + "/inventory/sku1";
if (testing) {
  const inventory = app.get(Inventory);
  try {
    const read = async (suffix = "") => {
      const response = await fetch(url + suffix);
      assert.equal(response.status, 200);
      return ((await response.json()) as { generation: number }).generation;
    };
    const reads = await Promise.all(Array.from({ length: 12 }, () => read()));
    assert.deepEqual(reads, Array(12).fill(1));
    assert.equal(await read("?refresh=true"), 2);
    assert.equal((await fetch(url, { method: "DELETE" })).status, 204);
    assert.equal(await read(), 3);
    assert.equal((await fetch(url + "bad")).status, 400);
    assert.equal(inventory.calls, 3);
  } finally {
    await app.close();
  }
  await assert.rejects(inventory.cache.read("sku1"), /Cache closed/);
  console.log(
    "PASS NestJS shared reads, refresh, invalidation, validation and teardown",
  );
} else {
  console.log("Local synthetic inventory at " + url);
}
