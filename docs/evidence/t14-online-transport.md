# T14 · 联网更新传输层（online 变体）

**范围**：在设置页 / 安装流程之外，为原有 `ReleaseQuery`、`UpdateDownload` 实现 HTTPS 适配器。生产源码不含预置域名、测试后台、私钥或示例发布记录。未配置时 `HttpsUpdateTransport.create(null)` 返回 null，不会创建客户端。只在独立工作线程、由原 `UpdateCoordinator` 调用，不要从网页接受后台地址或下载命令。

- 元数据固定 GET `/api/v1/tv/releases/latest`，仅发 `docs/update.md` 的四个公开参数；只接受指定来源、HTTPS 443、原路径及参数，无元数据重定向。仅 204 表示无更新。200 必须是 UTF-8、至多 40 KiB 的 v1 对象，拒绝重复键、未知键、错误类型、数字溢出或尾随数据。现有契约仅规定 JSON 正文，不要求 `Content-Type` 头；若提供，只接受单个 `application/json`（可带 UTF-8 charset）。包名、版本差、系统适用范围最终由原协调器校验。
- APK 只到本地配置的精确 HTTPS 主机，禁止隐式重定向和客户端自动重试；支持显式转交给协调器的合规 301/302/303/307/308。一跳校验一次，已有协调器限制总跳数。独立客户端不共享 Cookie、账号认证、浏览器缓存、日志拦截器或 WebView 数据。未覆盖系统 TLS 校验逻辑。
- 请求设置连接/读/整次时限；下载可在等待响应头、读数据和关闭时取消。临时流对声明长度和本机配置上限作双重约束；不接受部分、压缩、截短、超限的包。读取 200 响应时，若存在 `Transfer-Encoding`，只接受无 `Content-Length` 的 HTTP/1.1 单个 `chunked`；其他格式拒绝，HTTP/2 可使用无此标头的数据帧。传输层不会把 URL 或字节变成安装许可。
- 仅在线变体依赖 `com.squareup.okhttp3:okhttp:4.12.1` 和 `com.google.code.gson:gson:2.14.0`（流式严格语法，不使用反射）。4.12.1 的 POM 使用 Kotlin 1.8.21，当前工程 1.9.23；Gson 2.14 支持 API 21，2.15 起要求 24，高于本工程最低 23。[OkHttp 发布 POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.1/okhttp-4.12.1.pom) / [Gson 版本与 Android API](https://github.com/google/gson/blob/gson-parent-2.15.0/README.md#minimum-android-api-level)。

**本阶段验证**：Kotlin 1.9.23 编译通过，15 项传输专用 JUnit 全过，使用内存 HTTP 响应；不声称跑过用户后台。覆盖 204/200/错误区分、严格 JSON、地址 / 重定向、分块传输规则、长度上限、无认证配置、取消和资源回收。联接原协调器时，下载内容即使长度和 SHA-256 全对，只要签名验证端口未能认可，仍拒绝安装且销毁暂存。

**生产传输适配器 · JVM 回环 HTTPS 实测**：另外一次运行使用未经注入的 `HttpsUpdateTransport.create(config)`。临时代理仅在回环高端口接受两个测试名称的 CONNECT，随后本地响应，不转发到互联网；临时 CA 只装在测试 JVM 的信任库，未关闭主机名或证书验证。记录三次 TLS 1.3 请求：元数据 200；下载地址 307，端口交回已校验的新地址；最终 200 正确读回全部 4 个测试字节。含 Content-Length 及不声明长度的合法 HTTP/1.1 chunked 两轮均通过。服务侧逐次验证无 Cookie、Authorization、Proxy-Authorization，即使前两次响应设置了合成 Cookie。临时密钥 / 信任库随测试目录销毁，未入库。这是实际 HTTPS 传输，不是用户后台、APK 身份或 Android 真机升级验收。

**后续接入**：提供构建时可信后台来源、下载域名和最大包大小后，将两个端口装配到既有协调器。仍需实现 Android 私有文件暂存、APK 签名和包属性验证、真实已安装版本读取、持久化检查点、跨进程重启终态回执、系统安装确认、设置页接线；并使用用户自建后台和两版同签完整包在真机验收。没有这些条件不得显示“已升级”。撤回本阶段适配器可保持更新服务未配置，不改已安装版本。
