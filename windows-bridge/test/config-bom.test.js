"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

/**
 * Windows PowerShell 5.1 的 Set-Content -Encoding UTF8 会写 BOM。
 * 旧版安装脚本会产生这种文件；桥必须能正常读取，否则 token 会被重置。
 */
test("accepts lanBridge.json with a UTF-8 BOM", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "aura-bom-"));
  const configPath = path.join(tmpDir, "lanBridge.json");
  const bridgePath = path.resolve(__dirname, "../lanBridge.js");
  const token = "bom-token-1234567890";

  fs.writeFileSync(
    configPath,
    "\uFEFF" +
      JSON.stringify(
        {
          enabled: true,
          port: 18923,
          discovery: false,
          discoveryPort: 18924,
          token,
          lanOnly: true,
          logToFile: false,
        },
        null,
        2
      ),
    "utf8"
  );

  const script = `
process.env.LAN_BRIDGE_TEST = "1";
process.env.LAN_BRIDGE_CONFIG = ${JSON.stringify(configPath)};
const bridge = require(${JSON.stringify(bridgePath)});
console.log(bridge._state.config.token);
`;

  const result = spawnSync(process.execPath, ["-e", script], {
    encoding: "utf8",
    timeout: 10000,
  });

  assert.equal(result.status, 0, result.stderr);
  const lines = result.stdout.trim().split(/\r?\n/);
  assert.equal(lines[lines.length - 1], token);
});
