# 许愿式编程 · 环映歌词 OrbitLyrics

Windows 10/11 x64 的透明桌面歌词程序。它会显示一张圆形专辑海报：歌名和作者在上半部，15 根由真实系统播放频谱驱动的渐变音律柱位于半透明毛玻璃托盘上，歌词沿圆环逐字点亮，最外圈是带圆头的渐变播放进度条。鼠标移到海报上会出现上一首、播放/暂停、下一首三个透明按钮。

完整效果：圆形海报随歌曲切换、歌词逐字跳动、音律柱实时跟随电脑默认输出设备的 WASAPI 回环音频频谱、进度弧平滑前进。暂停或静音后真实频谱归零，不会用模拟动画假装还在跳动。

> **本机桌面实际运行的是 FullWidget 小组件版。** 右下角 `local.lyric-orbit`（260×260）由 FullWidget 的 WebView2 渲染，不是 Electron 便携版进程。它的完整源码和实测频谱守护进程在 [`fullwidget/local.lyric-orbit`](fullwidget/local.lyric-orbit/)：`spectrum_daemon.py` 通过 WASAPI 默认输出回环采集 PCM、FFT 计算15段频带并原子写入实时帧，`main.js` 读取后逐柱设置 `clip-path`，下半圆使用带圆形裁切的冷调毛玻璃。安装位置为用户包数据目录的 `FullWidget\widgets\local.lyric-orbit`；修改后需重启 FullWidget 才会重新加载页面。

> **第一次使用请看下面的「安装步骤」。** 本程序是绿色便携版，不弹安装向导：把整个文件夹解压到固定位置，再双击里面的 `OrbitLyrics.exe` 就安装完成了。

---

## 一、下载

打开 GitHub 的 **Releases（发行版）** 页面：

**https://github.com/lxlall/wishful-programming/releases/latest**

在最新版本的 **Assets** 下点击下载：

**`OrbitLyrics-4.4.3-win32-x64.zip`**（约 188 MB）

不要点 `Source code (zip)`，那个只有源码，不是可直接运行的程序。

也可以直接访问下载地址：

`https://github.com/lxlall/wishful-programming/releases/download/v4.4.3/OrbitLyrics-4.4.3-win32-x64.zip`

### 电脑要求

- Windows 10 或 Windows 11，**64 位（x64）**。
- 电脑已安装 **酷狗音乐桌面版**，并已登录、能正常播放歌曲。
- 不需要安装 Python、Node.js、VS Code 或 FullWidget；这些只有改代码时才需要。
- 以下播放器不支持实时歌词同步：网页版酷狗、手机酷狗、QQ 音乐、网易云音乐、汽水音乐。

---

## 二、安装步骤（不用命令行）

下载好后是一个 ZIP 压缩包，按下面步骤操作即可。

### 第 1 步：先建一个固定的安装位置

在 `D:` 盘新建一个文件夹 `D:\Apps`（如果已经有 Apps 文件夹就直接用它）。最终程序会放在：

```text
D:\Apps\OrbitLyrics-win32-x64
```

如果电脑没有 D 盘，用 `C:\Users\你的用户名\Apps` 或桌面作为安装位置也可以。**不要放在「下载」或临时目录里**，因为清理临时文件时可能被删掉，快捷方式也会失效。

### 第 2 步：把 ZIP 解压到这个文件夹

**Windows 11：**

1. 在「文件资源管理器」找到下载好的 `OrbitLyrics-4.4.3-win32-x64.zip`。
2. 鼠标右键点击它，选择 **「全部解压缩…」**。
3. 点「浏览」选择 `D:\Apps`（Windows 会自动在其中生成 `OrbitLyrics-win32-x64` 文件夹）。
4. 勾选「完成时显示提取的文件」，点 **「提取」**。
5. 等待进度条结束。文件有三百多 MB，电脑风扇转一会儿是正常的，等它完成。

**Windows 10：**

1. 右键 ZIP → **「解压到…」** 或「全部解压缩」。
2. 选择 `D:\Apps` → 确定。
3. 等待完成。

如果你电脑装了 7-Zip、Bandizip 或 WinRAR，也可以右键 ZIP →「解压缩到当前文件夹」/「解压到 OrbitLyrics」。

> **最容易出错的地方：** 不要直接双击 ZIP 里面的 `OrbitLyrics.exe`。那只解出一个 EXE，缺少旁边几百 MB 的 DLL 和 resources，打开会报错。必须先完整解压。

### 第 3 步：确认目录里有这些内容

解压后打开 `D:\Apps\OrbitLyrics-win32-x64`，应该能看到类似下面的结构：

