import java.net.*;
import java.util.*;
import com.sun.net.httpserver.HttpServer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import feign.*;
import org.springframework.context.annotation.*;
import org.springframework.cloud.client.*;
import org.springframework.cloud.client.loadbalancer.*;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.cloud.openfeign.loadbalancer.FeignBlockingLoadBalancerClient;
import com.alibaba.cloud.nacos.*;
import com.alibaba.cloud.nacos.discovery.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.core.io.support.SpringFactoriesLoader;

// 只加载本次验证需要的自动配置，不连接实际 Nacos、数据库或消息队列。
public class Smoke {
 public static class Filter implements AutoConfigurationImportFilter {
   public boolean[] match(String[] names,AutoConfigurationMetadata meta){
     boolean[] keep=new boolean[names.length];
     for(int i=0;i<keep.length;i++)keep[i]=names[i]!=null && (
       names[i].equals("org.springframework.cloud.loadbalancer.config.LoadBalancerAutoConfiguration")
       || names[i].equals("org.springframework.cloud.loadbalancer.config.BlockingLoadBalancerClientAutoConfiguration")
       || names[i].equals("com.alibaba.cloud.nacos.loadbalancer.LoadBalancerNacosAutoConfiguration")
       || names[i].startsWith("local.lr.debug."));
     return keep;
   }
 }
 @Configuration
 @EnableAutoConfiguration
 public static class Boot {
   @Bean public NacosDiscoveryClient nacosDiscoveryClient(NacosDiscoveryProperties p) {
     return new NacosDiscoveryClient(new NacosServiceDiscovery(p,null){
      @Override public List<ServiceInstance> getInstances(String name){
        calls.add(name);
        com.alibaba.nacos.api.naming.pojo.Instance inst=new com.alibaba.nacos.api.naming.pojo.Instance();
        inst.setIp("127.0.0.1");inst.setPort(registry.getAddress().getPort());inst.setServiceName(name);
        inst.setHealthy(true);inst.setEnabled(true);inst.setWeight(1.0);inst.setClusterName("DEFAULT");
        return NacosServiceDiscovery.hostToServiceInstanceList(Collections.singletonList(inst),name);
      }
     });
   }
 }
 public interface Probe { @RequestLine("GET /probe?sku=A") String read(); }
 static List<HttpServer> servers=new ArrayList<>();
 static List<String> calls=Collections.synchronizedList(new ArrayList<>());
 static HttpServer registry;
 static HttpServer listen(String label)throws Exception {
   HttpServer h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
   h.createContext("/probe",x->{byte[] bytes=(label+"/"+x.getRequestHeaders().getFirst("X-Tenant-Id")+"/"+x.getRequestURI().getQuery()+"/"+x.getRequestHeaders().getFirst("TX_XID")).getBytes(StandardCharsets.UTF_8);
     x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);x.close();});
   h.start();servers.add(h);return h;
 }
 static Probe client(String name,Client c) {
   return Feign.builder().client(c).requestInterceptor(t->{t.header("X-Tenant-Id","1001");t.header("TX_XID","mock-xid");})
     .retryer(Retryer.NEVER_RETRY).target(Probe.class,"http://"+name);
 }
 static void expect(Probe p,String target){
   String actual=p.read();
   if(!actual.equals(target+"/1001/sku=A/mock-xid"))throw new AssertionError(target+" got "+actual);
   System.out.println("PASS "+actual);
 }
 static String mapping(HttpServer h){return "127.0.0.1:"+h.getAddress().getPort();}
 static String routes(String xs){return "local:\n  debug:\n    enabled: true\n    services:\n"+xs;}
 static Path config;
 static void replace(String text)throws Exception{
   Path tmp=config.resolveSibling("smoke.new");
   Files.write(tmp,text.getBytes(StandardCharsets.UTF_8));
   Files.move(tmp,config,StandardCopyOption.REPLACE_EXISTING);
   Thread.sleep(1300);
 }
 public static void main(String[] args)throws Exception{
   config=Paths.get(System.getProperty("lr.local.debug.file"));
   if(!config.startsWith(Paths.get("target").toAbsolutePath()))throw new AssertionError("Use a disposable config under target for this test");
   if(!"false".equals(System.getProperty("spring.cloud.nacos.discovery.register-enabled")))throw new AssertionError("register");
   if(!SpringFactoriesLoader.loadFactoryNames(EnableAutoConfiguration.class,Smoke.class.getClassLoader()).contains("local.lr.debug.DebugAutoConfiguration"))throw new AssertionError("spring.factories");
   AnnotationConfigApplicationContext ctx=new AnnotationConfigApplicationContext();
   try {
     HttpServer a=listen("A"), b=listen("B");registry=listen("discovery");
     String initial="      lr-product: "+mapping(a)+"\n      lr-purchase: "+mapping(b)+"\n";
     Files.write(config,routes(initial).getBytes(StandardCharsets.UTF_8));
     NacosDiscoveryProperties props=new NacosDiscoveryProperties();props.setRegisterEnabled(false);
     ctx.getBeanFactory().registerSingleton("nacosDiscoveryProperties",props);
     ctx.getBeanFactory().registerSingleton("inetIPv6Utils",new com.alibaba.cloud.nacos.util.InetIPv6Utils(new org.springframework.cloud.commons.util.InetUtilsProperties()));
     ctx.register(Boot.class);ctx.refresh();
     LoadBalancerClientFactory f=ctx.getBean(LoadBalancerClientFactory.class);
     Client c=new FeignBlockingLoadBalancerClient(new Client.Default(null,null),ctx.getBean(LoadBalancerClient.class),f);
     Probe product=client("lr-product",c),purchase=client("lr-purchase",c),wms=client("lr-wms",c);
     expect(product,"A");expect(purchase,"B");expect(wms,"discovery");
     if(calls.contains("lr-product")||calls.contains("lr-purchase"))throw new AssertionError(calls);
     String switched="      lr-product: "+mapping(b)+"\n      lr-wms: "+mapping(a)+"\n      lr-lan: 192.168.1.20:9093\n";
     replace(routes(switched));
     expect(product,"B");expect(wms,"A");expect(purchase,"discovery");
     ServiceInstance lan=ctx.getBean(LoadBalancerClient.class).choose("lr-lan");
     if(!lan.getHost().equals("192.168.1.20")||lan.getPort()!=9093)throw new AssertionError(lan);
     System.out.println("PASS LAN selection");
     replace(routes(initial+"      lr-wms: 127.0.0.1:65536\n"));expect(product,"B");
     replace(routes(initial+"      lr-product: "+mapping(a)+"\n"));expect(product,"B");
     replace("local: [");expect(product,"B");
     Files.delete(config);Thread.sleep(1100);expect(product,"B");
     replace("local:\n  debug:\n    enabled: false\n");expect(product,"discovery");expect(wms,"discovery");
     replace(routes(initial));expect(product,"A");expect(purchase,"B");
     a.stop(0);int count=calls.size();
     try{product.read();throw new AssertionError("unexpected fallback");}catch(feign.RetryableException ex){System.out.println("PASS unreachable "+ex.getCause().getClass().getSimpleName());}
     if(calls.size()!=count)throw new AssertionError("unexpected discovery "+calls);
     System.out.println("ALL PASS "+calls);
   }finally{ctx.close();for(HttpServer h:servers)h.stop(0);}
 }
}
