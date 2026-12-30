# LR Local Debug

简体中文 · [English](README.en.md) · [下载 1.0.2 使用包](https://github.com/yanyunpiaomiao/lr-local-debug/releases/download/v1.0.2/lr-local-debug-1.0.2.zip) · [MIT](LICENSE)

让 Spring Cloud 调用方把选中的服务请求发往本机或同事的开发机，其他服务继续使用原有的负载均衡策略。只需在调用方加载 Java Agent，无需改业务代码或共享注册中心配置。

例如，采购服务通过 OpenFeign 调用 `lr-product`。把它指向 `127.0.0.1:9093`，就能在本机产品服务打断点。即使这个实例没有注册到 Nacos，也能收到请求。

## 快速开始

1. 使用 JDK 8 和 Maven，在工程根目录执行 `mvn package`。将 `target/lr-local-debug.jar` 和 [示例配置](examples/lr-local-debug.yml) 放到同一目录。如果已拿到使用包，直接解压即可。
2. 编辑 `lr-local-debug.yml`。将示例服务名替换为实际调用的服务名，例如 `@FeignClient(name = "lr-product")` 中的 `lr-product`。先启动目标 HTTP 服务。

```yaml
local:
  debug:
    enabled: true
    services:
      lr-product: "127.0.0.1:9093"
```

3. 在 IntelliJ IDEA 的 **Run → Edit Configurations** 中选择调用方，打开 **Modify options → Add VM options**，追加以下参数，按实际位置修改路径。

```text
-javaagent:D:/debug/lr-local-debug.jar
```

4. 重启调用方。看到控制台输出 `[lr-local-debug] 定向已生效` 和预期地址后，发起一次只读请求，在目标服务核对断点或日志。

若多个 JVM 需要不同的路由，可以分别指定配置文件。

```text
-javaagent:D:/debug/lr-local-debug.jar=D:/debug/my-routes.yml
```

## 修改路由

| 操作 | 效果 |
| --- | --- |
| 修改目标并保存 | 约 1 秒后新请求使用新地址，已发出的请求不受影响 |
| 删除一条映射 | 该服务恢复原有的负载均衡策略。移除最后一条时请同时关闭开关 |
| 设置 `enabled: false` | 关闭全部定向，保留文件监听和当前 Nacos 注册设置 |
| 移除 `-javaagent` 参数并重启 | 完全停用，Nacos 注册行为由应用自身配置决定 |

- 启用时至少配置一条映射，服务名不区分大小写。地址使用 `IPv4:端口` 或 `localhost:端口`。支持回环地址和私网 IPv4，端口范围为 1–65535。目标使用 HTTP，无需填写协议或路径。
- 启动时必须提供有效配置。运行中配置文件丢失或格式错误时会告警，保留上次有效配置。
- 目标不可达时，Agent 不会自动切换到注册中心的其他实例。应用原有的重试或降级仍可能生效。

## 工作原理与边界

Agent 通过 Spring Boot 自动配置包装每个服务的 `ReactorServiceInstanceLoadBalancer`。命中映射时返回指定实例，未命中时调用原来的 `choose`。直接指定 URL 的请求跳过此步骤。

- 默认关闭当前进程的 Nacos 注册。显式设置 `-Dspring.cloud.nacos.discovery.register-enabled=true` 后，其他客户端可能访问本机。
- 只影响加载 Agent 的 JVM 发出的调用。双向回调需要两端分别配置。跨电脑时使用对方可达的局域网 IP，并检查端口和防火墙。
- 原请求可能携带认证信息、租户和事务请求头。只向可信的开发机转发。数据库、缓存和消息队列等仍可能共享，请使用隔离测试数据。

## 兼容性与验证

已验证 JDK 8、Spring Boot 2.7.18、Spring Cloud LoadBalancer 和 OpenFeign 3.1.5、Spring Cloud Alibaba Nacos 2021.0.6.0、SnakeYAML 1.30。宿主应用提供运行依赖。验证使用普通 Java 主类启动，未验证 Spring Boot 可执行胖包。

[verify](verify/) 中的程序独立于 Maven 打包。DefaultCheck 检查注册开关、默认路由和监听线程回收。Smoke 使用回环 HTTP 服务和模拟的服务发现，验证请求头、热更新、错误配置和目标断连。它会重写测试配置，请只使用 `target/` 下的临时文件。