```text
D:\Apps\OrbitLyrics-win32-x64\
├─ OrbitLyrics.exe          ← 双击这个启动
├─ README.md                ← 使用说明
├─ resources\               ← 程序资源，不能删
│  ├─ app.asar
│  └─ bridge\krc_sync.exe   ← 酷狗同步组件，不能删
├─ chrome_100_percent.pak
├─ icudtl.dat
├─ ffmpeg.dll
├─ vk_swiftshader.dll
├─ vulkan-1.dll
├─ locales\
└─ 其他 .dll / .pak / .bin 文件
```

压缩包里本身已经带了一层 `OrbitLyrics-win32-x64` 总文件夹；如果你的解压工具又多套了一层同名文件夹也没关系，只要找到真正包含 `OrbitLyrics.exe`、DLL 和 `resources` 的那一层即可。关键是 **`OrbitLyrics.exe` 和它旁边的 DLL、`resources` 文件夹必须待在一起**，不要单独把 EXE 拖到桌面。想从桌面启动请用下面的快捷方式。

### 第 4 步：创建桌面快捷方式（推荐）

1. 在 `D:\Apps\OrbitLyrics-win32-x64` 中找到 `OrbitLyrics.exe`。
2. 右键 → **「显示更多选项」**（Windows 11）→ **「发送到」→「桌面快捷方式」**。
3. 桌面上会出现 `OrbitLyrics.exe - 快捷方式`，以后双击它启动即可。

不要直接把 `OrbitLyrics.exe` 本体复制到桌面——本体必须和 `resources`、DLL 放在同一个文件夹。

### 第 5 步：启动酷狗，再启动环映歌词

1. 双击打开 **酷狗音乐桌面版**。
2. 登录并**播放一首有歌词的歌**，确认酷狗自己的窗口里能看到歌词。
3. 双击桌面的 **OrbitLyrics** 快捷方式（或 `D:\Apps\OrbitLyrics-win32-x64\OrbitLyrics.exe`）。
4. 等 2～3 秒，屏幕右侧中部会出现一张圆形歌词海报，右下角任务栏托盘出现一个彩色圆形音符图标。
5. 如果托盘没有直接显示图标，点任务栏右下角的 **`^`**（显示隐藏的图标），应该能看到彩色圆环音符。

程序不需要管理员权限，也不需要再点任何「安装」按钮。

### 第 6 步：确认已正常同步

- 酷狗开始播放/切歌后，圆形海报顶部应更新为当前歌名和歌手。
- 歌词围绕圆环外侧逐字点亮，唱到的字变亮并轻轻上跳。
- 海报下半部 15 根彩色音律柱由电脑正在输出的实际声音驱动：低频鼓点、人声和镲片高频会落在不同柱子上。可以同时播放其他网页声音验证，它们也会被 WASAPI 系统回环采集。
- 最外圈渐变进度弧顺时针增长；它的两端是圆头。
- 在酷狗点暂停，歌词和进度弧应停住，音律柱随实际输出衰减到零；继续播放后从原位置接着走并恢复实时频谱。

---

## 三、日常怎么用

### 移动位置

鼠标左键按住圆形海报或标题任意空白处拖动，松手即放下。位置会自动记住，下次启动还在那里。

### 播放控制

把鼠标移到海报上，会浮现三个透明大按钮：

| 位置 | 图标 | 作用 |
|---|---|---|
| 左侧 | ⏮ | 上一首 |
| 中间 | ▶ / ⏸ | 播放 / 暂停 |
| 右侧 | ⏭ | 下一首 |

鼠标移开按钮自动消失，不会挡住封面。

### 调整大小、置顶、隐藏

任务栏右下角找到彩色圆形音符托盘图标：

- **左键单击**托盘图标：隐藏歌词 / 再次单击显示歌词。
- **右键单击**托盘图标：打开菜单。

托盘菜单说明：

| 菜单项 | 作用 |
|---|---|
| 显示歌词 / 隐藏歌词 | 临时隐藏窗口，程序继续在托盘运行 |
| 窗口大小 → 200～680 px | 整张海报、歌词、音律柱、进度条一起等比缩放 |
| 始终显示在最前 | 勾选后不会被浏览器、酷狗窗口盖住；取消即放到普通窗口下层 |
| 鼠标穿透 | 勾选后鼠标点击会穿过歌词直接点到后面的窗口，适合完全不操作只看歌词 |
| 移回屏幕右侧 | 窗口被拖到看不见的地方时，一键找回 |
| 打开数据目录 | 打开保存设置的 `%APPDATA%\orbit-lyrics` |
| 查看运行日志 | 排查不同步问题时使用 |
| 退出环映歌词 | 真正结束程序 |

