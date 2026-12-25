import { request } from "node:http";
import type { AsyncCache } from "./cache.js";

export interface Scope {
  version: "v1";
  domain: string;
  source: string;
  cycle: string;
  revision: string;
  cutoff: string;
}

export interface PlanRequest {
  scope: Scope;
  candidates: {
    key: string;
    cohort: string;
    payments: string[];
    overdue?: boolean;
    automatic?: boolean;
    localHour?: number;
  }[];
  history?: readonly object[];
  trial?: object;
  offline?: boolean;
}

export interface Job {
  key: string;
  tier: "HOT";
  due: string;
  deadline: string;
}
export interface Plan {
  scope: Scope;
  profile: "ECONOMY" | "COVERAGE" | "DEMAND";
  reason: string;
  jobs: readonly Job[];
}

export class EngineError extends Error {}

const limit = 1024 * 1024;
const fields = [
  "version",
  "domain",
  "source",
  "cycle",
  "revision",
  "cutoff",
] as const;

function record(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function sameJob(a: unknown, b: Job): boolean {
  return (
    record(a) &&
    a.key === b.key &&
    a.tier === b.tier &&
    a.due === b.due &&
    a.deadline === b.deadline
  );
}

function instant(value: unknown): number {
  if (
    typeof value !== "string" ||
    !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,3})?Z$/.test(value)
  ) {
    throw new EngineError("Expected a UTC instant");
  }
  const ms = Date.parse(value);
  if (
    !Number.isFinite(ms) ||
    new Date(ms).toISOString().slice(0, 19) !== value.slice(0, 19)
  ) {
    throw new EngineError("Invalid instant");
  }
  return ms;
}

export class PredictionClient {
  readonly #port: number;
  readonly #token: string;
  readonly #timeout: number;
  readonly #now: () => number;

  constructor(
    port: number,
    token: string,
    timeoutMs = 3000,
    now: () => number = Date.now,
  ) {
    if (
      !Number.isInteger(port) ||
      port < 1 ||
      port > 65535 ||
      !/^[A-Za-z0-9._~-]{32,256}$/.test(token) ||
      !Number.isInteger(timeoutMs) ||
      timeoutMs < 1 ||
      timeoutMs > 60000
    ) {
      throw new RangeError("Invalid engine configuration");
    }
    this.#port = port;
    this.#token = token;
    this.#timeout = timeoutMs;
    this.#now = now;
  }

  async #post(
    operation: "plan" | "claim",
    payload: object,
  ): Promise<Record<string, unknown>> {
    const body = Buffer.from(JSON.stringify(payload));
    if (body.length > limit) throw new EngineError("Request too large");
    return new Promise((resolve, reject) => {
      const req = request(
        {
          host: "127.0.0.1",
          port: this.#port,
          path: "/v1/" + operation,
          method: "POST",
          agent: false,
          signal: AbortSignal.timeout(this.#timeout),
          headers: {
            Authorization: "Bearer " + this.#token,
            "Content-Type": "application/json",
            "Content-Length": body.length,
          },
        },
        (res) => {
          res.on("error", reject);
          if (res.statusCode === 409 && operation === "claim") {
            res.resume();
            resolve({ admission: "CONFLICT" });
            return;
          }
          if (res.statusCode !== 200) {
            reject(new EngineError("Engine returned HTTP " + res.statusCode));
            res.destroy();
            return;
          }
          let length = 0;
          const chunks: Buffer[] = [];
          res.on("data", (chunk: Buffer) => {
            length += chunk.length;
            if (length > limit)
              res.destroy(new EngineError("Response too large"));
            else chunks.push(chunk);
          });
          res.on("end", () => {
            try {
              const data: unknown = JSON.parse(
                Buffer.concat(chunks).toString("utf8"),
              );
              if (record(data)) return resolve(data);
            } catch {
              /* Never include response contents in errors. */
            }
            reject(new EngineError("Invalid engine response"));
          });
        },
      );
      req.on("error", reject);
      req.end(body);
    });
  }

  async plan(input: PlanRequest): Promise<Plan> {
    const scope = { ...input.scope };
    if (
      scope.version !== "v1" ||
      !fields.every(
        (k) => typeof scope[k] === "string" && scope[k].length > 0,
      ) ||
      !/^[1-9]\d*$/.test(scope.revision)
    )
      throw new EngineError("Invalid scope");
    const keys = new Set(input.candidates.map((c) => c.key));
    if (keys.has("") || keys.size !== input.candidates.length)
      throw new EngineError("Invalid candidates");
    const reply = await this.#post("plan", input);
    const { scope: echoed, profile, reason, jobs = [] } = reply;
    if (
      !record(echoed) ||
      !fields.every((k) => echoed[k] === scope[k]) ||
      !Array.isArray(jobs) ||
      typeof reason !== "string" ||
      !(
        profile === "ECONOMY" ||
        profile === "COVERAGE" ||
        (profile === "DEMAND" && jobs.length === 0)
      )
    )
      throw new EngineError("Invalid plan");
    const accepted: Job[] = [];
    for (const j of jobs) {
      if (
        !record(j) ||
        typeof j.key !== "string" ||
        !keys.delete(j.key) ||
        j.tier !== "HOT" ||
        typeof j.due !== "string" ||
        typeof j.deadline !== "string" ||
        instant(j.due) >= instant(j.deadline)
      ) {
        throw new EngineError("Invalid job");
      }
      accepted.push(
        Object.freeze({
          key: j.key,
          tier: "HOT",
          due: j.due,
          deadline: j.deadline,
        }),
      );
    }
    return Object.freeze({
      scope: Object.freeze(scope),
      profile,
      reason,
      jobs: Object.freeze(accepted),
    });
  }

  async prepare<V>(
    cache: AsyncCache<V>,
    plan: Plan,
    job: Job,
    authorized: (key: string) => boolean,
  ): Promise<boolean> {
    if (
      job.tier !== "HOT" ||
      !plan.jobs.some((item) => sameJob(item, job)) ||
      !(plan.profile === "ECONOMY" || plan.profile === "COVERAGE")
    )
      throw new EngineError("Job outside plan");
    const start = instant(job.due);
    const end = instant(job.deadline);
    const eligible = () => {
      const now = this.#now();
      return start <= now && now < end && authorized(job.key) === true;
    };
    if (!eligible()) return false;
    const reply = await this.#post("claim", {
      scope: plan.scope,
      key: job.key,
    });
    if (
      reply.admission !== "ACCEPTED" ||
      !sameJob(reply.job, job) ||
      !eligible()
    )
      return false;
    await cache.refresh(job.key);
    return true;
  }
}
