package android.content;
import java.io.File;
import java.nio.file.Files;
public class Context {
    public final File filesDir;
    public final File cacheDir;
    public Context() {
        try {
            filesDir = Files.createTempDirectory("zd-files").toFile();
            cacheDir = Files.createTempDirectory("zd-cache").toFile();
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    public Context getApplicationContext() { return this; }
}