> 如果误开了「鼠标穿透」，海报会点不到。此时托盘图标仍然可用：右键托盘 → 取消勾选「鼠标穿透」。

### 关闭程序

右上角没有关闭按钮。请右键任务栏托盘图标 → **「退出环映歌词」**。只点隐藏不会退出，酷狗切歌时它仍会在后台读取，占用很少 CPU。

---

## 四、Windows 弹出安全提示怎么办

当前 4.4.3 构建是**未做商业代码签名的个人开源构建**，Windows 可能弹提示。先分清是哪一种：

### 情况 A：蓝色「Windows 已保护你的电脑」（SmartScreen）

窗口里有「更多信息」：

1. 点 **「更多信息」**。
2. 下方出现「仍要运行」→ 点 **「仍要运行」**。

这是下载的新发布者文件常见的信誉提示，不是 Smart App Control 的硬拦截。只要文件来自上面的官方 GitHub Releases 链接，可以这样继续。

### 情况 B：「Smart App Control 阻止了此应用」

提示类似：

> 此应用已被阻止，因为无法验证其发布者 / Smart App Control 阻止了可能不安全的文件

这时**没有「仍要运行」按钮**。原因是电脑开启了 Windows 11 的 **Smart App Control**，它只允许有受信任数字签名的程序；未签名的 `OrbitLyrics.exe` 和同步组件无法启动。

可选处理方式，按推荐程度：

1. **换一台未开启 Smart App Control 的 Windows 10/11 电脑使用**（普通个人电脑大多没有开启）。
2. 如果这是你自己的电脑并了解风险：Windows 安全中心 →「应用和浏览器控制」→「Smart App Control 设置」→ 关闭。注意：**SAC 关闭后通常无法直接重新打开，只能重置或重装 Windows 才可能恢复**，请自行决定是否为了一个歌词软件关闭它。
3. 让分发者使用受信任的代码签名证书给程序签名后重新发布。自签名证书对别人的电脑无效。

### 情况 C：显示「无法成功完成操作，因为文件包含病毒或潜在垃圾软件」

可能是 Windows Defender 把 PyInstaller 打包的同步组件 `resources\bridge\krc_sync.exe` 或整个便携包误判。可在 Releases 页面核对 ZIP 的 SHA-256；若确认一致，可在 Windows 安全中心 →「病毒和威胁防护」→「保护历史记录」中查看并还原被隔离的项目，或者把解压目录加入排除项。公开分发更推荐做代码签名。

### 情况 A 都看不到，双击完全没反应

1. 确认已经**完整解压**，不是直接在 ZIP 预览里双击。
2. 右键 `OrbitLyrics.exe` →「属性」→ 看下方有没有 **「解除锁定」**；有就勾选并点确定后再试。
3. 打开任务管理器，看是否有 `OrbitLyrics` 进程。如果进程在但看不到窗口：点托盘图标，或从托盘菜单选「移回屏幕右侧」。

---

## 五、常见问题排查

### 能打开圆盘，但一直显示「前奏」或没有歌词

1. 必须用**酷狗音乐桌面版**本身播放，不是网页版，也不是手机投屏。
2. 先在酷狗里播放这首歌，并打开酷狗自己的歌词界面滚动一次，确保本地已经缓存该歌曲的 `.krc` 歌词。
3. 如果酷狗刚更新过或刚启动，退出环映歌词（托盘 → 退出），重新打开一次。
4. 纯音乐或酷狗没有提供歌词的歌曲，程序无法凭空显示歌词。

### 标题/歌词不切换、还是上一首

先确认酷狗主窗口的标题已经变成新歌；如果酷狗正确而圆盘还是旧内容，托盘 →「退出环映歌词」再双击快捷方式启动。仍然异常时，托盘 →「查看运行日志」，把最后几十行反馈给开发者。

### 托盘找不到图标

点任务栏右下角的 `^` 展开隐藏的图标。Windows 也可能把新托盘图标放到溢出区，可以把彩色音符图标拖到任务栏上固定显示。

### 窗口太大 / 太小 / 被拖到屏幕外

右键托盘图标 →「窗口大小」选择 200～680 px；→「移回屏幕右侧」恢复位置。

### 歌词比声音稍早或稍晚

程序已经直接读取酷狗播放内存，并使用酷狗 KRC 的逐字时间，内置了 150ms 的输出延迟补偿。如果个人音响延迟仍让你觉得偏早/偏晚：

