package dev.jtriage.collect;

/** A JVM process discovered on a target via jps. */
public record JvmProcess(long pid, String mainClass) {
}
