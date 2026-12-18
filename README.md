# SSQ小窗

仿 Flyme 的角落小窗 KernelSU 模块，作者 **声声柒**。

## 下载

- **最新版下载**：[SSQ-Window-v1.15.zip](https://github.com/qiqi66013-spec/SSQ-Window/releases/download/v1.15/SSQ-Window-v1.15.zip)
- **源码包**：[SSQ-Window-v1.15-source.zip](https://github.com/qiqi66013-spec/SSQ-Window/releases/download/v1.15/SSQ-Window-v1.15-source.zip)
- 官网下载页：[qiqi66013-spec.github.io/ClickFloat](https://qiqi66013-spec.github.io/ClickFloat/)
- Telegram 频道：[t.me/SSQDL](https://t.me/SSQDL)

## 功能

- 左下 / 右下角圆形、圆角弧、胶囊、圆角矩形热区，可调宽高、颜色、图片、坐标；Y 最小 0dp 贴底；可完全隐藏但保留手势；热区响应时间 0.5~5 秒可调。
- 热区单击不拦截下方应用，长按无操作；**三击热区**可关闭 / 再次三击开启手势功能。
- 振动反馈、震动强度 1~255 可调；游戏前台时自动屏蔽热区。
- 斜滑呼出扇形预设，背景模糊，应用图标统一圆角并带振动/滑入动画；拖到图标松手用系统小窗打开，划出图标关闭。
- 扇形预设以一排**圆形图标**显示（图标带淡淡光效），从热区沿弧线过渡飞到扇形位置；点图标锁定/解锁，锁定后固定角落坐标不参与多窗错开；点「停」可在用扇形打开前强制停止该应用；点 × 删除；同一应用再次从热区打开会先强制停止再重新打开。
- 上滑呼出字母条，背景模糊；字母条默认贴屏幕最边上，选中字母的蓝条也贴边，边缘可上下滑动；宽高、位置、字号、字重、字体（默认/细体/中等/粗黑/窄体/衬线/等宽/手写）、背景颜色/图片/透明度、字母颜色（自动浅底黑字/深底白字）均可调。
- 滑到字母实时列出该字母下的全部应用；进入列表后上下滑动连续选择；松在「小窗」按钮上开系统小窗，松在应用其他位置全屏打开；滑出字母条关闭；该字母只有一个应用时直接打开。
- 小窗自动使用本机系统小窗（ColorOS/小米/vivo/魅族等优先厂商圆角小窗，其他设备回退 AOSP freeform 5）；启动更稳，强制应用配置位置，已开小窗只聚焦不移动。
- 设置入口：应用图标、模块「动作」按钮、通知、WebUI。设置页采用纯黑背景的简洁设置列表风格（彩色圆形图标 + 圆角分组 + 抽屉式展开），首页含热区与手势 / 扇形预设 / 字母条 / 小窗与维护 / 加入频道 / 软件更新，并有三击开关、开机自启、游戏屏蔽开关；控件介绍和提示已隐藏，间距收紧；页面背景支持多色和自定义图片。
- 设置页底部提供「加入频道」「软件更新」。
- v1.12 起应用内设置页自带回退：即使模块脚本暂时缺失（例如只安装 APK，或模块更新后未重启），仍可使用「保存并应用」「安装/修复组件」。

## 安装

1. 在 KernelSU 管理器安装模块并重启。
2. 首次使用允许「SSQ小窗」的 root 请求。
3. 打开 KernelSU → 模块 → SSQ小窗 → WebUI，或直接点桌面「SSQ小窗」图标进入设置。
4. 修改后点「保存并应用」。

## 源码结构

- `app/QingFeng.apk`：构建好的 Android 组件
- `app-src/`：Android 源码与构建脚本
- `webroot/`、`webui.sh`：模块 WebUI 与桥接脚本
- `customize.sh`、`service.sh`、`action.sh`、`uninstall.sh`：KernelSU 模块脚本
- `default-config.json`：默认配置

## 许可

GPL-3.0-only，详见 [LICENSE](LICENSE)。

作者：声声柒 · 频道：[t.me/SSQDL](https://t.me/SSQDL) · 官网：https://qiqi66013-spec.github.io/ClickFloat/
