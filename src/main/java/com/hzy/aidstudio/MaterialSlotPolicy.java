package com.hzy.aidstudio;

/**
 * Pure material-slot capacity policy shared by world data, command validation and tests.
 * All 64 slots are physically registered; each world activates a prefix, starting at 16.
 */
public final class MaterialSlotPolicy {
    public static final int DEFAULT_ACTIVE_CAPACITY = 16;
    public static final int MAX_MATERIAL_SLOTS = 64;
    public static final int EXPANSION_BATCH = 16;
    /** Queue one expansion for the next world/server restart once unused active slots fall below this. */
    public static final int EXPANSION_THRESHOLD = 10;

    private MaterialSlotPolicy() {
    }

    public static boolean isValidCapacity(int capacity) {
        return capacity >= DEFAULT_ACTIVE_CAPACITY && capacity <= MAX_MATERIAL_SLOTS
                && (capacity - DEFAULT_ACTIVE_CAPACITY) % EXPANSION_BATCH == 0;
    }

    public static int requireValidCapacity(int capacity) {
        if (!isValidCapacity(capacity)) {
            throw new IllegalArgumentException("非法材质槽活跃容量：" + capacity
                    + "（须为 16/32/48/64）");
        }
        return capacity;
    }

    /** Missing/legacy tags use the caller's default; corrupt values clamp to 16..64 on a 16-slot grid. */
    public static int sanitizeLoadedCapacity(int stored) {
        if (isValidCapacity(stored)) return stored;
        int clamped = Math.max(DEFAULT_ACTIVE_CAPACITY, Math.min(MAX_MATERIAL_SLOTS, stored));
        return DEFAULT_ACTIVE_CAPACITY + ((clamped - DEFAULT_ACTIVE_CAPACITY) / EXPANSION_BATCH) * EXPANSION_BATCH;
    }

    /** Applies at most one expansion batch when a pendingExpansion flag is consumed at world load. */
    public static int applyPendingOnRestart(int activeCapacity, boolean pendingExpansion) {
        int base = sanitizeLoadedCapacity(activeCapacity);
        if (!pendingExpansion || base >= MAX_MATERIAL_SLOTS) return base;
        return Math.min(MAX_MATERIAL_SLOTS, base + EXPANSION_BATCH);
    }

    public static int unusedActiveSlots(int activeCapacity, int definedActiveSlots) {
        int cap = sanitizeLoadedCapacity(activeCapacity);
        int used = Math.max(0, Math.min(cap, definedActiveSlots));
        return cap - used;
    }

    public static boolean shouldQueueExpansion(int activeCapacity, int definedActiveSlots) {
        int cap = sanitizeLoadedCapacity(activeCapacity);
        if (cap >= MAX_MATERIAL_SLOTS) return false;
        return unusedActiveSlots(cap, definedActiveSlots) < EXPANSION_THRESHOLD;
    }

    public static boolean isSlotActive(int slot, int activeCapacity) {
        return slot >= 0 && slot < MAX_MATERIAL_SLOTS && isValidCapacity(activeCapacity) && slot < activeCapacity;
    }

    /** Parses canonical material_N ids (no leading zeros) in the physical 0..63 range; -1 otherwise. */
    public static int parseMaterialSlot(String id) {
        if (id == null || !id.startsWith("material_")) return -1;
        String suffix = id.substring("material_".length());
        if (!suffix.matches("0|[1-9][0-9]?")) return -1;
        int slot = Integer.parseInt(suffix);
        return slot >= 0 && slot < MAX_MATERIAL_SLOTS ? slot : -1;
    }

    public static String materialId(int slot) {
        if (slot < 0 || slot >= MAX_MATERIAL_SLOTS) {
            throw new IllegalArgumentException("材质槽超出物理范围 0.." + (MAX_MATERIAL_SLOTS - 1) + "：" + slot);
        }
        return "material_" + slot;
    }

    /** Smallest batch-aligned capacity covering the highest loaded material slot (legacy/future save safety). */
    public static int minCapacityCoveringHighestSlot(int highestSlot) {
        if (highestSlot < 0) return DEFAULT_ACTIVE_CAPACITY;
        if (highestSlot >= MAX_MATERIAL_SLOTS) return MAX_MATERIAL_SLOTS;
        int needed = highestSlot + 1;
        int capacity = DEFAULT_ACTIVE_CAPACITY;
        while (capacity < needed) capacity += EXPANSION_BATCH;
        return Math.min(capacity, MAX_MATERIAL_SLOTS);
    }
}
