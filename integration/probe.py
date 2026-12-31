"""Local synthetic two-JVM fault harness. No connection parameters from the host."""

import sys
import os, socket, subprocess as sp, time, tempfile, secrets, select
from pathlib import Path
from contextlib import ExitStack

base = Path(".servers").resolve()
pg = base / "pg/bin"


def free():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def halt(p):
    if p.poll() is None:
        p.terminate()
        try:
            p.wait(5)
        except sp.TimeoutExpired:
            p.kill()
            p.wait()


def command(*args):
    sp.run(args, check=True, stdout=sp.DEVNULL, timeout=30)


def startdb():
    try:
        command(pg / "pg_ctl", "-D", data, "-l", tmp / "postgres.log", "-w", "start")
    except sp.CalledProcessError:
        print((tmp / "postgres.log").read_text()[-1000:])
        raise


def stopdb():
    if (data / "postmaster.pid").exists():
        command(pg / "pg_ctl", "-D", data, "-m", "fast", "-w", "stop")


def redis():
    p = sp.Popen([base / "redis-server", tmp / "redis.conf"], stdout=sp.DEVNULL)
    cleanup.callback(halt, p)
    for _ in range(150):
        if p.poll() is not None:
            raise RuntimeError("redis startup failed")
        try:
            with socket.create_connection(("127.0.0.1", rp), 0.2):
                return p
        except OSError:
            time.sleep(0.02)
    raise TimeoutError("redis")


def expect(p, cmd, expected):
    if cmd:
        p.stdin.write(cmd + "\n")
        p.stdin.flush()
    if not select.select(
        [p.stdout], [], [], 30 if sys.argv[1:] == ["--lettuce"] else 12
    )[0]:
        raise TimeoutError(cmd)
    received = p.stdout.readline().strip()
    if expected is not None and received != expected:
        raise RuntimeError((cmd, received, expected))
    return received


def worker():
    w = sp.Popen(
        [
            "java",
            "-Duser.timezone=UTC",
            "-cp",
            os.environ["CP"] + ":build/integration.jar",
            "example.cacheoncue.integration.WorkerKt",
        ],
        stdin=sp.PIPE,
        stdout=sp.PIPE,
        text=True,
        env=dict(env, DC_NODE=secrets.token_hex(8)),
    )
    cleanup.callback(halt, w)
    expect(w, None, "READY")
    return w


