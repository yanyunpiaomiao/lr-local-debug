package local.lr.debug;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** IDEA 使用 -javaagent 将 JAR 放进启动类路径。无需修改字节码。 */
public final class DebugAgent {
    static final String FILE = "lr.local.debug.file";
    static final String REGISTER = "spring.cloud.nacos.discovery.register-enabled";

    private DebugAgent() {}

    public static void premain(String args) throws Exception {
        Path jar = Paths.get(DebugAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path path = args == null || args.trim().isEmpty()
                ? jar.resolveSibling("lr-local-debug.yml") : Paths.get(args.trim());
        path = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IllegalArgumentException("[lr-local-debug] 配置文件不可读 " + path);
        }
        System.setProperty(FILE, path.toString());
        if (System.getProperty(REGISTER) == null) {
            System.setProperty(REGISTER, "false");
        }
        System.out.println("[lr-local-debug] " + path + "  " + REGISTER + "=" + System.getProperty(REGISTER));
    }
}
