package com.hzy.aidstudio;

import com.hzy.aidstudio.program.ProgramCodec;
import com.hzy.aidstudio.program.ProgramDef;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Server-authoritative library of versioned interaction programs (source JSON + revision). */
public final class ProgramSavedData extends SavedData {
    public static final String DATA_NAME = "aidstudio_programs";
    private final Map<String, ProgramDef> programs = new LinkedHashMap<>();

    public ProgramSavedData() {
    }

    public static ProgramSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ProgramSavedData::load, ProgramSavedData::new, DATA_NAME);
    }

    public static ProgramSavedData load(CompoundTag tag) {
        ProgramSavedData data = new ProgramSavedData();
        ListTag list = tag.getList("programs", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            try {
                ProgramDef def = ProgramCodec.parse(entry.getString("json"), Math.max(1L, entry.getLong("revision")));
                data.programs.put(def.id, def);
            } catch (RuntimeException e) {
                AIStudio.LOGGER.warn("跳过无法载入的 aidstudio 程序 #{}：{}", i, e.getMessage());
            }
        }
        if (!data.programs.isEmpty()) AIStudio.LOGGER.info("已载入 {} 个交互程序定义", data.programs.size());
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (ProgramDef def : programs.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("json", def.sourceJson);
            entry.putLong("revision", def.revision);
            list.add(entry);
        }
        tag.put("programs", list);
        return tag;
    }

    public ProgramDef program(String id) {
        return id == null ? null : programs.get(id);
    }

    public Collection<ProgramDef> programs() {
        return Collections.unmodifiableCollection(programs.values());
    }

    void putProgram(ProgramDef def) {
        programs.put(def.id, def);
        setDirty();
    }

    void removeProgram(String id) {
        if (programs.remove(id) != null) setDirty();
    }
}
