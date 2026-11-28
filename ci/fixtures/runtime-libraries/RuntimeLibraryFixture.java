import com.github.gerolndnr.connectionguard.core.bootstrap.RuntimeLibraries;

import java.nio.file.Path;
import java.nio.file.Paths;

public final class RuntimeLibraryFixture {
    public static void main(String[] arguments) {
        Path archive = RuntimeLibraries.prepare(Paths.get(arguments[0]));
        System.out.println(archive == null ? "bundled" : archive.toAbsolutePath().toString());
    }
}
