const fs = require("node:fs"),
  vm = require("node:vm"),
  assert = require("node:assert/strict");
const html = fs.readFileSync("site/index.html", "utf8");
const nodes = Object.fromEntries(
  [...html.matchAll(/ id="([^"]+)"/g)].map((m) => [m[1], {}]),
);
nodes.reg.value = "stable";
nodes.mode.value = "EMPIRICAL";
const ctx = { document: { getElementById: (id) => nodes[id] } };
vm.runInNewContext(html.split("<script>")[1].split("</script>")[0], ctx);
const lines = fs
  .readFileSync("research/summary.csv", "utf8")
  .trim()
  .split(/\r?\n/);
const keys = lines.shift().split(",");
assert.equal(lines.length, 15);
for (const line of lines) {
  const r = Object.fromEntries(line.split(",").map((v, i) => [keys[i], v]));
  nodes.reg.value = r.regime;
  nodes.mode.value = r.mode;
  nodes.reg.onchange();
  for (const name of ["fast", "stale", "sync", "total"]) {
    assert.equal(
      nodes[name].textContent,
      Number(r[name]).toFixed(2) + (name === "stale" ? "%" : ""),
    );
  }
  assert.equal(nodes.bar.value, +r.fast);
  assert(nodes.note.textContent.startsWith(r.seeds_above_2pct + " of 30"));
}
console.log("PASS 15 site scenarios against CSV in a simulated DOM");

assert.deepEqual(
  [...html.matchAll(/<summary>([^<]+)<\/summary>/g)].map((m) => m[1]),
  ["Kotlin", "Java", "Python", "Go", "TypeScript", "C#"],
);
