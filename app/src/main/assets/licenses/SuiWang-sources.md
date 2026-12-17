# 随望 0.7.0 参考与许可

这是供本机联调的非官方应用。与 OPPO、DJI、小米及所引用的项目没有隶属关系。

- 相机通信参考并改编自 [Pocket3Direct-Android](https://github.com/brianmerchant/Pocket3Direct-Android/tree/f30c3642c8d8) 与 [Kaze for DJI](https://github.com/brianmerchant/Kaze-for-DJI/tree/341a35de1849)。MIT 原文在 LICENSE、Kaze-MIT.txt、LICENSES 与 THIRD_PARTY_NOTICES.md。
- Android 的[头部跟踪 HID 规范](https://source.android.com/docs/core/interaction/sensors/head-tracker-hid-protocol)及 [AOSP 蓝牙头姿服务](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/system/bta/hh/bta_hh_headtracker.cc)用于核对报告和 UUID。
- OPPO 命令字段参照 [OppoPods](https://github.com/Leaf-lsgtky/OppoPods/blob/master/docs/HeyMelody_Bluetooth_Protocol_Notes.md)、[EncoDeck](https://github.com/TIANLI0/EncoDeck/blob/main/docs/PROTOCOL_FINDINGS.md) 与本机状态应答。已知 HID 描述符参照 [Enco X3 旧固件分析](https://github.com/GreenTeodoro839/OPPOEarPhoneForHyperOS/blob/main/.research/firmware-analysis/22_headtracker_hid.md)。只用于识别协议兼容性，不包含 OPPO 内部软件、固件或配对资料。
- 小米 15 Pro 的桌面协助流程在准备工具的源码中提供。安装包只接收本机系统的头姿事件，不含固件、调试组件、运动样本或第三方账户信息。
- Android 的[附近 Wi-Fi 设备权限](https://developer.android.com/develop/connectivity/wifi/wifi-permissions)和[局域网访问](https://developer.android.com/privacy-and-security/local-network-permission)用于核对系统版本兼容性。
