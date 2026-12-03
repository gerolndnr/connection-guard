import com.github.gerolndnr.connectionguard.core.bootstrap.RuntimeLibraries;

import java.nio.file.Path;
import java.nio.file.Paths;

/** Starts like a platform plugin: a failure prints only the operator's lines, as the platforms log them. */
public final class RuntimeLibraryFixture {
    public static void main(String[] arguments) {
        Path archive;
        try {
            archive = RuntimeLibraries.prepare(Paths.get(arguments[0]));
        } catch (RuntimeLibraries.Unavailable unavailable) {
            for (String line : unavailable.lines()) System.err.println(line);
            System.exit(2);
            return;
        }
        System.out.println(archive == null ? "bundled" : archive.toAbsolutePath().toString());
    }
}