1. 托盘 →「退出环映歌词」。
2. 托盘 →「打开数据目录」，用记事本打开 `settings.json`。
3. 修改 `"lyricOffset"`：正数让歌词更早，负数更晚，单位毫秒，例如 `-80` 表示延后 80ms，`60` 表示提前 60ms。
4. 保存后重新启动。

### 怎么卸载

绿色便携版没有卸载程序，也不写入系统服务：

1. 托盘 →「退出环映歌词」。
2. 删除桌面快捷方式。
3. 删除整个 `D:\Apps\OrbitLyrics-win32-x64` 文件夹。
4. 想连同设置一起清除，再删除 `%APPDATA%\orbit-lyrics` 文件夹（可在地址栏输入这个路径打开）。

### 怎么更新

1. 托盘 →「退出环映歌词」。
2. 从 GitHub Releases 下载新版 ZIP，解压后覆盖旧文件夹（或解压到新文件夹并更新快捷方式）。
3. 设置和窗口位置在 `%APPDATA%\orbit-lyrics`，不会因覆盖升级丢失。

---

## 六、工作原理与隐私

程序只在你的电脑本机工作，没有联网上传歌词、歌曲、账号或遥测：

- `resources\bridge\krc_sync.exe` 调用 Windows `ReadProcessMemory` 只读访问本机酷狗播放进程中的播放位置（毫秒）。
- 直接读取酷狗本地歌词缓存 `D:\KuGou\Lyric\*.krc`（按你的实际安装路径）并解密 KRC 时间轴，其中包含每个字或英文词的真实起唱时间。
- Electron 只负责透明窗口、Canvas 绘制、托盘和界面。
- 设置与日志位于 `%APPDATA%\orbit-lyrics`，卸载可删。

仅支持 **Windows 10/11 x64 + 酷狗音乐桌面版**。其他播放器没有做内存读取适配。

---

## 七、给开发者：VS Code 与从源码构建

仓库已配置 VS Code 工作区，用 VS Code 打开 `OrbitLyrics.code-workspace`。

- `.vscode/tasks.json`：验证桥接状态、构建 `krc_sync.exe`、打包便携版。
- `.vscode/launch.json`：启动 Electron 开发版、调试 Python 桥接。
- `.vscode/extensions.json`：推荐 Python、PowerShell、GitHub Pull Requests、GitHub Actions 扩展。

本机开发环境：Windows x64、Node.js 20+、Python 3.10+，先安装依赖：

```powershell
cd C:\Users\25574\Desktop\OrbitLyrics
npm install
python -m pip install pyinstaller psutil numpy
```

构建同步桥接器：

```powershell
npm run build:bridge
# 等价于在 VS Code 运行「桥接程序：构建 EXE」任务
```

开发模式直接启动（用本机 Python，不依赖已编译 EXE）：

```powershell
$env:ORBITLYRICS_USE_PYTHON='1'
.\node_modules\electron\dist\electron.exe .
```

打包便携版：

```powershell
npm run package
# 输出 dist\OrbitLyrics-win32-x64\
```

### 源码结构

| 路径 | 作用 |
|---|---|
| `app\main.js` | Electron 主进程、窗口、托盘、IPC、酷狗状态轮询、频谱子进程 |
| `app\preload.js` | 安全桥接渲染页面与主进程（含 `spectrum` 实时频带到渲染层） |
| `bridge\audio_spectrum.py` | Windows WASAPI 默认输出回环采集、Hann 窗、FFT 与 15 段对数频带计算；无音频时输出零 |
| `app\renderer\main.js` | 歌词布局、逐字动画、用实测频带设置每根音律柱的 clip-path、Canvas 圆头进度弧 |
| `app\renderer\style.css` / `standalone.css` | 全部视觉样式 |
| `app\renderer\index.html` | 透明窗口页面结构 |
| `bridge\krc_sync.py` | 底层命令：`position` / `lyrics` / `state` / `control`，读取内存、解密 KRC、发送媒体键 |
| `scripts\package.cjs` | 使用 Electron Packager 生成独立目录并嵌入桥接 EXE |
| `assets\` | 图标 |

### 发布与代码签名

公开分发前应为 `OrbitLyrics.exe`、`resources\bridge\krc_sync.exe` 及随包未签名的 DLL 添加公共信任的 Authenticode 签名并在签名后打包。Windows Smart App Control 对未签名程序是硬拦截；自签名证书只适用于能统一部署根证书的内部电脑。GitHub Releases 上的未签名构建适用于关闭了 SAC 的普通 Windows 电脑。

## License

[MIT](LICENSE)
