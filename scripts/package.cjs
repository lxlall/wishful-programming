const path = require("path");
const fs = require("fs");
const { packager } = require("@electron/packager");
const pkg = require("../package.json");

async function main() {
  const project = path.resolve(__dirname, "..");
  const out = path.join(project, "dist");
  fs.mkdirSync(out, { recursive: true });
  const bridge = path.join(project, "build", "bridge", "krc_sync.exe");
  if (!fs.existsSync(bridge)) {
    throw new Error("缺少桥接程序 build/bridge/krc_sync.exe，请先运行 npm run build:bridge");
  }
  const apps = await packager({
    dir: project,
    out,
    name: "OrbitLyrics",
    executableName: "OrbitLyrics",
    platform: "win32",
    arch: "x64",
    overwrite: true,
    asar: true,
    prune: true,
    appVersion: pkg.version,
    buildVersion: pkg.version,
    icon: path.join(project, "assets", "icon.ico"),
    appCopyright: "Copyright © 2026 Orbit Lyrics",
    extraResource: [path.join(project, "build", "bridge")],
    ignore: [
      /^\/dist($|\/)/,
      /^\/build($|\/)/,
      /^\/scripts($|\/)/,
      /^\/bridge($|\/)/,
      /^\/node_modules($|\/)/,
      /^\/package-lock\.json$/,
      /^\/README\.md$/,
      /^\/app\/renderer\/krc_sync\.py$/,
      /^\/app\/renderer\/icon\.svg$/
    ],
    win32metadata: {
      CompanyName: "Orbit Lyrics",
      FileDescription: "环映歌词 - 桌面悬浮歌词",
      ProductName: "环映歌词",
      OriginalFilename: "OrbitLyrics.exe",
      InternalName: "OrbitLyrics"
    }
  });
  fs.copyFileSync(path.join(project, "README.md"), path.join(apps[0], "README.md"));
  console.log(apps[0]);
}

main().catch((e) => { console.error(e); process.exit(1); });
