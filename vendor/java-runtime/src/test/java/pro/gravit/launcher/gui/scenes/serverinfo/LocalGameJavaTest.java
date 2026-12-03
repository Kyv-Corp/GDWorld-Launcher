package pro.gravit.launcher.gui.scenes.serverinfo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.utils.helper.IOHelper;
import pro.gravit.utils.helper.JavaHelper;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalGameJavaTest {
    @Test
    void requiresAnInstalledCompatibleRuntime(@TempDir Path temp) throws Exception {
        var current = JavaHelper.JavaVersion.getCurrentJavaVersion();
        var missing = new JavaHelper.JavaVersion(temp.resolve("missing"), current.version, current.build, current.arch, false);
        var compatible = settings(missing, current.version);
        assertNull(LocalGameJava.find(compatible, null, List.of(missing)));
        assertEquals(current.getPath().toRealPath(), LocalGameJava.find(compatible, null, List.of(current)).getPath());
        assertEquals(current.getPath().toRealPath(), LocalGameJava.checkPicked(compatible, IOHelper.resolveJavaBin(current.getPath(), true)).getPath());
        assertNull(LocalGameJava.find(settings(current, current.version + 1), null, List.of(current)));
    }

    private LauncherBackendAPI.ClientProfileSettings settings(LauncherBackendAPI.Java selected, int version) {
        return (LauncherBackendAPI.ClientProfileSettings) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{LauncherBackendAPI.ClientProfileSettings.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSelectedJava" -> selected;
                    case "isCompatible" -> ((LauncherBackendAPI.Java) args[0]).getMajorVersion() == version;
                    default -> throw new AssertionError(method);
                });
    }
}
