package xcore.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

/** Optional startup entry point for the original RC10 game JAR on Java 28. */
public final class Compatibility {
    public static void premain(String args, Instrumentation instrumentation) throws Exception {
        if (System.getProperty("fr.version") != null) return;
        Path lib = Path.of(Compatibility.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .getParent().resolve("lib");
        URL[] jars = {lib.resolve("asm-9.1.jar").toUri().toURL(), lib.resolve("patcher.jar").toUri().toURL()};
        var isolated = new URLClassLoader(jars, ClassLoader.getPlatformClassLoader());
        var names = (ClassFileTransformer) isolated.loadClass("xcore.patch.StartupNames").getConstructor().newInstance();
        instrumentation.addTransformer(names, false);
        System.setProperty("xcore.names", "startup");
        System.out.println("XCORE standalone RC10 name compatibility active");
    }
}
