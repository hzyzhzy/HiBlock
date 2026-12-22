package com.hzy.aidstudio;

/** Pure-JVM checks for material-slot capacity policy: thresholds, restart batches, exhaustion boundaries and protocol bounds. */
public final class MaterialSlotPolicyTest {
    private static int total = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        total++;
        if (condition) System.out.println("PASS " + name);
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkInvalidCapacity(int capacity, String label) {
        check("capacity " + capacity + " rejected (" + label + ")", !MaterialSlotPolicy.isValidCapacity(capacity));
        boolean threw = false;
        try {
            MaterialSlotPolicy.requireValidCapacity(capacity);
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        check("requireValidCapacity rejects " + capacity, threw);
    }

    public static void main(String[] args) {
        testConstantsAndCapacityValidation();
        testSlotAndIdParsing();
        testThreshold();
        testRestartAndNoDoubleExpansion();
        testExhaustionBoundary();
        testProtocolRange();
        System.out.println("SUMMARY total=" + total + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testConstantsAndCapacityValidation() {
        check("default active capacity is 16", MaterialSlotPolicy.DEFAULT_ACTIVE_CAPACITY == 16);
        check("physical pool is 64 material slots", MaterialSlotPolicy.MAX_MATERIAL_SLOTS == 64);
        check("expansion batch is +16", MaterialSlotPolicy.EXPANSION_BATCH == 16);
        check("threshold is unused < 10", MaterialSlotPolicy.EXPANSION_THRESHOLD == 10);
        for (int capacity : new int[]{16, 32, 48, 64}) {
            check("valid batch-aligned capacity " + capacity, MaterialSlotPolicy.isValidCapacity(capacity));
            check("requireValidCapacity returns " + capacity, MaterialSlotPolicy.requireValidCapacity(capacity) == capacity);
            check("valid capacity sanitizes to itself " + capacity, MaterialSlotPolicy.sanitizeLoadedCapacity(capacity) == capacity);
        }
        for (int capacity : new int[]{-64, -16, -1, 0, 1, 15, 17, 31, 33, 47, 49, 63, 65, 80, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            checkInvalidCapacity(capacity, "not 16/32/48/64");
        }
        check("legacy missing/0 sanitizes to 16", MaterialSlotPolicy.sanitizeLoadedCapacity(0) == 16);
        check("negative corrupt capacity sanitizes to 16", MaterialSlotPolicy.sanitizeLoadedCapacity(-10) == 16);
        check("17 rounds down to 16", MaterialSlotPolicy.sanitizeLoadedCapacity(17) == 16);
        check("31 rounds down to 16", MaterialSlotPolicy.sanitizeLoadedCapacity(31) == 16);
        check("33 clamps grid to 32", MaterialSlotPolicy.sanitizeLoadedCapacity(33) == 32);
        check("50 clamps grid to 48", MaterialSlotPolicy.sanitizeLoadedCapacity(50) == 48);
        check("63 clamps grid to 48", MaterialSlotPolicy.sanitizeLoadedCapacity(63) == 48);
        check("above max clamps to 64", MaterialSlotPolicy.sanitizeLoadedCapacity(100) == 64);
    }

    private static void testSlotAndIdParsing() {
        for (int slot : new int[]{0, 1, 9, 10, 15, 16, 31, 32, 47, 48, 63}) {
            String id = "material_" + slot;
            check("parse canonical " + id, MaterialSlotPolicy.parseMaterialSlot(id) == slot);
            check("materialId(" + slot + ") round-trips", MaterialSlotPolicy.materialId(slot).equals(id));
        }
        for (String invalid : new String[]{null, "", "material_", "material_00", "material_01", "material_09", "material_64",
                "material_99", "material_100", "material_-1", "material_+1", "material_1a", "material_ 1", "xmaterial_1", "clay", "Material_1"}) {
            check("reject invalid material id " + invalid, MaterialSlotPolicy.parseMaterialSlot(invalid) < 0);
        }
        for (int invalid : new int[]{-1, 64, 100}) {
            boolean threw = false;
            try {
                MaterialSlotPolicy.materialId(invalid);
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            check("materialId rejects out-of-physical-range slot " + invalid, threw);
        }
        check("slot 0/15/16 active boundaries at capacity 16",
                MaterialSlotPolicy.isSlotActive(0, 16) && MaterialSlotPolicy.isSlotActive(15, 16)
                        && !MaterialSlotPolicy.isSlotActive(16, 16) && !MaterialSlotPolicy.isSlotActive(-1, 16));
        check("slot 16/31 active and 32 hidden at capacity 32",
                MaterialSlotPolicy.isSlotActive(16, 32) && MaterialSlotPolicy.isSlotActive(31, 32)
                        && !MaterialSlotPolicy.isSlotActive(32, 32));
        check("slot 32/47 active and 48 hidden at capacity 48",
                MaterialSlotPolicy.isSlotActive(32, 48) && MaterialSlotPolicy.isSlotActive(47, 48)
                        && !MaterialSlotPolicy.isSlotActive(48, 48));
        check("slot 48/63 active and 64 hidden at capacity 64",
                MaterialSlotPolicy.isSlotActive(48, 64) && MaterialSlotPolicy.isSlotActive(63, 64)
                        && !MaterialSlotPolicy.isSlotActive(64, 64));
        check("invalid active capacity rejects every slot", !MaterialSlotPolicy.isSlotActive(0, 17)
                && !MaterialSlotPolicy.isSlotActive(0, 0) && !MaterialSlotPolicy.isSlotActive(0, 65));
    }

    private static void testThreshold() {
        int[][] sixteen = {{0, 16, 0}, {6, 10, 0}, {7, 9, 1}, {15, 1, 1}, {16, 0, 1}, {17, 0, 1}, {-3, 16, 0}};
        for (int[] row : sixteen) {
            int used = row[0];
            int expectedUnused = row[1];
            boolean expectedQueue = row[2] == 1;
            check("cap16 used=" + used + " unused=" + expectedUnused,
                    MaterialSlotPolicy.unusedActiveSlots(16, used) == expectedUnused);
            check("cap16 used=" + used + " queue=" + expectedQueue,
                    MaterialSlotPolicy.shouldQueueExpansion(16, used) == expectedQueue);
        }
        check("cap32 used=22 unused=10 does not queue", MaterialSlotPolicy.unusedActiveSlots(32, 22) == 10
                && !MaterialSlotPolicy.shouldQueueExpansion(32, 22));
        check("cap32 used=23 unused=9 queues", MaterialSlotPolicy.unusedActiveSlots(32, 23) == 9
                && MaterialSlotPolicy.shouldQueueExpansion(32, 23));
        check("cap48 used=38 unused=10 does not queue", !MaterialSlotPolicy.shouldQueueExpansion(48, 38));
        check("cap48 used=39 unused=9 queues", MaterialSlotPolicy.shouldQueueExpansion(48, 39));
        check("cap64 never queues expansion even with 0/9 unused", !MaterialSlotPolicy.shouldQueueExpansion(64, 64)
                && !MaterialSlotPolicy.shouldQueueExpansion(64, 55) && MaterialSlotPolicy.unusedActiveSlots(64, 55) == 9);
        check("without pending restart keeps capacity", MaterialSlotPolicy.applyPendingOnRestart(16, false) == 16
                && MaterialSlotPolicy.applyPendingOnRestart(32, false) == 32 && MaterialSlotPolicy.applyPendingOnRestart(48, false) == 48
                && MaterialSlotPolicy.applyPendingOnRestart(64, false) == 64);
    }

    private static void testRestartAndNoDoubleExpansion() {
        // Session A: 7 defined at cap16 -> unused 9 -> pending true; repeated checks do not grow capacity in-session.
        int cap = 16;
        boolean pending = MaterialSlotPolicy.shouldQueueExpansion(cap, 6);
        check("session A at 6 defined (unused 10) pending stays false", !pending);
        pending = MaterialSlotPolicy.shouldQueueExpansion(cap, 7);
        for (int repeat = 0; repeat < 5; repeat++) {
            boolean again = MaterialSlotPolicy.shouldQueueExpansion(cap, 7);
            if (!again) pending = false;
            if (cap != 16) pending = false;
        }
        check("repeated trigger at cap16 stays one pending flag and capacity unchanged", pending && cap == 16);
        // Pending cleared if the condition no longer holds before restart.
        check("deleting back to 6 defined clears pending decision before restart",
                !MaterialSlotPolicy.shouldQueueExpansion(16, 6) && MaterialSlotPolicy.applyPendingOnRestart(16, false) == 16);

        // Restart 1: pending true consumed once -> 32; recomputed pending false (unused 25); second restart stays 32.
        cap = MaterialSlotPolicy.applyPendingOnRestart(16, true);
        check("restart 1 applies exactly one +16 batch: 16 -> 32", cap == 32);
        pending = MaterialSlotPolicy.shouldQueueExpansion(cap, 7);
        check("after restart 1 with 7 defined pending recomputes false", !pending);
        check("second restart without pending keeps 32", MaterialSlotPolicy.applyPendingOnRestart(cap, pending) == 32);

        // Grow to 23 defined at cap32 -> pending; multiple further triggers still only +16 on next restart.
        pending = MaterialSlotPolicy.shouldQueueExpansion(32, 23);
        check("cap32 used=23 queues pending", pending);
        for (int used = 24; used <= 30; used++) {
            check("cap32 repeated pending at used=" + used + " does not change capacity or clear flag",
                    MaterialSlotPolicy.shouldQueueExpansion(32, used) && cap == 32);
        }
        int capAfterSecond = MaterialSlotPolicy.applyPendingOnRestart(32, true);
        check("restart 2 applies one batch 32 -> 48 (not 64)", capAfterSecond == 48);
        boolean pendingAfterSecond = MaterialSlotPolicy.shouldQueueExpansion(capAfterSecond, 30);
        check("after restart 2 with 30 defined pending false (unused 18)", !pendingAfterSecond);
        check("restart 2 without pending keeps 48", MaterialSlotPolicy.applyPendingOnRestart(capAfterSecond, pendingAfterSecond) == 48);

        // Grow to 39 defined at cap48 -> pending; one restart -> 64; repeated pending at max never exceeds 64.
        pending = MaterialSlotPolicy.shouldQueueExpansion(48, 39);
        check("cap48 used=39 queues pending", pending);
        int capAfterThird = MaterialSlotPolicy.applyPendingOnRestart(48, pending);
        check("restart 3 applies one batch 48 -> 64", capAfterThird == 64);
        check("pending at max 64 recomputes false", !MaterialSlotPolicy.shouldQueueExpansion(64, 39));
        check("restart with pending=true at max stays 64", MaterialSlotPolicy.applyPendingOnRestart(64, true) == 64);
        check("restart 4 without pending stays 64", MaterialSlotPolicy.applyPendingOnRestart(64, false) == 64);
    }

    private static void testExhaustionBoundary() {
        check("cap16 full: unused 0, queues only because cap<64", MaterialSlotPolicy.unusedActiveSlots(16, 16) == 0
                && MaterialSlotPolicy.shouldQueueExpansion(16, 16));
        int expanded32 = MaterialSlotPolicy.applyPendingOnRestart(16, true);
        check("cap16 full expands to 32 and activates 16..31 while keeping 0..15",
                expanded32 == 32 && MaterialSlotPolicy.isSlotActive(0, expanded32) && MaterialSlotPolicy.isSlotActive(15, expanded32)
                        && MaterialSlotPolicy.isSlotActive(16, expanded32) && MaterialSlotPolicy.isSlotActive(31, expanded32)
                        && !MaterialSlotPolicy.isSlotActive(32, expanded32));
        check("cap32 full queues and expands to 48", MaterialSlotPolicy.shouldQueueExpansion(32, 32)
                && MaterialSlotPolicy.applyPendingOnRestart(32, true) == 48
                && MaterialSlotPolicy.isSlotActive(32, 48) && !MaterialSlotPolicy.isSlotActive(48, 48));
        check("cap48 full queues and expands to 64", MaterialSlotPolicy.shouldQueueExpansion(48, 48)
                && MaterialSlotPolicy.applyPendingOnRestart(48, true) == 64
                && MaterialSlotPolicy.isSlotActive(48, 64) && MaterialSlotPolicy.isSlotActive(63, 64)
                && !MaterialSlotPolicy.isSlotActive(64, 64));
        check("cap64 boundary exhausted: 64 defined, unused0, never queues/expands",
                MaterialSlotPolicy.unusedActiveSlots(64, 64) == 0 && !MaterialSlotPolicy.shouldQueueExpansion(64, 64)
                        && MaterialSlotPolicy.applyPendingOnRestart(64, true) == 64);
        check("highest slot coverage clamps to physical max", MaterialSlotPolicy.minCapacityCoveringHighestSlot(64) == 64
                && MaterialSlotPolicy.minCapacityCoveringHighestSlot(999) == 64);
        int[][] coverage = {{-1, 16}, {0, 16}, {15, 16}, {16, 32}, {31, 32}, {32, 48}, {47, 48}, {48, 64}, {63, 64}};
        for (int[] row : coverage) {
            check("legacy/future save highest slot " + row[0] + " needs capacity " + row[1],
                    MaterialSlotPolicy.minCapacityCoveringHighestSlot(row[0]) == row[1]);
        }
    }

    private static void testProtocolRange() {
        for (int capacity : new int[]{16, 32, 48, 64}) {
            check("protocol host capacity " + capacity + " valid", MaterialSlotPolicy.isValidCapacity(capacity));
        }
        for (int invalid : new int[]{-1, 0, 1, 15, 17, 31, 33, 47, 49, 63, 65, 128}) {
            checkInvalidCapacity(invalid, "protocol");
        }
        check("protocol capacity 16 accepts material_0..material_15 and rejects hidden material_16",
                MaterialSlotPolicy.parseMaterialSlot("material_0") == 0
                        && MaterialSlotPolicy.parseMaterialSlot("material_15") == 15
                        && !MaterialSlotPolicy.isSlotActive(16, 16)
                        && MaterialSlotPolicy.parseMaterialSlot("material_16") == 16);
        check("protocol capacity 32 accepts material_16..material_31 and rejects material_32",
                MaterialSlotPolicy.isSlotActive(16, 32) && MaterialSlotPolicy.isSlotActive(31, 32)
                        && !MaterialSlotPolicy.isSlotActive(32, 32));
        check("protocol capacity 48 accepts material_32..material_47 and rejects material_48",
                MaterialSlotPolicy.isSlotActive(32, 48) && MaterialSlotPolicy.isSlotActive(47, 48)
                        && !MaterialSlotPolicy.isSlotActive(48, 48));
        check("protocol capacity 64 accepts material_63 and rejects physical material_64",
                MaterialSlotPolicy.isSlotActive(63, 64) && MaterialSlotPolicy.parseMaterialSlot("material_64") < 0
                        && !MaterialSlotPolicy.isSlotActive(64, 64));
        check("protocol rejects non-canonical leading-zero material ids",
                MaterialSlotPolicy.parseMaterialSlot("material_00") < 0 && MaterialSlotPolicy.parseMaterialSlot("material_015") < 0);
    }
}
