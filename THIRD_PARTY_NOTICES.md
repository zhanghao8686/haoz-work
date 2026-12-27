# Haoz Work 第三方组件声明

Haoz Work 在 SmartAdmin 和 OpenWork 公开组件的基础上修改了管理界面、员工客户端、服务接入和打包配置。项目根许可保留 SmartAdmin 与 Different AI 的署名和来源版本。上游及第三方组件各自的授权继续适用。源码中的历史文档可能描述本发行版不含的服务。

## 随附材料

- [OpenWork 声明](licenses/OpenWork.txt) 和 [MIT 正文](licenses/OpenWork-MIT.txt) 保留原文。本发行版不包含上游企业服务源码。
- 管理端与员工端构建时，根据实际参与生成 JavaScript 的模块，汇总包名、版本和可取得的许可、声明至 `licenses/bundled-dependencies.txt`。按包分组的正文仅适用于相应组件。少数包未在顶层附带原文，构建按精确版本读取[补充来源](licenses/bundled-supplements.json)。其中 Vue 编辑器适配器 5.1.14 仅查到作者及 MIT 声明，附通用 MIT 授权正文，未推定版权年份或权利人。
- 员工端还随附 [eventsource-parser](licenses/EventSource-Parser-MIT.txt)、[Shaders](licenses/Shaders-MIT.txt)、[Shaders React](licenses/Shaders-React-MIT.txt)、[Geist](licenses/Geist-OFL.txt) 和 [IBM Plex Sans](licenses/IBM-Plex-Sans-OFL.txt) 的原文。DOMPurify 和 JSqlParser 5.1 按其双许可中的 [Apache License 2.0](licenses/Apache-2.0.txt) 分发。
- Java 服务保留依赖包内的原件。另随附 [Commons CSV 1.11.0](licenses/commons-csv-1.11.0-NOTICE.txt)、[POI OOXML 5.4.1](licenses/poi-ooxml-5.4.1-NOTICE.txt) 和 [PDFBox 3.0.4](licenses/pdfbox-3.0.4-NOTICE.txt) 的 NOTICE。可在应用 JAR 的 `META-INF/haoz/` 及镜像的 `/app/legal/` 查阅。
- [文档组件](licenses/Documents.md) 有单独的依赖清单。分发桌面安装包时还须按实际平台检查原生库、侧车程序、文档引擎与沙箱镜像，保留其许可文件并落实相应的源码提供要求。

## 分发边界

构建清单不覆盖动态下载、独立服务或镜像基础系统。演示与场景工具中的 Remotion 不属于默认产品入口，使用或随附前须按 [4.0.520 版条款](https://github.com/remotion-dev/remotion/blob/v4.0.520/LICENSE.md) 确认使用主体与用途。变更依赖版本、字体或打包目标时，需根据实际交付物更新本目录。
