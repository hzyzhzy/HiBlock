package com.hzy.aidstudio;

import com.hzy.aidstudio.program.ProgramDef;
import com.hzy.aidstudio.program.ProgramState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Every runtime block carries the design id it renders; standard blocks derive
 * material_slot from their own block instance before the first network update.
 * Interaction program state is private to the server; the update tag only carries
 * design identity, program binding and the cell offset needed for local shapes.
 */
public class StudioBlockEntity extends BlockEntity {
    public static final String DESIGN_ID_TAG = "designId";
    public static final String PROGRAM_ID_TAG = "programId";
    public static final String PROGRAM_STATE_TAG = "programState";
    public static final String LAST_REDSTONE_TAG = "lastRedstone";
    public static final String CELL_X_TAG = "cellX";
    public static final String CELL_Y_TAG = "cellY";
    public static final String CELL_Z_TAG = "cellZ";

    private String designId = "";
    private String programId = "";
    private ProgramState programState;
    /** -1 means unknown before the first sample; avoids a spurious redstone event on load/bind. */
    private int lastRedstonePower = -1;
    /** Offset from the object's minimum-corner anchor, in whole blocks; (0,0,0) for the anchor cell. */
    private int cellDx;
    private int cellDy;
    private int cellDz;
    private transient VoxelShape objectCellShape;
    private transient String objectCellShapeKey;
    private transient boolean legacyCellOffsetPending;
    private transient boolean legacyMigrationWarned;

    public StudioBlockEntity(BlockPos pos, BlockState state) {
        super(AIStudio.STUDIO_BE.get(), pos, state);
        if (state.getBlock() instanceof StudioVariant variant && variant.materialSlot() >= 0) {
            this.designId = "material_" + variant.materialSlot();
        }
    }

    public String getDesignId() {
        return designId;
    }

    public String getVariant() {
        Block block = getBlockState().getBlock();
        return block instanceof StudioVariant variant ? variant.variantName() : "";
    }

    public int getMaterialSlot() {
        Block block = getBlockState().getBlock();
        return block instanceof StudioVariant variant ? variant.materialSlot() : -1;
    }

    public boolean isStandard() {
        return getMaterialSlot() >= 0;
    }

    /** Client renderer uses the synced cache; server-side logic falls back to SavedData. */
    public DesignDef getDesign() {
        DesignDef def = DesignRuntime.find(designId);
        if (def == null && level instanceof ServerLevel server) {
            def = DesignSavedData.get(server.getServer()).design(designId);
        }
        return def;
    }

