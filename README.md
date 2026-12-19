# gxzn-bed-ble

GuoXing（GXZN）双驱动智能床架的本地蓝牙遥控器、[GATT 协议说明](PROTOCOL.md)和离线分析工具。项目源于对一款 2A 床架的本地通信观察，目标是在手机和床架之间直接操作，不依赖账号、云服务或互联网。项目独立开发，与厂商无隶属关系。

> [!WARNING]
> **防夹风险。** 操作前检查床下、连杆和床体周围，确保无人、宠物或障碍物。只在现场控制自己的设备，随时可使用原厂安全控制手段。松手只会停止连发，床体仍可能移动。**一键躺平会驱动电机，不能用来急停。** 请勿无人值守、自动重试或重放动作指令。

## Android 遥控器

<img src="docs/remote_app_ui.png" width="320" alt="未连接时的遥控器首屏，含设备选择、头腿位置、方向键和预设模式">

- 首次点「连接」打开设备列表。广播含 FFF1 的设备优先，其余有名称或信号较强的设备也会列出。组内按 RSSI 从高到低排列，请核对名称和 MAC。
- 实测床架广播中没有 FFF1。点选后 App 通过 GATT 发现服务，校验 FFF1 下的 FFF2 通知与 FFF3 有应答写入能力。校验失败立即断开。相同 UUID 也可能出现在其他设备上，请勿试连陌生设备。
- 完成订阅和首次查询写入后，App 在本机记住设备名称和地址。下次点「连接」会扫描该地址并再次验证。点击或长按左上角设备名可换设备。切至后台会断开连接。
- 提供头腿调节、躺平、预设、灯光、语音与音频控制。位置显示原始读数。方向键按住最多连发 15 秒，写入严格串行。详见[操作与故障排查](app/README.md)。

## 协议速览

| 通信 | 格式 |
| --- | --- |
| 服务 | `FFF1`，连接后发现 |
| 写入 | `FFF3`，ATT Write Request，查询示例 `BLE,Q` |
| 通知 | `FFF2`，`A1` 为 20 字节状态，`A8` 为 5 字节双轴位置 |
| 时序 | 停扫后等 300 ms 再连接，顺序订阅，等待 1500 ms 后首次查询 |

[协议文档](PROTOCOL.md)列出了帧结构、位定义、实测范围和暂定命令。其他型号、固件和系统版本的兼容性仍需验证。GATT 写入成功只能确认传输，无法确认机械状态。

## 构建与安装

在 Windows PowerShell 中使用 JDK 17 和 Android SDK。准备 Platform 35、Build-Tools 35.0.0 和 Platform-Tools，将 `JAVA_HOME`、`ANDROID_HOME` 指向安装目录，并将 `adb` 加入 PATH。无需 Gradle。

在项目根目录运行以下命令。第一条仅运行 JVM 测试，第二条会再次测试并构建、签名、校验调试版 APK。

```powershell
.\app\build.ps1 -TestOnly
.\app\build.ps1
adb install -r .\app\build\bedframe-remote.apk
adb shell am start -n local.bedframe.remote/.MainActivity
```

最低 Android 10（API 29），开发验证环境为一加 6 / Android 10。启用蓝牙和系统定位，按提示授予前台精确定位权限以扫描 BLE。启动不会自动连接。保留本地 `app/build/debug.keystore` 以便覆盖安装，切勿上传签名文件。

## 诊断与离线分析

- `probe/` 是可选的 Android Instrumentation 探针。它只扫描指定地址、连接并检查 GATT 属性，不订阅、不写入特征。使用 `.\probe\build.ps1` 构建，独立安装后可用 `adb shell am instrument -w -e address 00:11:22:33:44:55 local.bedframe.probe/.Probe` 运行。请将示例地址改为自己的设备地址，并确保探针有扫描所需的定位权限。
- `parse_hci.py` 使用 Python 3.10+ 标准库读取自备的 H4 btsnoop 文件或 Android bugreport ZIP。先用合成样本运行测试，再按需要分析自己的文件。

```powershell
python -B -m unittest -v test_parse_hci
python -B parse_hci.py captures/sample.log --name 0000XXXX
python -B parse_hci.py captures/sample.log --address 00:11:22:33:44:55 --output captures/result.json
python -B parse_hci.py captures/sample.log --address 00:11:22:33:44:55 --output captures/result.json --verify
```

名称与地址二选一。省略两者时，仅尝试识别缺少建连事件的匿名会话。没有服务发现记录时，解析器使用参考句柄并在 `inferredHandles` 标出，无法据此确认设备身份。目前不重组分片 ACL。默认仅打印统计，指定 `--output` 时拒绝覆盖已有文件。

**隐私**　App 不申请互联网权限。原始日志、诊断包及解析 JSON 可能包含地址、完整通信内容和凭据。请仅在本地处理，不要将它们附在公开问题或提交中。

## 许可与免责声明

本项目按 [MIT 许可证](LICENSE) 分发，按现状提供，不提供安全性或适用性保证。协议根据有限样本整理，无法替代原厂说明书、防夹装置或急停设施。使用者应自行核实型号、设备授权与操作环境，并承担使用风险。
