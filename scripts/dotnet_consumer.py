"""Exercise a net11.0 application against the original net10.0 package."""

from pathlib import Path
import os
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
feed = root / "dotnet/bin"
version = (root / "VERSION").read_text().strip()
if not (feed / f"CacheOnCue.{version}.nupkg").is_file():
    raise SystemExit("Build the .NET 10 package first")
if not subprocess.check_output(["dotnet", "--version"], text=True, cwd=root).startswith(
    "11."
):
    raise SystemExit("Select the .NET 11 SDK for the consumer")
with tempfile.TemporaryDirectory(dir=root) as tmp:
    target = Path(tmp)
    env = {**os.environ, "NUGET_PACKAGES": str(target / "packages")}
    source = root / "dotnet/Checks"
    project = target / "Checks.csproj"
    spec = (source / project.name).read_text()
    if (
        spec.count("<TargetFramework>net10.0</TargetFramework>") != 1
        or f'Version="[{version}]"' not in spec
    ):
        raise ValueError("Unexpected dependency or framework")
    project.write_text(spec.replace(">net10.0<", ">net11.0<"))
    (target / "Program.cs").write_bytes((source / "Program.cs").read_bytes())
    for args in (
        ["restore", project, "--source", feed],
        ["run", "--project", project, "--no-restore"],
    ):
        subprocess.run(["dotnet", *args], cwd=root, env=env, check=True)
