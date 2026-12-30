import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import com.alibaba.cloud.nacos.NacosDiscoveryProperties;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;

public class DefaultCheck {
    public static void main(String[] args) throws InterruptedException {
        Thread watcher;
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            NacosDiscoveryProperties props = new NacosDiscoveryProperties();
            boolean expected = args.length > 0 && Boolean.parseBoolean(args[0]);
            String key = "spring.cloud.nacos.discovery.register-enabled";
            if (!Boolean.toString(expected).equals(System.getProperty(key))) throw new AssertionError(key);
            Binder.get(ctx.getEnvironment()).bind("spring.cloud.nacos.discovery", Bindable.ofInstance(props));
            if (props.isRegisterEnabled() != expected) throw new AssertionError("Nacos registration");
            System.out.println("PASS register-enabled=" + props.isRegisterEnabled());
            ctx.getBeanFactory().registerSingleton("nacosDiscoveryProperties", props);
            ctx.getBeanFactory().registerSingleton("inetIPv6Utils", new com.alibaba.cloud.nacos.util.InetIPv6Utils(new org.springframework.cloud.commons.util.InetUtilsProperties()));
            ctx.register(Smoke.Boot.class);
            ctx.refresh();
            watcher = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> "lr-local-debug-reload".equals(t.getName()))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing watcher"));
            if (!watcher.isDaemon()) throw new AssertionError("Expected daemon thread");
            check(ctx, "lr-purchase", 9095);
            check(ctx, "lr-product", 9093);
            if (!Smoke.calls.isEmpty()) throw new AssertionError(Smoke.calls);
        }
        watcher.join(2000);
        if (watcher.isAlive()) throw new AssertionError("Watcher still running after context close");
        System.out.println("PASS watcher stopped");
    }

    static void check(AnnotationConfigApplicationContext ctx, String name, int port) {
        ServiceInstance actual = ctx.getBean(LoadBalancerClient.class).choose(name);
        if (!actual.getHost().equals("127.0.0.1") || actual.getPort() != port) throw new AssertionError(name);
        System.out.println("PASS " + name + " " + actual.getUri());
    }
}
