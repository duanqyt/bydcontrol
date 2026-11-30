# AStudio 逆向分析存档（2026-11-28 晚）

当晚两个 agent 的逆向分析成果，作为协议实现与 UI 对齐的补充依据入库。

## 内容

**逆向分析（协议/资产层面）**
| 文件 | 内容 |
|---|---|
| `report_outline_final.txt` | 分析总报告提纲 |
| `changelog_raw.txt` / `changelog_key_versions.txt` / `changelog_outline*.txt` | 版本变更日志（官方 App 版本演进） |
| `key_blocks.txt` | 密钥块结构分析 |
| `urls.txt` | 发现的官方服务端点（公开地址，无凭据） |
| `webbridge_methods.txt` / `js_cmd_calls.txt` | WebBridge 方法面与 JS 指令调用点 |
| `dom_ids.txt` / `dom_top.txt` | 官方 App WebView DOM 结构 |
| `manifest_tree.txt` | 官方 APK manifest 组件树 |
| `apk_inventory.py` / `dex_header.py` / `flutter_assets_stat.py` / `manifest_dump.py` | 分析脚本（可复跑） |

**页面测试（UI 对齐层面）**
- `shots_small/`：官方 App 各页面截图缩略图（首页/蓝牙近远场/行程/账户/设置等），作为 UI 对齐的视觉参照。

## 说明

- **未入库的中间产物**：APK 样本、apktool 解包树、jadx 反编译树、原始截图等体积巨大的中间文件保留在原工作目录，不进仓库。
- **敏感数据处理**：已扫描，无真实 VIN/MAC/内网 IP/账号密码/token；仅有的 2 处为公开官方服务地址。
- 与 `docs/reverse/`（ble-reverse 系列协议专项文档）互补：本目录偏资产/版本/DOM 面，那份偏协议帧与密码学。
