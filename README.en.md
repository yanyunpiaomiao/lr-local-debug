# LR Local Debug

[简体中文](README.md) · English · [Download v1.0.2 ZIP](https://github.com/yanyunpiaomiao/lr-local-debug/releases/download/v1.0.2/lr-local-debug-1.0.2.zip) · [MIT](LICENSE)

Route selected Spring Cloud calls to your laptop or a teammate’s machine. Other services keep their usual load balancing. Add the Java agent to the calling JVM without changing application code or the shared service registry.

For example, if a purchasing service calls `lr-product` through OpenFeign, map that name to `127.0.0.1:9093` to hit a breakpoint in your local product service. The target can receive traffic even when it is unregistered in Nacos.

## Quick start

1. With JDK 8 and Maven, run `mvn package` at the repository root. Place `target/lr-local-debug.jar` and the [sample configuration](examples/lr-local-debug.yml) in the same directory. If you have the distribution ZIP, extract it instead.
2. Edit `lr-local-debug.yml`. Use the service name the caller resolves, such as `lr-product` in `@FeignClient(name = "lr-product")`. Start the target HTTP service.

```yaml
local:
  debug:
    enabled: true
    services:
      lr-product: "127.0.0.1:9093"
```

3. In IntelliJ IDEA, open **Run → Edit Configurations** for the caller and select **Modify options → Add VM options**. Append the following option, adjusting the path to your JAR.

```text
-javaagent:D:/debug/lr-local-debug.jar
```

4. Restart the caller. Look for `[lr-local-debug] 定向已生效` (routes active) and your target address in the console. Send a read-only request and check the target’s logs or breakpoint.

To use a separate routing file for each JVM, supply its path after the JAR name.

```text
-javaagent:D:/debug/lr-local-debug.jar=D:/debug/my-routes.yml
```

## Change routes

| Action | Effect |
| --- | --- |
| Edit and save a target | New calls pick up the change in about a second. In-flight requests continue unchanged. |
| Remove a mapping | The service resumes normal load balancing. When removing the last entry, disable routing too. |
| Set `enabled: false` | All calls resume normal load balancing. The file watcher and Nacos registration settings stay in place. |
| Remove `-javaagent` and restart | The agent stops loading. The application controls its own Nacos registration. |

- Enable at least one mapping when routing is on. Service names are case-insensitive. Use `IPv4:port` or `localhost:port` with a loopback or private IPv4 address and a port from 1 to 65535. Targets use HTTP. Omit the scheme and path.
- Startup requires a valid file. If the file disappears or becomes invalid while the app is running, the agent logs a warning and keeps the last valid configuration.
- If a target is unreachable, the agent does not switch to another registered instance. Application retries and fallbacks may still apply.

## How it works and where it applies

Spring Boot auto-configuration wraps each service’s `ReactorServiceInstanceLoadBalancer`. A matching route supplies a specific instance. Other calls delegate to the original `choose` method. Calls with a fixed URL bypass this step.

- The agent disables Nacos registration for the current process by default. Setting `-Dspring.cloud.nacos.discovery.register-enabled=true` can make your machine discoverable to other clients.
- Only outbound calls from JVMs running the agent are affected. For two-way callbacks, configure both callers. Across machines, use reachable LAN addresses and check listening ports and firewall rules.
- Requests can carry credentials, tenant IDs and transaction headers. Only route traffic to trusted development machines. Databases, caches and message queues may still be shared. Use isolated test data.

## Compatibility and verification

Tested with JDK 8, Spring Boot 2.7.18, Spring Cloud LoadBalancer and OpenFeign 3.1.5, Spring Cloud Alibaba Nacos 2021.0.6.0 and SnakeYAML 1.30. The host application supplies the runtime dependencies. Tests used a standard Java main class. Spring Boot executable fat JARs have not been verified.

The standalone programs in [verify](verify/) run separately from Maven packaging. DefaultCheck checks registration, default routes and watcher shutdown. Smoke uses loopback HTTP servers and simulated discovery to test headers, hot reload, invalid configuration and unreachable targets. It rewrites its configuration file, so use a disposable file under `target/`.
