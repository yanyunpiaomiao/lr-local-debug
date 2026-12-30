package local.lr.debug;

import java.io.IOException;
import java.nio.file.Paths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultResponse;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClients;
import org.springframework.cloud.loadbalancer.core.ReactorServiceInstanceLoadBalancer;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(ReactorServiceInstanceLoadBalancer.class)
@ConditionalOnProperty(name = DebugAgent.FILE)
@LoadBalancerClients(defaultConfiguration = DebugPerService.class)
public class DebugAutoConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(DebugAutoConfiguration.class);

    @Bean(destroyMethod = "close")
    @Lazy(false)
    public Routes lrDebugRoutes(Environment env) throws IOException {
        if (env.getProperty(DebugAgent.REGISTER, Boolean.class, true)) {
            LOG.warn("[lr-local-debug] 当前进程允许注册到 Nacos，其他客户端可能访问本机");
        }
        return new Routes(Paths.get(env.getRequiredProperty(DebugAgent.FILE)));
    }

}

/** 仅在每个服务的 LoadBalancer 子上下文生效，保留原始的选实例策略。 */
class DebugPerService {
    @Bean
    public static BeanPostProcessor lrRouteSelector(Environment env, Routes routes) {
        String name = env.getRequiredProperty(LoadBalancerClientFactory.PROPERTY_NAME);
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!(bean instanceof ReactorServiceInstanceLoadBalancer)) {
                    return bean;
                }
                ReactorServiceInstanceLoadBalancer original = (ReactorServiceInstanceLoadBalancer) bean;
                LoggerFactory.getLogger(DebugPerService.class).debug("[lr-local-debug] 监听服务 {}", name);
                return (ReactorServiceInstanceLoadBalancer) request -> {
                    ServiceInstance target = routes.select(name);
                    if (target == null) return original.choose(request);
                    return Mono.just(new DefaultResponse(target));
                };
            }
        };
    }
}
