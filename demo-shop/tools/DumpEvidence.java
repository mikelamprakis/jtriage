import dev.jtriage.collect.DiagnosticCollector;
import dev.jtriage.evidence.EvidenceNormalizer;
import dev.jtriage.exec.LocalExecutionTarget;
import dev.jtriage.util.Json;

/**
 * Prints the structured evidence jtriage builds from a JVM (Phase 4, step B of the demo),
 * using jtriage's own classes. jtriage itself only uses this JSON internally.
 *
 *   java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java <pid>
 */
public class DumpEvidence {
    public static void main(String[] a) throws Exception {
        long pid = Long.parseLong(a[0]);
        var t = new LocalExecutionTarget();
        var bundle = new DiagnosticCollector().collect(t, pid, false, false);
        System.out.println(Json.MAPPER.writerWithDefaultPrettyPrinter()
                .writeValueAsString(EvidenceNormalizer.normalize(t, pid, bundle)));
    }
}