if __name__ == "__main__":
    if os.getuid() == 0:
        raise RuntimeError("Run as unprivileged account")
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix="dc20-") as d, ExitStack() as cleanup:
        tmp = Path(d)
        data = tmp / "data"
        pp, rp = free(), free()
        while pp == rp:
            rp = free()
        env = dict(
            os.environ,
            DC_PG=str(pp),
            DC_REDIS=str(rp),
            DC_PASS=secrets.token_hex(24),
            DC_RPASS=secrets.token_hex(24),
        )
        (tmp / "password").write_text(env["DC_PASS"] + "\n")
        command(
            pg / "initdb",
            "-D",
            data,
            "--locale=C",
            "-E",
            "UTF8",
            "-U",
            "dc",
            "--auth=scram-sha-256",
            "--pwfile",
            tmp / "password",
        )
        (tmp / "password").unlink()
        stack = sys.argv[1:] in (
            ["--stack"],
            ["--stack-full"],
            ["--soak"],
            ["--refresh-load"],
        )
        with (data / "postgresql.conf").open("a") as f:
            if stack:
                f.write("\nlog_connections=on\n")
            f.write(
                f"\nlisten_addresses='127.0.0.1'\nport={pp}\nunix_socket_directories=''\n"
            )
        (tmp / "redis.conf").write_text(
            f'bind 127.0.0.1\nport {rp}\ndir {tmp}\nsave ""\nappendonly no\nrequirepass '
            + env["DC_RPASS"]
            + "\n"
        )
        cleanup.callback(stopdb)
        startdb()
        r = redis()
        if sys.argv[1:] == ["--lettuce"]:
            from stack_load import connections

            child = sp.Popen(
                [
                    "java",
                    "-XX:ActiveProcessorCount=4",
                    "-cp",
                    env["LETTUCE_CP"],
                    "io.github.balus13.cacheoncue.lettuce.LettuceProbeKt",
                ],
                stdin=sp.PIPE,
                stdout=sp.PIPE,
                text=True,
                env=env,
            )
            cleanup.callback(halt, child)
            expect(child, None, "CONNECTED")
            before = connections(env)
            expect(child, "go", "SHARED")
            if connections(env) != before + 1:
                raise RuntimeError("Extra Redis connections during shared workload")
            halt(r)
            expect(child, "down", "OFFLINE")
            r = redis()
            expect(child, "up", "RECOVERED")
            if child.wait(15):
                raise RuntimeError("Lettuce shutdown")
            print("PASS Lettuce shared connection, binary compatibility and recovery")
            sys.exit(0)
        if stack or sys.argv[1:] in (["--spring"], ["--refresh"], ["--monitor"]):
            env.update(
                PG_PORT=str(pp),
                PG_USER="dc",
                PG_PASSWORD=env["DC_PASS"],
                REDIS_PORT=str(rp),
                REDIS_PASSWORD=env["DC_RPASS"],
                PG_HOST="127.0.0.1",
                REDIS_HOST="127.0.0.1",
                DEMO_ADDRESS="127.0.0.1",
                ADMIN_TOKEN=secrets.token_hex(32),
                DEMO_PORT=str(free()),
            )

            def check(mode):
                sp.run(
                    [sys.executable, "examples/spring/check.py", mode],
                    check=True,
                    env=env,
                    timeout=100,
                )

            if stack:
                # The stable-snapshot test forbids origin calls. The default 15-minute
                # background refresh is exercised separately with an accelerated clock interval.
                env.update(CACHEONCUE_REFRESHAFTER="96h", CACHEONCUE_MAXAGE="96h")
                import stack_load

                def process():
                    return sp.Popen(
                        [
                            "java",
                            "-cp",
                            "examples/spring/build/install/cacheoncue-demo/lib/*",
                            "demo.InventoryKt",
                        ],
                        env=env,
                        stdout=sp.DEVNULL,
                    )

                def restart():
                    global r
                    r = redis()

                if sys.argv[1:] == ["--refresh-load"]:
                    import refresh_load

                    refresh_load.run(env, process, lambda: halt(r), restart, check)
                    sys.exit(0)

                stack_load.run(
                    env,
                    tmp / "postgres.log",
                    process,
                    lambda: halt(r),
                    restart,
                    check,
                    sys.argv[1] in ("--stack-full", "--soak"),
                    sys.argv[1] == "--soak",
                )
                sys.exit(0)

            if sys.argv[1:] == ["--monitor"]:
                from monitor import verify

                env.update(ADMIN_ENABLED="false", DEMO_METRICS="true")
                proc = sp.Popen(
                    [
                        "java",
                        "-cp",
                        "examples/spring/build/install/cacheoncue-demo/lib/*",
                        "demo.InventoryKt",
                    ],
                    env=env,
                    stdout=sp.DEVNULL,
                )
                try:
                    check("disabled")
                    verify(env, free, halt)
                finally:
                    halt(proc)
                sys.exit(0)
            refresh = sys.argv[1:] == ["--refresh"]
            if refresh:
                env.update(CACHEONCUE_REFRESHAFTER="3s")
            for enabled in ("true",) if refresh else ("false", "true"):
                env.update(ADMIN_ENABLED=enabled)
                proc = sp.Popen(
                    [
                        "java",
                        "-cp",
                        "examples/spring/build/install/cacheoncue-demo/lib/*",
                        "demo.InventoryKt",
                    ],
                    env=env,
                    stdout=sp.DEVNULL,
                )
                try:
                    if refresh:
                        check("refresh")
                    elif enabled == "false":
                        check("disabled")
                    else:
                        check("live")
                        halt(r)
                        check("degraded")
                        r = redis()
                        check("ready")
                        stopdb()
                        check("down")
                        startdb()
                        check("ready")
                finally:
                    halt(proc)
            sys.exit(0)
        if sys.argv[1:] == ["--cluster"]:
            cp = (
                os.environ["CLUSTER_CP"]
                + os.pathsep
                + str(base / "postgresql-42.7.12.jar")
            )
            java = [
                "java",
                "-XX:ActiveProcessorCount=3",
                "-Xmx256m",
                "-cp",
                cp,
                "io.github.balus13.cacheoncue.cluster.ClusterProbeKt",
            ]

            def run_phase(phase):
                sp.run(java + [phase], env=env, check=True, timeout=60)

            def launch(*args):
                child = sp.Popen(
                    java + list(args), env=env, stdin=sp.PIPE, stdout=sp.PIPE, text=True
                )
                cleanup.callback(halt, child)
                return child

            def finish(child, message):
                output, _ = child.communicate(message + "\n", timeout=90)
                print(output.strip())
                if child.returncode:
                    raise RuntimeError(child.returncode)

            run_phase("seed")
            watcher = launch("watch")
            expect(watcher, None, "READY")
            run_phase("invalidate")
            finish(watcher, "sync")
            holder = launch("hold")
            expect(holder, None, "READY")
            holder.kill()
            holder.wait()
            run_phase("recover")
            nodes = [launch("load", str(i)) for i in range(3)]
            for child in nodes:
                expect(child, None, "READY")
            for child in nodes:
                child.stdin.write("go\n")
                child.stdin.flush()
            for child in nodes:
                if child.wait(timeout=120):
                    raise RuntimeError(child.returncode)
                print(child.stdout.read().strip())
            run_phase("audit")
            run_phase("checks")
            sys.exit(0)
        if sys.argv[1:] == ["--display"]:
            cp = (
                os.environ["DISPLAY_CP"]
                + os.pathsep
                + str(base / "postgresql-42.7.12.jar")
            )
            # Keep the password out of the process list and of failure messages.
            (tmp / "pgpass").write_text(f"127.0.0.1:{pp}:*:dc:{env['DC_PASS']}\n")
            env.update(PGPASSFILE=str(tmp / "pgpass"))
            url = (
                f"jdbc:postgresql://127.0.0.1:{pp}/postgres"
                "?user=dc&connectTimeout=2&socketTimeout=10&sslmode=disable"
            )

            def display(name, *args):
                sp.run(
                    [
                        "java",
                        "-Xmx256m",
                        "-cp",
                        cp,
                        "io.github.balus13.cacheoncue.adaptive." + name,
                        url,
                        *args,
                    ],
                    env=env,
                    check=True,
                    timeout=60,
                )

            display("InvoicePostgres")
            display("RestartPostgres", "restart", "seed")
            stopdb()
            startdb()
            display("RestartPostgres", "restart", "recover")
            sys.exit(0)
        if sys.argv[1:] == ["--distributed"]:
            cp = (
                os.environ["STORAGE_CP"]
                + os.pathsep
                + str(base / "postgresql-42.7.12.jar")
            )
            sp.run(
                [
                    "java",
                    "-Xmx256m",
                    "-cp",
                    cp,
                    "io.github.balus13.cacheoncue.storage.StorageProbeKt",
                    "distributed",
                ],
                env=env,
                check=True,
                timeout=900,
            )
            sys.exit(0)
        if sys.argv[1:] == ["--storage"]:

            def storage(scenario):
                cp = (
                    os.environ["STORAGE_CP"]
                    + os.pathsep
                    + str(base / "postgresql-42.7.12.jar")
                )
                sp.run(
                    [
                        "java",
                        "-cp",
                        cp,
                        "io.github.balus13.cacheoncue.storage.StorageProbeKt",
                        scenario,
                    ],
                    env=env,
                    check=True,
                    timeout=40,
                )

            storage("plan")
            storage("repair")
            storage("expiry")
            halt(r)
            storage("redis-down")
            r = redis()
            storage("restore")
            storage("timing")
            stopdb()
            storage("pg-down")
            startdb()
            storage("race")
            sys.exit(0)
        a, b = worker(), worker()
        assert a.pid != b.pid
        expect(a, "early", "APPLIED")
        expect(b, "read", "DURABLE 0 1 due")
        expect(a, "stage", "APPLIED")
        a.kill()
        a.wait()
        expect(b, "pending", "true")
        expect(b, "replay", "DUPLICATE")
        expect(b, "pendingScan", "1")
        expect(b, "repair", "false")
        a = worker()
        expect(a, "read", "HOT 0 2 due")
        expect(a, "isolation", "true")
        expect(b, "guard", "BYPASS_OK")
        expect(a, "read", "HOT 0 2 due")
        print(
            "P6 PASS strict opt-out bypasses hot and durable data on unavailable source"
        )
        print(
            "T06 PASS JVM killed after durable commit, peer replay idempotent, HOT restored, tenants isolated"
        )
        expect(a, "race", "IN_FLIGHT")
        expect(b, "pay", "APPLIED")
        expect(b, "pay", "DUPLICATE")
        expect(b, "read", "UNAVAILABLE")
        expect(b, "paid", "APPLIED")
        expect(a, "resume", "SUPERSEDED")
        expect(a, "old", "SUPERSEDED")
        expect(a, "read", "HOT 1 1 paid")
        print(
            "T10 PASS old response after payment rejected, duplicate event ignored, both JVMs share generation"
        )
        expect(a, "short", "APPLIED")
        ttl = int(expect(b, "ttl", None))
        if not 0 < ttl <= 600:
            raise RuntimeError(("ttl", ttl))
        time.sleep(0.7)
        expect(b, "read", "DURABLE 1 2 paid")
        print("T07 PASS DURABLE -> HOT -> DURABLE after Redis TTL (600 ms)")
        expect(a, "warm", "APPLIED")
        expect(b, "read", "HOT 1 3 due")
        expect(a, "race", "IN_FLIGHT")
        halt(r)
        expect(b, "read", "DURABLE 1 3 due")
        expect(b, "pending", "false")
        # Second distinct payment while Redis is unreachable.
        expect(b, "pay2", "APPLIED")
        expect(a, "resume", "SUPERSEDED")
        expect(b, "paid2", "APPLIED")
        expect(b, "pending", "true")
        for w in [a, b]:
            expect(w, "read", "DURABLE 2 1 paid")
        r = redis()
        start = time.monotonic()
        expect(a, "pendingScan", "1")
        expect(b, "read", "HOT 2 1 paid")
        print(
            "T20 PASS Redis stopped, payment applied, both JVMs read durable, Redis restart + explicit repair"
        )
        print(
            f"repair_to_peer_read_ms={(time.monotonic() - start) * 1000:.1f} (one observation, excludes restart)"
        )
        for w in (a, b):
            expect(w, "cas", "LOCKSTEP")
        for w in (a, b):
            w.stdin.write("resume\n")
            w.stdin.flush()
        outcomes = sorted(expect(w, None, None) for w in (a, b))
        if outcomes != ["APPLIED", "SUPERSEDED"]:
            raise RuntimeError(outcomes)
        for w in (a, b):
            expect(w, "read", "HOT 2 2 paid")
        print("CAS PASS two independent writers, only one revision accepted")
        expect(a, "race", "IN_FLIGHT")
        expect(a, "resume", "DISPLAYED")
        expect(b, "pay3", "APPLIED")
        expect(a, "read", "UNAVAILABLE")
        expect(b, "short", "APPLIED")
        expect(a, "read", "HOT 3 1 paid")
        print(
            "T10 PASS response before invalidation, invalidated copy no longer served"
        )
        expect(b, "cas", "LOCKSTEP")
        expect(b, "resume", "APPLIED")
        stopdb()
        expect(a, "read", "DB_UNAVAILABLE")
        startdb()
        expect(a, "read", "HOT 3 2 paid")
        print(
            "T20 PASS PostgreSQL stopped, no unverified display, recovery after restart"
        )