    public void setDesignId(String id) {
        String next = id == null ? "" : id;
        if (next.equals(designId)) return;
        designId = next;
        resetObjectCellShape();
        setChanged();
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    /** Records which multi-block cell this BE represents so every cell can expose its own collision/outline. */
    public void setObjectCellOffset(int dx, int dy, int dz) {
        if (dx == cellDx && dy == cellDy && dz == cellDz) return;
        cellDx = dx;
        cellDy = dy;
        cellDz = dz;
        resetObjectCellShape();
        setChanged();
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    // ---------- authoritative server-side interaction program state ----------

    public String getProgramId() {
        return programId;
    }

    public boolean hasProgram() {
        return !programId.isEmpty();
    }

    public ProgramState getProgramState() {
        if (programState == null) programState = new ProgramState();
        return programState;
    }

    /** Called on the server when binding or when this program instance places its own block. */
    public void bindProgram(String nextProgramId, ProgramDef def) {
        this.programId = nextProgramId == null ? "" : nextProgramId;
        this.programState = ProgramState.initial(def);
        this.lastRedstonePower = -1;
        setChanged();
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    public void unbindProgram() {
        if (programId.isEmpty() && programState == null) return;
        programId = "";
        programState = null;
        lastRedstonePower = -1;
        setChanged();
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    public void setProgramState(ProgramState state) {
        this.programState = state;
        setChanged();
    }

    public int getLastRedstonePower() {
        return lastRedstonePower;
    }

    public void setLastRedstonePower(int power) {
        if (power == lastRedstonePower) return;
        lastRedstonePower = power;
        setChanged();
    }

    /** Server ticker entry: unbound blocks return immediately; timers live only in the server BE state. */
    public void serverTick() {
        if (programId.isEmpty() || level == null || level.isClientSide) return;
        if (level instanceof ServerLevel server) ProgramRuntime.tick(this, server);
    }

    // ---------- geometry ----------

    /**
     * Collision/outline portion of this cell. Each multi-block cell (anchor and every studio_void)
     * carries its own local shape, because vanilla only queries block shapes at positions inside
     * the entity's / ray's block range; a shape larger than one block on the anchor alone would
     * not be consulted for distant sub-cells.
     */
    public VoxelShape getObjectCellShape() {
        DesignDef def = getDesign();
        if (def == null || def.kind != DesignDef.Kind.OBJECT) {
            return "object".equals(getVariant()) ? Shapes.block() : Shapes.empty();
        }
        if (legacyCellOffsetPending && !resolveLegacyCellOffset()) return Shapes.empty();
        String key = def.id + "@" + def.revision + ":" + cellDx + "," + cellDy + "," + cellDz;
        if (objectCellShape == null || !key.equals(objectCellShapeKey)) {
            objectCellShape = buildObjectCellShape(def);
            objectCellShapeKey = key;
        }
        return objectCellShape;
    }

    // ---------- legacy OBJECT placeholder migration (pre-t5 saves lacked cellX/Y/Z) ----------

    public boolean hasPendingLegacyCellMigration() {
        return legacyCellOffsetPending;
    }

    public int getCellDx() {
        return cellDx;
    }

    public int getCellDy() {
        return cellDy;
    }

    public int getCellDz() {
        return cellDz;
    }

    /**
     * Resolves a legacy void cell offset from its owning placement's origin. Returns true when no
     * migration is pending or it succeeded; failure leaves the cell's collision/outline empty
     * (never the anchor cell's shape) and logs the explicit remediation command.
     */
    public boolean migrateLegacyCellOffset() {
        return resolveLegacyCellOffset();
    }

    private boolean resolveLegacyCellOffset() {
        if (!legacyCellOffsetPending) return true;
        if (!"void".equals(getVariant())) {
            legacyCellOffsetPending = false;
            return true;
        }
        if (!(level instanceof ServerLevel server)) return false;
        BlockPos pos = getBlockPos();
        DesignSavedData.Placement placement = DesignSavedData.get(server.getServer()).placementAt(pos);
        if (placement != null && placement.kind == DesignDef.Kind.OBJECT && placement.designId.equals(designId)) {
            int dx = pos.getX() - placement.origin.getX();
            int dy = pos.getY() - placement.origin.getY();
            int dz = pos.getZ() - placement.origin.getZ();
            if (dx >= 0 && dx < placement.width && dy >= 0 && dy < placement.height && dz >= 0 && dz < placement.depth
                    && (dx != 0 || dy != 0 || dz != 0)) {
                cellDx = dx;
                cellDy = dy;
                cellDz = dz;
                legacyCellOffsetPending = false;
                legacyMigrationWarned = false;
                resetObjectCellShape();
                setChanged();
                server.sendBlockUpdated(pos, getBlockState(), getBlockState(), Block.UPDATE_ALL);
                return true;
            }
        }
        if (!legacyMigrationWarned) {
            legacyMigrationWarned = true;
            AIStudio.LOGGER.warn("aidstudio 旧 OBJECT 占位格 {} 缺少 cellX/Y/Z，且无法从施工记录可靠确定偏移；碰撞/选取暂置空，避免静默错误。"
                            + "请执行 /aidstudio migratecells {} {} {} 重试；仍失败请记录原 OBJECT 锚点后 /aidstudio remove <原点> 并重新 place（记录缺失时手动清理该占位格后重放）。",
                    DesignRuntime.coords(pos), pos.getX(), pos.getY(), pos.getZ());
        }
        return false;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (legacyCellOffsetPending) resolveLegacyCellOffset();
    }

    private void resetObjectCellShape() {
        objectCellShape = null;
        objectCellShapeKey = null;
    }

    private VoxelShape buildObjectCellShape(DesignDef def) {
        VoxelShape out = Shapes.empty();
        int g = def.grid;
        int nx = def.width * g;
        int ny = def.height * g;
        int nz = def.depth * g;
        int rowLength = def.depth * g;
        int baseX = cellDx * g;
        int baseY = cellDy * g;
        int baseZ = cellDz * g;
        double unit = 1.0 / g;
        for (int ly = 0; ly < g; ly++) {
            int gy = baseY + ly;
            if (gy < 0 || gy >= ny) continue;
            for (int lz = 0; lz < g; lz++) {
                int gz = baseZ + lz;
                if (gz < 0 || gz >= nz) continue;
                int row = (gy * rowLength + gz) * nx;
                int lx = 0;
                while (lx < g) {
                    int gx = baseX + lx;
                    if (gx < 0 || gx >= nx || (def.cells[row + gx] & 255) == 0) {
                        lx++;
                        continue;
                    }
                    int start = lx;
                    while (lx < g) {
                        int gx2 = baseX + lx;
                        if (gx2 < 0 || gx2 >= nx || (def.cells[row + gx2] & 255) == 0) break;
                        lx++;
                    }
                    out = Shapes.or(out, Shapes.box(start * unit, ly * unit, lz * unit, lx * unit, (ly + 1) * unit, (lz + 1) * unit));
                }
            }
        }
        return out.optimize();
    }

    @Override
    public AABB getRenderBoundingBox() {
        if ("object".equals(getVariant())) {
            DesignDef def = getDesign();
            if (def != null && def.kind == DesignDef.Kind.OBJECT) {
                return new AABB(worldPosition).expandTowards(def.width, def.height, def.depth).inflate(0.25);
            }
        }
        return new AABB(worldPosition).inflate(1.0);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (!designId.isEmpty()) tag.putString(DESIGN_ID_TAG, designId);
        if (!programId.isEmpty()) {
            tag.putString(PROGRAM_ID_TAG, programId);
            if (programState != null) tag.put(PROGRAM_STATE_TAG, ProgramStateNbt.toTag(programState));
            tag.putInt(LAST_REDSTONE_TAG, lastRedstonePower);
        }
        if (cellDx != 0) tag.putInt(CELL_X_TAG, cellDx);
        if (cellDy != 0) tag.putInt(CELL_Y_TAG, cellDy);
        if (cellDz != 0) tag.putInt(CELL_Z_TAG, cellDz);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        String stored = tag.getString(DESIGN_ID_TAG);
        if (!stored.isEmpty()) designId = stored;
        programId = tag.getString(PROGRAM_ID_TAG);
        if (programId.length() > 64) programId = "";
        programState = tag.contains(PROGRAM_STATE_TAG, Tag.TAG_COMPOUND) ? ProgramStateNbt.fromTag(tag.getCompound(PROGRAM_STATE_TAG)) : null;
        lastRedstonePower = tag.contains(LAST_REDSTONE_TAG) ? tag.getInt(LAST_REDSTONE_TAG) : -1;
        boolean hadCellOffset = tag.contains(CELL_X_TAG) || tag.contains(CELL_Y_TAG) || tag.contains(CELL_Z_TAG);
        cellDx = tag.contains(CELL_X_TAG) ? tag.getInt(CELL_X_TAG) : 0;
        cellDy = tag.contains(CELL_Y_TAG) ? tag.getInt(CELL_Y_TAG) : 0;
        cellDz = tag.contains(CELL_Z_TAG) ? tag.getInt(CELL_Z_TAG) : 0;
        // Old saves wrote no cell tags at all. A void cell is never (0,0,0) in modern saves, so a
        // void BE without any cell tag is legacy and must be migrated from its placement origin.
        legacyCellOffsetPending = !hadCellOffset && "void".equals(getVariant()) && !designId.isEmpty();
        legacyMigrationWarned = false;
        resetObjectCellShape();
    }

    /** Network tag: render/shape identity only; variables and pending timers stay server-private. */
    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        if (!designId.isEmpty()) tag.putString(DESIGN_ID_TAG, designId);
        if (!programId.isEmpty()) tag.putString(PROGRAM_ID_TAG, programId);
        if (cellDx != 0) tag.putInt(CELL_X_TAG, cellDx);
        if (cellDy != 0) tag.putInt(CELL_Y_TAG, cellDy);
        if (cellDz != 0) tag.putInt(CELL_Z_TAG, cellDz);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
