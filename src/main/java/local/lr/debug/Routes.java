package local.lr.debug;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

/** 一个进程共用一份不可变路由快照，调用线程不读文件。 */
final class Routes implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(Routes.class);
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]*");
    private static final Pattern ADDRESS = Pattern.compile(
            "(localhost|(?:[0-9]{1,3}\\.){3}[0-9]{1,3}):([0-9]{1,5})");
    private final Path file;
    private final ScheduledExecutorService reader = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "lr-local-debug-reload");
        thread.setDaemon(true);
        return thread;
    });
    private volatile Map<String, ServiceInstance> current;
    private byte[] candidate;
    private byte[] checked;
    private boolean unreadable;

    Routes(Path file) throws IOException {
        this.file = file;
        checked = candidate = read();
        apply(checked);
        reader.scheduleWithFixedDelay(this::refresh, 500, 500, TimeUnit.MILLISECONDS);
    }

    ServiceInstance select(String name) {
        return current.get(name.toLowerCase(Locale.ROOT));
    }

    private byte[] read() throws IOException {
        if (Files.size(file) > 65536) throw new IOException("配置文件超过 64 KiB");
        return Files.readAllBytes(file);
    }

    private void refresh() {
        try {
            byte[] data = read();
            if (unreadable) {
                unreadable = false;
                candidate = null;
                checked = null;
            }
            // 连续两次读取一致后再解析，兼容编辑器的原地保存和临时文件替换。
            if (!Arrays.equals(candidate, data)) {
                candidate = data;
                return;
            }
            if (Arrays.equals(checked, data)) return;
            checked = data;
            apply(data);
        } catch (IOException | SecurityException ex) {
            if (!unreadable) LOG.warn("[lr-local-debug] 无法读取 {}，沿用上次配置。{}", file, ex.getMessage());
            unreadable = true;
        } catch (RuntimeException ex) {
            LOG.warn("[lr-local-debug] 配置无效，沿用上次配置。{}", ex.getMessage());
        }
    }

    private void apply(byte[] bytes) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        DumperOptions dumper = new DumperOptions();
        Yaml yaml = new Yaml(new SafeConstructor(options), new Representer(dumper), dumper, options);
        Map<?, ?> root = mapping(yaml.load(new java.io.ByteArrayInputStream(bytes)), "根节点");
        Map<?, ?> local = mapping(root.get("local"), "local");
        Map<?, ?> debug = mapping(local.get("debug"), "local.debug");
        Object enabled = debug.get("enabled");
        if (!(enabled instanceof Boolean)) throw new IllegalArgumentException("local.debug.enabled 需为 true 或 false");
        if (root.size() != 1 || local.size() != 1 || !Arrays.asList("enabled", "services").containsAll(debug.keySet())) {
            throw new IllegalArgumentException("请检查缩进及字段名，只支持 local.debug.enabled 和 local.debug.services");
        }
        if (!Boolean.TRUE.equals(enabled)) {
            current = Collections.emptyMap();
            LOG.info("[lr-local-debug] 定向已关闭，所有服务使用原负载均衡策略");
            return;
        }

        Map<?, ?> services = mapping(debug.get("services"), "local.debug.services");
        if (services.isEmpty()) throw new IllegalArgumentException("服务列表为空。关闭全部定向请设 enabled: false");
        Map<String, ServiceInstance> next = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : services.entrySet()) {
            if (!(entry.getKey() instanceof String) || !NAME.matcher((String) entry.getKey()).matches()) {
                throw new IllegalArgumentException("服务名无效");
            }
            String id = ((String) entry.getKey()).toLowerCase(Locale.ROOT);
            if (next.containsKey(id)) throw new IllegalArgumentException("重复服务名 " + id);
            next.put(id, instance(id, String.valueOf(entry.getValue())));
        }
        current = Collections.unmodifiableMap(next);
        LOG.info("[lr-local-debug] 定向已生效 {}，其他服务使用原负载均衡策略", services);
    }

    private static Map<?, ?> mapping(Object value, String path) {
        if (!(value instanceof Map)) throw new IllegalArgumentException(path + " 必须是映射");
        return (Map<?, ?>) value;
    }

    private static ServiceInstance instance(String id, String address) {
        java.util.regex.Matcher match = ADDRESS.matcher(address);
        if (!match.matches()) throw new IllegalArgumentException(id + " 地址应为 IPv4:端口");
        String host = "localhost".equals(match.group(1)) ? "127.0.0.1" : match.group(1);
        int port = Integer.parseInt(match.group(2));
        if (port < 1 || port > 65535) throw new IllegalArgumentException(id + " 端口超出范围");
        String[] octets = host.split("\\.");
        for (String part : octets) {
            if ((part.length() > 1 && part.startsWith("0")) || Integer.parseInt(part) > 255) {
                throw new IllegalArgumentException(id + " IPv4 地址无效");
            }
        }
        int first = Integer.parseInt(octets[0]);
        int second = Integer.parseInt(octets[1]);
        if (!(first == 127 || first == 10 || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168))) {
            throw new IllegalArgumentException(id + " 请使用回环地址或局域网私有地址");
        }
        return new DefaultServiceInstance("local-" + id + "-" + address, id, host, port, false);
    }

    @Override
    public void close() {
        reader.shutdownNow();
    }
}
