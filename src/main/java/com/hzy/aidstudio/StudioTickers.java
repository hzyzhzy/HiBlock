package com.hzy.aidstudio;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.jetbrains.annotations.Nullable;

/** Server-only ticker shared by the standard blocks and the object anchor. */
final class StudioTickers {
    private StudioTickers() {
    }

    @Nullable
    static <T extends BlockEntity> BlockEntityTicker<T> server(BlockEntityType<T> type) {
        if (type != AIStudio.STUDIO_BE.get()) return null;
        return (level, pos, state, blockEntity) -> {
            if (blockEntity instanceof StudioBlockEntity studio) studio.serverTick();
        };
    }
}
