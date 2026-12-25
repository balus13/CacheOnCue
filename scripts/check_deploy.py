"""Helm 3 and PyYAML. Render only, with no cluster access."""

from pathlib import Path
import subprocess
import json
import yaml

chart = "deploy/cacheoncue"
version = Path("VERSION").read_text().strip()
if yaml.safe_load(Path(chart, "Chart.yaml").read_text())["appVersion"] != version:
    raise ValueError("Chart release mismatch")
subprocess.run(["helm", "lint", "--strict", chart], check=True)
command = ["helm", "template", "pilot", chart]
bad = subprocess.run(
    command + ["--set", "imagePullPolicy=invalid"], capture_output=True
)
if not bad.returncode or b"Use IfNotPresent or Never" not in bad.stderr:
    raise ValueError("Missing image policy guard")
for enabled, local in (
    ("true", False),
    ("false", False),
    ("true", True),
    ("false", True),
):
    flags = ["--set", "imagePullPolicy=Never"] if local else []
    raw = subprocess.check_output(command + ["--set", "metrics=" + enabled] + flags)
    resources = {r["kind"]: r["spec"] for r in yaml.safe_load_all(raw)}
    service, net = resources["Service"], resources["NetworkPolicy"]
    pod = resources["Deployment"]["template"]
    if (
        service["type"] != "ClusterIP"
        or service["selector"] != pod["metadata"]["labels"]
        or net["podSelector"]["matchLabels"] != service["selector"]
        or net["ingress"][0]["from"][0]["podSelector"]["matchLabels"]
        != {"cacheoncue-client": "pilot"}
        or pod["spec"].get("enableServiceLinks") is not False
        or pod["spec"]["automountServiceAccountToken"]
    ):
        raise ValueError("Unexpected exposure")
    container = pod["spec"]["containers"][0]
    if container["imagePullPolicy"] != ("Never" if local else "IfNotPresent"):
        raise ValueError("Image pull policy")
    security = container["securityContext"]
    if (
        security["allowPrivilegeEscalation"]
        or not security["readOnlyRootFilesystem"]
        or security["capabilities"]["drop"] != ["ALL"]
        or not pod["spec"]["securityContext"]["runAsNonRoot"]
    ):
        raise ValueError("Container permissions")
    env = {v["name"]: v for v in container["env"]}
    if (
        env["ADMIN_ENABLED"]["value"] != "false"
        or env["DEMO_METRICS"]["value"] != enabled
    ):
        raise ValueError("Incorrect flags")
    for key in ("REDIS_PASSWORD", "PG_PASSWORD", "PG_USER"):
        if env[key]["valueFrom"]["secretKeyRef"]["key"] != key or "value" in env[key]:
            raise ValueError(key)
rules = yaml.safe_load(Path("observability/storage-rules.yml").read_text())["groups"][
    0
]["rules"]
panels = json.loads(Path("observability/grafana/storage.json").read_text())["panels"]
if len(rules) != 3 or len(panels) != 4:
    raise ValueError("Monitoring coverage")
print(
    "PASS both Helm modes, Secret references, access selectors and monitoring inventory"
)
