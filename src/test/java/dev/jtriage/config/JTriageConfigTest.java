package dev.jtriage.config;

import dev.jtriage.config.JTriageConfig.Key;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JTriageConfigTest {

    @TempDir
    Path tmp;

    private Path write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return file;
    }

    private JTriageConfig load(Path explicit, Map<String, String> env) {
        return JTriageConfig.load(explicit, env::get, tmp.resolve("work"), tmp.resolve("home"));
    }

    @Test
    void noFileMeansEmptyConfig() {
        JTriageConfig c = load(null, Map.of());
        assertEquals(Optional.empty(), c.source());
        assertEquals(Optional.empty(), c.get(Key.OPENAI_API_KEY));
        assertEquals("auto", c.resolve(null, Key.AI, "auto"));
    }

    @Test
    void readsWorkingDirectoryFileBeforeHomeFile() throws Exception {
        write(tmp.resolve("home/.jtriage/jtriage.properties"), "openai.api.key=from-home\n");
        write(tmp.resolve("work/jtriage.properties"), "openai.api.key=from-workdir\n");
        JTriageConfig c = load(null, Map.of());
        assertEquals("from-workdir", c.get(Key.OPENAI_API_KEY).orElseThrow());
    }

    @Test
    void fallsBackToHomeFile() throws Exception {
        write(tmp.resolve("home/.jtriage/jtriage.properties"), "openai.api.key=from-home\nmodel=gpt-4o\n");
        JTriageConfig c = load(null, Map.of());
        assertEquals("from-home", c.get(Key.OPENAI_API_KEY).orElseThrow());
        assertEquals("gpt-4o", c.resolve(null, Key.MODEL, "default"));
    }

    @Test
    void precedenceIsCliThenEnvThenFileThenDefault() throws Exception {
        Path f = write(tmp.resolve("cfg.properties"), "ai=ollama\nopenai.base.url=https://openrouter.ai/api/v1\n");
        JTriageConfig c = load(f, Map.of("JTRIAGE_AI", "openai"));
        assertEquals("none", c.resolve("none", Key.AI, "auto"));     // CLI flag wins
        assertEquals("openai", c.resolve(null, Key.AI, "auto"));     // env beats file
        assertEquals("https://openrouter.ai/api/v1", c.get(Key.OPENAI_BASE_URL).orElseThrow()); // file
        assertEquals("http://x", c.resolve(null, Key.OLLAMA_URL, "http://x")); // default
    }

    @Test
    void explicitConfigMustExist() {
        assertThrows(IllegalArgumentException.class, () -> load(tmp.resolve("missing.properties"), Map.of()));
    }

    @Test
    void jtriageConfigEnvVarPointsAtFile() throws Exception {
        Path f = write(tmp.resolve("elsewhere/my.properties"), "openai.api.key=k\n");
        JTriageConfig c = load(null, Map.of("JTRIAGE_CONFIG", f.toString()));
        assertEquals("k", c.get(Key.OPENAI_API_KEY).orElseThrow());
    }

    @Test
    void warnsWhenKeyFileIsReadableByOthers() throws Exception {
        Path f = write(tmp.resolve("cfg.properties"), "openai.api.key=secret\n");
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-r--r--"));
        JTriageConfig c = load(f, Map.of());
        assertTrue(c.warnings().getFirst().contains("chmod 600"));
    }

    @Test
    void blankValuesAreIgnored() throws Exception {
        Path f = write(tmp.resolve("cfg.properties"), "openai.api.key=   \n");
        JTriageConfig c = load(f, Map.of("OPENAI_API_KEY", ""));
        assertEquals(Optional.empty(), c.get(Key.OPENAI_API_KEY));
    }
}
