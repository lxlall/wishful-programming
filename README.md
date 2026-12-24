# 环映歌词 OrbitLyrics

Windows 10/11 x64 透明桌面歌词程序：圆形专辑海报、环绕跳动的歌词、15 根独立渐变的音律柱、海报边缘渐变播放进度，以及悬停即用的上一首 / 播放暂停 / 下一首透明控制区。

## 直接运行

1. 解压 `OrbitLyrics-4.4.0-win32-x64.zip`。
2. 保持整个 `OrbitLyrics-win32-x64` 文件夹完整，双击 **`OrbitLyrics.exe`**。
3. 电脑上需要安装并登录 **酷狗音乐桌面版**，播放歌曲即可。

透明悬浮窗是独立程序，不需要安装 FullWidget。首次启动程序可能出现在屏幕右侧中部，托盘区域有彩色圆形音符图标。

## 操作

- **移动**：按住圆形海报拖动。
- **播控**：鼠标移到海报上，会出现铺满整张海报的透明控制区：左侧上一首、中间播放/暂停、右侧下一首。
- **隐藏控件**：鼠标移开即自动消失，不遮挡封面。
- **右键或左键点击托盘图标**：显示/隐藏歌词、窗口大小预设、始终置顶、鼠标穿透、移回屏幕右侧、打开数据/日志目录、退出。
- **调整大小**：托盘 →「窗口大小」选择 200–680px；也可直接拖拽无边框窗口的边缘。海报、歌词、标题、音律柱和进度条一起等比缩放。

## 歌词同步

程序只在本机工作，不上传任何内容：

- 直接读取酷狗播放进程里的实时毫秒位置，暂停会冻结、继续从原位接上。
- 读取酷狗本地缓存的 KRC 原生歌词时间轴，包含每个字/英文词的精确起唱时间。
- 自动过滤词曲作者、制作名单、版权声明等非歌词行。
- 长前奏、间奏、尾奏显示跳动的提示，不会挂着上一句。
- 内置 150ms 音频输出延迟补偿；仍想微调可在 `%APPDATA%\orbit-lyrics\settings.json` 修改 `lyricOffset`（正数更早、负数更晚，单位毫秒）。

仅对酷狗音乐桌面版提供实时歌词与播控；其他播放器不会读取其内存。

## 配置文件

数据目录：`%APPDATA%\orbit-lyrics`（也可从托盘「打开数据目录」进入）。

- `settings.json`：窗口位置/大小、置顶、穿透、高亮色、音律柱渐变色等。
- `orbit.log`：启动与同步日志。

首次运行后可直接编辑 `settings.json` 中颜色等参数，再重启程序：

```json
{
  "accentColor": "#7de2c4",
  "barColorBottom": "#ffb86b",
  "barColorMiddle": "#ff5f9e",
  "barColorTop": "#9d7bff"
}
```

## 从源码构建

环境：Windows x64、Node.js 20+、Python 3.10（安装 `pyinstaller psutil numpy`）。

```powershell
cd OrbitLyrics
npm install
npm run build:bridge
npm run package
```

打包结果位于 `dist/OrbitLyrics-win32-x64/`。`build/bridge/krc_sync.exe` 是随程序分发的本地同步桥接器，负责只读访问酷狗本机进程位置与 KRC 缓存。

## 分发说明

当前为内部分发的未签名构建。若用于公开下载，建议使用受信任的代码签名证书为 `OrbitLyrics.exe` 和桥接程序签名，以避免 Windows SmartScreen / Smart App Control 对未知发布者的拦截。部分企业的受控电脑可能禁止运行未签名程序。
