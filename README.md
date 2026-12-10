# 一画室修图

面向画室作品归档的 Android 离线修图应用，支持 Android 10 及以上版本。

## 安装

在仓库的 [Releases](https://github.com/Lansingd/yihuashi-photo-editor/releases/latest) 页面下载 APK。已有版本可直接升级安装。

## 作品整理

1. 打开作品照片。可以使用「一键修图」识别画纸四角，在预览中核对边缘，再应用透视矫正、裁切和画框。
2. 在「编辑」中调整旋转、裁剪和四角透视。拖动四角时，可以参照放大窗里的十字线对齐画纸边缘。在「调色」中细调曝光、亮度、对比度、饱和度和色温。画纸上的小污点可以用「消除笔」修补。
3. 选择边框。圆形作品可选「黑框圆窗」，通过滑杆或双指调整画面大小，拖动对齐圆心。
4. 输入学生姓名并保存。照片导出到相册的「一画室修图」目录，文件名例如 `白宇航 26-12-10.jpg`。点「开始下一张」继续选图，沿用边框和署名样式。

识别不到四角时，可以切换到手动矫正。已应用的一键修图可以撤销。

## 本地构建

使用 Windows PowerShell 7、JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。设置 `ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）及 `JAVA_HOME` 后，在项目根目录运行构建脚本。

```powershell
./build.ps1
```

脚本将安装包输出到 `build/`。默认生成未签名的 APK。使用自己的签名文件构建时，设置 `STUDIO_SIGNING_PASSWORD`，并传入 `-SigningKeyStore <path>`。可以通过脚本参数指定 SDK、JDK 或输出目录。

提供 `-BundletoolJar <path>` 时，脚本也会生成并验证 Android App Bundle（`studio-lite.aab`）。

## 版权

© 2026 一画室 版权所有。随应用提供的字体分别遵守各自的 SIL Open Font License 1.1，完整许可位于 [`assets/licenses`](assets/licenses)。
