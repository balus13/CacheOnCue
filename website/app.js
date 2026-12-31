const $ = (id) => document.getElementById(id);
const base = "https://github.com/balus13/CacheOnCue/blob/main/docs/";
const mv =
  "https://central.sonatype.com/artifact/io.github.balus13.cacheoncue/cacheoncue-";
const sdks = [
  [
    "Kotlin",
    "kotlin",
    "build.gradle.kts",
    "JDK 17 or 21",
    "quickstart.md#kotlin-and-java",
    "Maven Central",
    mv + "core/3.0.1",
    `repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.balus13.cacheoncue:cacheoncue-core:3.0.1")
}`,
  ],
  [
    "Java",
    "java",
    "pom.xml · dependencies",
    "JDK 17 or 21",
    "quickstart.md#kotlin-and-java",
    "Maven Central",
    mv + "java/3.0.1",
    `<dependency>
  <groupId>io.github.balus13.cacheoncue</groupId>
  <artifactId>cacheoncue-java</artifactId>
  <version>3.0.1</version>
</dependency>`,
  ],
  [
    "Python",
    "python",
    "Terminal · macOS / Linux",
    "Python 3.11+",
    "python.md",
    "PyPI",
    "https://pypi.org/project/cacheoncue/3.0.1/",
    `python3 -m venv .venv
. .venv/bin/activate
python -m pip install cacheoncue==3.0.1`,
  ],
  [
    "TypeScript",
    "typescript",
    "Terminal",
    "Node.js 22+",
    "typescript.md",
    "npm",
    "https://www.npmjs.com/package/cacheoncue",
    "npm install --save-exact cacheoncue@3.0.1",
  ],
  [
    "C#",
    "csharp",
    "Terminal · .NET project",
    ".NET 10 or 11",
    "dotnet.md",
    "NuGet",
    "https://www.nuget.org/packages/CacheOnCue/3.0.1",
    "dotnet add package CacheOnCue --version 3.0.1",
  ],
  [
    "Go",
    "go",
    "Terminal · Go module",
    "Go 1.22+",
    "go.md",
    "Go packages",
    "https://pkg.go.dev/github.com/balus13/CacheOnCue/go/v2@v2.29.0",
    "go get github.com/balus13/CacheOnCue/go/v2@v2.29.0\ngo mod verify",
  ],
];
let reset;
function pick(i) {
  const [name, id, file, needs, doc, registry, url, cmd] = sdks[i];
  $("code").textContent = cmd;
  $("file").textContent = file;
  $("needs").textContent = needs;
  $("guide").href = base + doc;
  $("guide").textContent = name + " guide";
  $("registry").href = url;
  $("registry").textContent = registry;
  [...$("tabs").children].forEach((b, n) =>
    b.setAttribute("aria-pressed", n === i),
  );
  clearTimeout(reset);
  $("copy").lastChild.textContent = "Copy";
}
sdks.forEach(([name, id], i) => {
  for (const group of ["icons", "tabs"]) {
    const el = document.createElement(group === "icons" ? "a" : "button");
    if (group === "icons") el.href = "#install";
    const icon = document.createElement("img");
    icon.src = id + ".svg";
    icon.alt = name + " logo";
    icon.setAttribute("aria-hidden", "true");
    el.append(icon, name);
    el.onclick = () => pick(i);
    $(group).append(el);
  }
});
pick(2);
$("copy").onclick = async () => {
  const label = $("copy").lastChild;
  try {
    await navigator.clipboard.writeText($("code").textContent);
    label.textContent = "Copied";
  } catch {
    const r = document.createRange();
    r.selectNodeContents($("code"));
    const s = window.getSelection();
    s.removeAllRanges();
    s.addRange(r);
    label.textContent = "Selected";
  }
  clearTimeout(reset);
  reset = setTimeout(() => (label.textContent = "Copy"), 2400);
};
const scenarios = document.querySelectorAll("[data-scenario]");
let timer;
function initial() {
  clearTimeout(timer);
  $("amount").textContent = "$64.00";
  $("status").textContent = "Saved snapshot";
  $("time").textContent = "Last checked yesterday at 9:00 AM";
  $("note").textContent = "Payment waits for a confirmed balance.";
  $("run").disabled = false;
  $("run").textContent = "Simulate app open";
}
scenarios.forEach(
  (btn) =>
    (btn.onclick = () => {
      initial();
      scenarios.forEach((b) => b.setAttribute("aria-pressed", b === btn));
    }),
);
$("run").onclick = () => {
  initial();
  const mode = document.querySelector("[data-scenario][aria-pressed=true]")
    .dataset.scenario;
  $("run").disabled = true;
  $("run").textContent = "Checking billing source…";
  $("note").textContent = "Showing the saved bill while verification runs.";
  timer = setTimeout(() => {
    const down = mode === "down";
    $("amount").textContent = mode === "changed" ? "$72.50" : "$64.00";
    $("status").textContent = down
      ? "Unverified snapshot"
      : "Confirmed balance";
    if (!down) $("time").textContent = "Checked just now";
    $("note").textContent = down
      ? "Source unavailable. Payment stays blocked."
      : (mode === "changed" ? "Bill updated." : "Bill unchanged.") +
        " Payment can proceed.";
    $("run").disabled = false;
    $("run").textContent = "Replay app open";
  }, 1600);
};
function menu(open) {
  $("menu").setAttribute("aria-expanded", open);
  $("nav").classList.toggle("open", open);
}
$("menu").onclick = () => menu(!$("nav").classList.contains("open"));
$("nav").onclick = () => menu(false);
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") menu(false);
});
