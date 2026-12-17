# 随望 SuiWang · 戴耳机控制 DJI Osmo Pocket 3 云台

[English](README.md) · [真机联调指南](docs/hardware.zh-CN.md) · [参与贡献](CONTRIBUTING.md) · [MIT 许可证](LICENSE)

转头控制镜头左右，抬头和低头控制俯仰。随望从 OPPO Enco X3 获取头部运动数据，安卓手机负责校准、计算目标角度和连接相机。只需戴耳机，不使用手机陀螺仪、前摄或其他穿戴设备。

**当前进度**　独立读取程序曾在小米 15 Pro 上收到约 59 Hz 的 X3 实时头姿。随望 0.7.0 已用模拟头姿和虚拟云台验证流程。**实体 X3 和 Pocket 3 的整套联动仍待验证。**

<p align="center">
  <img src="docs/images/home.png" width="29%" alt="随望首页，耳机和相机均未连接">
  <img src="docs/images/calibration.png" width="29%" alt="七步方向校准，提示向右转头">
  <img src="docs/images/tracking.png" width="29%" alt="模拟跟随，绿点表示镜头目标，金环表示云台反馈">
</p>

*画面来自 Android 模拟器，角度和相机反馈均为模拟数据。*

## 已验证和待验证的部分

| 环节 | 已有结果 | 还需要验证 |
| --- | --- | --- |
| 耳机 → 手机 | 双耳佩戴、LHDC v5、持续播放时，独立程序收到随动作变化且时间戳持续更新的数据。 | 当前应用能否在不同固件上稳定复现。 |
| 头姿 → 目标角度 | 七步校准区分水平和俯仰，离线测试会拒绝过期数据和单轴输入。 | 实体 X3 的转头与点头能否分别通过校准。 |
| 目标角度 → 相机 | 虚拟 Pocket 3 已验证相机通信、反馈跟随和中断处理。 | 实体云台配对、方向、响应速度和停止表现。 |

预览里，绿点是镜头目标，金环是相机相对起点的反馈。软件提供「柔和」「自然」「灵敏」三档，默认「自然」0.75×。目标角度限制为水平 ±30°、俯仰 ±17°，实际机械运动范围待测。

## 没有耳机和相机也能开发

准备 JDK 17 或 21、Android SDK Platform 35 和 Build Tools 35.0.0，设置 `ANDROID_HOME`。仓库自带 Gradle 8.7 Wrapper，第一次构建需要下载依赖。准备工具的离线测试还需要 Linux、Bash 和 Python 3.10 以上版本。

```sh
git clone https://github.com/2646044472/pocket3-earbud-head-tracking.git
cd pocket3-earbud-head-tracking
./gradlew :app:assembleDebug :app:testDebugUnitTest
bash prepare/test.sh
```

调试版位于 `app/build/outputs/apk/debug/app-debug.apk`。完整检查可运行 `./gradlew :app:assembleRelease :app:lintDebug :app:lintRelease`。仓库提供源码和测试材料，正式版 APK 需要自行签名。

**体验虚拟云台**　准备一台专用的空白 API 37 模拟器，将 platform-tools 加进 `PATH`，把下方序号换成实际的模拟器序号。

```sh
bash prepare/test_avd.sh emulator-5554 managed
```

脚本会在指定模拟器里安装调试版、授予测试权限，并执行准备、校准、跟随和停止。普通打开应用不会注入模拟角度。另有[完整的十个模拟场景](docs/testing.md)。

## 有真机，从头姿预览开始

1. X3 只连手机，戴好双耳，播放音乐。在随望中点「Enco X3 → 读取已有角度」，先确认有持续更新的角度。
2. 如果系统隐藏了头姿传感器，请先阅读[真机联调指南](docs/hardware.zh-CN.md)。可选 USB 工具只适配 **小米 15 Pro、API 37、主用户**，会短暂断开耳机通话服务。按需开启的头姿测试开关影响整台手机，这期间其他应用也可能读取头部运动。
3. 通过七步校准后，配对自己的 Pocket 3，等待反馈稳定。确认云台周围留有空间，先用小倍率手动开始。停止后检查设置恢复结果，再把耳机收盒。

## 欢迎一起验证

- [X3 读取与校准](app/src/x3/java/dev/headbridge/pocket) · 复现独立的水平和俯仰数据。
- [反馈控制](app/src/main/java/dev/headbridge/pocket)和[虚拟相机](app/src/fixture/java/dev/headbridge/pocket/VirtualPocket.kt) · 给断连、丢帧、延迟等情况补充测试。
- [USB 准备工具](prepare) · 记录不同固件的设置差异和恢复结果。

欢迎用中文或英文[提交实测结果](https://github.com/2646044472/pocket3-earbud-head-tracking/issues/new/choose)。只发脱敏统计，设备地址、配对信息、系统故障报告、蓝牙抓包和签名文件请留在本地。提交代码前请看[贡献指南](CONTRIBUTING.md)。

## 许可与致谢

这是独立的非官方项目，与 DJI、OPPO 和小米无隶属关系。随望原创部分采用 [MIT 许可证](LICENSE)。相机通信参考了 Pocket3Direct-Android、Kaze for DJI、Osmosis 和 dji-remote。上游链接、许可原文和 Gradle Wrapper 许可见[第三方声明](THIRD_PARTY_NOTICES.md)。
