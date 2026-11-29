package dev.jtriage.evidence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThreadDumpParserTest {

    private static final String DUMP = """
            2026-07-06 12:00:00
            Full thread dump Java HotSpot(TM) 64-Bit Server VM (21.0.1+12-LTS mixed mode):

            "main" #1 prio=5 os_prio=31 cpu=120.00ms elapsed=42.00s tid=0x00007f8a0c008800 nid=0x1003 waiting on condition  [0x000070000c9a0000]
               java.lang.Thread.State: TIMED_WAITING (sleeping)
                at java.lang.Thread.sleep(java.base@21.0.1/Native Method)

            "worker-1" #12 prio=5 os_prio=31 cpu=5000.00ms elapsed=41.00s tid=0x00007f8a0d001000 nid=0x5503 waiting for monitor entry  [0x000070000d9a0000]
               java.lang.Thread.State: BLOCKED (on object monitor)
                at com.example.Service.process(Service.java:42)
                - waiting to lock <0x000000076ab62208> (a java.lang.Object)
                at com.example.Worker.run(Worker.java:17)

            "worker-2" #13 prio=5 os_prio=31 cpu=4800.00ms elapsed=41.00s tid=0x00007f8a0d002000 nid=0x5703 runnable  [0x000070000da a0000]
               java.lang.Thread.State: RUNNABLE
                at com.example.Service.compute(Service.java:99)

            "waiter" #14 prio=5 os_prio=31 cpu=1.00ms elapsed=41.00s tid=0x00007f8a0d003000 nid=0x5903 in Object.wait()  [0x000070000dba0000]
               java.lang.Thread.State: WAITING (on object monitor)
                at java.lang.Object.wait(java.base@21.0.1/Native Method)

            "GC Thread#0" os_prio=31 cpu=100.00ms elapsed=42.00s tid=0x00007f8a0b008800 nid=0x3203 runnable

            Found one Java-level deadlock:
            =============================
            "worker-1":
              waiting to lock monitor 0x00007f8a0c01dd00 (object 0x000000076ab62208, a java.lang.Object),
              which is held by "worker-2"

            Found 1 deadlock.
            """;

    @Test
    void parsesStateCountsAndDeadlocks() {
        ThreadEvidence evidence = ThreadDumpParser.parse(DUMP);
        assertEquals(4, evidence.totalThreads()); // GC thread has no Thread.State line
        assertEquals(1, evidence.runnableThreads());
        assertEquals(1, evidence.blockedThreads());
        assertEquals(1, evidence.waitingThreads());
        assertEquals(1, evidence.timedWaitingThreads());
        assertEquals(1, evidence.deadlocks());
    }

    @Test
    void capturesBlockedThreadDetails() {
        ThreadEvidence evidence = ThreadDumpParser.parse(DUMP);
        assertEquals(1, evidence.blockedDetails().size());
        assertEquals("worker-1", evidence.blockedDetails().getFirst().thread());
        assertTrue(evidence.blockedDetails().getFirst().waitingToLock().contains("java.lang.Object"));
    }

    @Test
    void returnsNullForMissingDump() {
        assertNull(ThreadDumpParser.parse(null));
        assertNull(ThreadDumpParser.parse("  "));
    }
}
