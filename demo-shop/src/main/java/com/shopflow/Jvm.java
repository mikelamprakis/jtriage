package com.shopflow;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

final class Jvm {
    /** Full (old-generation) collections so far, e.g. "G1 Old Generation" or "PS MarkSweep". */
    static long fullGcCount() {
        long n = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            String name = gc.getName();
            if (name.contains("Old") || name.contains("MarkSweep")) {
                n += Math.max(0, gc.getCollectionCount());
            }
        }
        return n;
    }

    private Jvm() {
    }
}
