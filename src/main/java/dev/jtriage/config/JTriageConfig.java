package dev.jtriage.config;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;

/**
 * Settings from an optional {@code jtriage.properties} file, so secrets like the API key don't
 * have to be exported in every shell.
 *
 * <p>Lookup order for the file (first one that exists wins):
 * <ol>
 *   <li>{@code --config <file>} (must exist)</li>
 *   <li>{@code JTRIAGE_CONFIG} environment variable (must exist)</li>
 *   <li>{@code ./jtriage.properties}</li>
 *   <li>{@code ~/.jtriage/jtriage.properties}</li>
 * </ol>
 *
 * <p>For each setting an environment variable beats the file; a CLI flag beats both
 * (that part is handled by the command).
 */
public final class JTriageConfig {

    /** A setting: its key in the properties file and the environment variable that overrides it. */
    public enum Key {
        AI("ai", "JTRIAGE_AI"),
        MODEL("model", "JTRIAGE_MODEL"),
        OPENAI_API_KEY("openai.api.key", "OPENAI_API_KEY"),
        OPENAI_BASE_URL("openai.base.url", "OPENAI_BASE_URL"),
        OLLAMA_URL("ollama.url", "OLLAMA_URL");

        public final String property;
        public final String envVar;

        Key(String property, String envVar) {
            this.property = property;
            this.envVar = envVar;
        }
    }

    private final Properties props;
    private final Path source;
    private final Function<String, String> env;
    private final List<String> warnings;

    private JTriageConfig(Properties props, Path source, Function<String, String> env, List<String> warnings) {
        this.props = props;
        this.source = source;
        this.env = env;
        this.warnings = warnings;
    }

    /** Loads using the real environment, working directory and home directory. */
    public static JTriageConfig load(Path explicitFile) {
        return load(explicitFile, System::getenv, Path.of(""), Path.of(System.getProperty("user.home")));
    }

    static JTriageConfig load(Path explicitFile, Function<String, String> env, Path workDir, Path home) {
        Path file = locate(explicitFile, env, workDir, home);
        Properties props = new Properties();
        List<String> warnings = new ArrayList<>();
        if (file != null) {
            try (Reader r = Files.newBufferedReader(file)) {
                props.load(r);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read config file " + file + ": " + e.getMessage(), e);
            }
            if (!blank(props.getProperty(Key.OPENAI_API_KEY.property)) && readableByOthers(file)) {
                warnings.add(file + " contains an API key and is readable by other users; run: chmod 600 " + file);
            }
        }
        return new JTriageConfig(props, file, env, warnings);
    }

    private static Path locate(Path explicitFile, Function<String, String> env, Path workDir, Path home) {
        if (explicitFile != null) {
            return requireExists(explicitFile, "--config");
        }
        String fromEnv = env.apply("JTRIAGE_CONFIG");
        if (!blank(fromEnv)) {
            return requireExists(Path.of(fromEnv), "JTRIAGE_CONFIG");
        }
        for (Path candidate : List.of(workDir.resolve("jtriage.properties"),
                home.resolve(".jtriage").resolve("jtriage.properties"))) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static Path requireExists(Path p, String origin) {
        if (!Files.isRegularFile(p)) {
            throw new IllegalArgumentException("Config file from " + origin + " not found: " + p);
        }
        return p;
    }

    private static boolean readableByOthers(Path file) {
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(file);
            return perms.contains(PosixFilePermission.GROUP_READ) || perms.contains(PosixFilePermission.OTHERS_READ);
        } catch (UnsupportedOperationException | IOException e) {
            return false; // e.g. Windows: no POSIX permissions to check
        }
    }

    /** Environment variable if set, otherwise the file's value, otherwise empty. */
    public Optional<String> get(Key key) {
        String fromEnv = env.apply(key.envVar);
        if (!blank(fromEnv)) {
            return Optional.of(fromEnv.trim());
        }
        String fromFile = props.getProperty(key.property);
        return blank(fromFile) ? Optional.empty() : Optional.of(fromFile.trim());
    }

    /** CLI value if given, otherwise {@link #get}, otherwise the default. */
    public String resolve(String cliValue, Key key, String defaultValue) {
        if (!blank(cliValue)) {
            return cliValue;
        }
        return get(key).orElse(defaultValue);
    }

    public Optional<Path> source() {
        return Optional.ofNullable(source);
    }

    public List<String> warnings() {
        return warnings;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
