package dev.jtriage.cli;

import dev.jtriage.ai.AiClient;
import dev.jtriage.ai.AiEngine;
import dev.jtriage.ai.Diagnosis;
import dev.jtriage.ai.OllamaClient;
import dev.jtriage.ai.OpenAiClient;
import dev.jtriage.collect.DiagnosticBundle;
import dev.jtriage.collect.DiagnosticCollector;
import dev.jtriage.collect.JvmDiscovery;
import dev.jtriage.collect.JvmProcess;
import dev.jtriage.config.JTriageConfig;
import dev.jtriage.config.JTriageConfig.Key;
import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.EvidenceNormalizer;
import dev.jtriage.exec.CommandFailedException;
import dev.jtriage.exec.ExecutionTarget;
import dev.jtriage.exec.TargetResolver;
import dev.jtriage.report.HtmlReportGenerator;
import dev.jtriage.util.Json;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

@Command(name = "analyze", mixinStandardHelpOptions = true,
        description = "Collect JVM diagnostics from a target and generate an AI root-cause HTML report.")
public class AnalyzeCommand implements Callable<Integer> {

    @Option(names = "--pid",
            description = "JVM process id. Required for local targets; optional for --host/--pod "
                    + "when exactly one JVM is running there.")
    Long pid;

    @Option(names = "--host", description = "SSH target, e.g. user@ec2-instance.") String host;
    @Option(names = "--pod", description = "Kubernetes pod name.") String pod;
    @Option(names = "--namespace", defaultValue = "default",
            description = "Kubernetes namespace (default: ${DEFAULT-VALUE}).") String namespace;
    @Option(names = "--container", description = "Kubernetes container name (optional).") String container;

    @Option(names = {"-o", "--output"}, defaultValue = "report.html",
            description = "Output HTML file (default: ${DEFAULT-VALUE}).") Path output;
    @Option(names = "--ai",
            description = "AI backend: auto, ollama, openai, none (default: auto, or 'ai' in jtriage.properties). "
                    + "'auto' uses OpenAI when an API key is configured, otherwise Ollama.") String ai;
    @Option(names = "--model",
            description = "Model name (defaults: " + OllamaClient.DEFAULT_MODEL + " for ollama, "
                    + OpenAiClient.DEFAULT_MODEL + " for openai).") String model;
    @Option(names = "--ollama-url",
            description = "Ollama base URL (default: http://localhost:11434).") String ollamaUrl;
    @Option(names = "--config",
            description = "Properties file with settings and secrets (default: ./jtriage.properties, "
                    + "then ~/.jtriage/jtriage.properties).") Path configFile;
    @Option(names = "--native-memory",
            description = "Also collect VM.native_memory summary (requires NMT enabled on the JVM).")
    boolean nativeMemory;
    @Option(names = "--heap-dump",
            description = "Also capture a heap dump (written on the target machine).") boolean heapDump;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() throws Exception {
        JTriageConfig config = JTriageConfig.load(configFile);
        config.source().ifPresent(p -> System.out.println("Config: " + p.toAbsolutePath()));
        config.warnings().forEach(w -> System.err.println("  warning: " + w));

        AiClient client = buildClient(config); // before collecting, so config errors fail fast

        ExecutionTarget target = TargetResolver.resolve(host, pod, namespace, container);
        long targetPid = resolvePid(target);
        System.out.println("Target: " + target.description() + " (pid " + targetPid + ")");

        System.out.println("Collecting diagnostics...");
        DiagnosticBundle bundle = new DiagnosticCollector().collect(target, targetPid, nativeMemory, heapDump);
        bundle.warnings().forEach(w -> System.err.println("  warning: " + w));

        Evidence evidence = EvidenceNormalizer.normalize(target, targetPid, bundle);
        String evidenceJson = Json.MAPPER.writeValueAsString(evidence);

        System.out.println("Analyzing evidence with "
                + (client == null ? "built-in heuristics" : client.name()) + "...");
        AiEngine.Result result = new AiEngine(client).analyze(evidence, evidenceJson);
        if (result.failureNote() != null) {
            System.err.println("  warning: " + result.failureNote());
        }

        String html = HtmlReportGenerator.generate(
                evidence, result.diagnosis(), result.source(), result.failureNote(), bundle);
        Files.writeString(output, html);

        Diagnosis diagnosis = result.diagnosis();
        System.out.println();
        System.out.println("Root cause (" + diagnosis.confidence() + "% confidence): "
                + diagnosis.rootCause());
        System.out.println("Report written to " + output.toAbsolutePath());
        return 0;
    }

    private long resolvePid(ExecutionTarget target) {
        if (pid != null) {
            return pid;
        }
        if ("local".equals(target.type())) {
            throw new CommandLine.ParameterException(spec.commandLine(),
                    "--pid is required for local analysis (run 'jtriage list' to see local JVMs).");
        }
        List<JvmProcess> jvms = JvmDiscovery.listJvms(target);
        if (jvms.size() == 1) {
            JvmProcess jvm = jvms.getFirst();
            System.out.println("Discovered JVM: " + jvm.mainClass() + " (pid " + jvm.pid() + ")");
            return jvm.pid();
        }
        if (jvms.isEmpty()) {
            throw new CommandFailedException("No JVM processes found on " + target.description() + ".");
        }
        throw new CommandFailedException("Multiple JVMs found on " + target.description()
                + "; specify one with --pid:\n" + jvms.stream()
                .map(j -> "  " + j.pid() + "  " + j.mainClass())
                .collect(Collectors.joining("\n")));
    }

    private AiClient buildClient(JTriageConfig config) {
        String backend = config.resolve(ai, Key.AI, "auto");
        String apiKey = config.get(Key.OPENAI_API_KEY).orElse(null);
        String baseUrl = config.get(Key.OPENAI_BASE_URL).orElse(OpenAiClient.DEFAULT_BASE_URL);
        String chosenModel = config.resolve(model, Key.MODEL, null);
        String ollama = config.resolve(ollamaUrl, Key.OLLAMA_URL, "http://localhost:11434");
        return switch (backend) {
            case "none" -> null;
            case "ollama" -> new OllamaClient(ollama,
                    chosenModel != null ? chosenModel : OllamaClient.DEFAULT_MODEL);
            case "openai" -> {
                if (apiKey == null) {
                    throw new CommandLine.ParameterException(spec.commandLine(),
                            "--ai openai needs an API key: set openai.api.key in jtriage.properties "
                                    + "or the OPENAI_API_KEY environment variable.");
                }
                yield new OpenAiClient(apiKey, baseUrl,
                        chosenModel != null ? chosenModel : OpenAiClient.DEFAULT_MODEL);
            }
            case "auto" -> apiKey != null
                    ? new OpenAiClient(apiKey, baseUrl, chosenModel != null ? chosenModel : OpenAiClient.DEFAULT_MODEL)
                    : new OllamaClient(ollama, chosenModel != null ? chosenModel : OllamaClient.DEFAULT_MODEL);
            default -> throw new CommandLine.ParameterException(spec.commandLine(),
                    "Unknown AI backend '" + backend + "' (expected auto, ollama, openai or none).");
        };
    }
}
